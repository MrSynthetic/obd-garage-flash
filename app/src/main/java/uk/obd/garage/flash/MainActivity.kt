/*
 * OBD Garage Flash – one screen: plug in the KKL cable, read the engine ECU, see what it says. Read-only.
 * Copyright (C) 2026 ServerGodz Ltd. Licensed under the GNU GPL v3 or later – see LICENSE.
 */
package uk.obd.garage.flash

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

object C {
    val BG = Color.parseColor("#0B0C10"); val CARD = Color.parseColor("#1A1D24"); val LINE = Color.parseColor("#2A2E38")
    val TEXT = Color.parseColor("#F2F4F8"); val DIM = Color.parseColor("#8B91A0")
    val RED = Color.parseColor("#FF2D55"); val GREEN = Color.parseColor("#34D399"); val AMBER = Color.parseColor("#FBBF24"); val CYAN = Color.parseColor("#22D3EE")
}

class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private val action = "uk.obd.garage.flash.USB"
    private lateinit var status: TextView
    private lateinit var result: LinearLayout
    private var busy = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD; setLineSpacing(0f, 1.15f)
    }
    private fun card(stroke: Int = C.LINE) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(16), dp(18), dp(16))
        background = GradientDrawable().apply { setColor(C.CARD); cornerRadius = dp(22).toFloat(); setStroke(dp(1), stroke) }
    }
    private fun LinearLayout.add(v: View, top: Int = 12) = addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = C.BG
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(28), dp(16), dp(32)) }
        col.addView(text("OBD Garage Flash", 30f, C.TEXT, true))
        col.add(text("For VW/Audi Bosch ME7 engine ECUs (e.g. Golf Mk4 1.8T) over a KKL USB cable.", 14f, C.DIM), 4)
        col.add(card(C.AMBER).apply {
            addView(text("Read-only version", 15f, C.AMBER, true))
            add(text("This version only reads what the ECU says about itself. It cannot change anything in the car. " +
                "Reading and writing the ECU's software come later, after testing on a spare ECU on the bench.", 13.5f, C.DIM), 6)
        })
        col.add(card().apply {
            addView(text("Before you start", 15f, C.CYAN, true))
            add(text("• Plain KKL cable (FTDI or CH340) + USB-C OTG adapter. Bluetooth/Wi-Fi OBD adapters won't work.\n" +
                "• Ignition ON, engine OFF.\n• Unplug other diagnostic tools.", 13.5f, C.DIM), 6)
        })
        status = text("Plug in the KKL cable, then tap Read ECU.", 14f, C.DIM)
        col.add(status, 18)
        col.add(Button(this).apply {
            text = "Read ECU"; isAllCaps = false; textSize = 16f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply { setColor(C.RED); cornerRadius = dp(18).toFloat() }
            setOnClickListener { start() }
        }, 12)
        result = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.add(result, 6)
        col.add(text("Free and open source (GNU GPL v3). Built on the work of the NefMoto ME7 flasher project. " +
            "Not made or approved by Volkswagen or Bosch. Use at your own risk.", 12f, C.DIM), 24)
        setContentView(ScrollView(this).apply { setBackgroundColor(C.BG); addView(col) })
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                else @Suppress("DEPRECATION") i.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && dev != null) read(dev) else say("USB permission refused", C.RED)
        }
    }

    override fun onStart() {
        super.onStart()
        val f = IntentFilter(action)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, RECEIVER_NOT_EXPORTED) else registerReceiver(receiver, f)
    }
    override fun onStop() { super.onStop(); try { unregisterReceiver(receiver) } catch (_: Exception) {} }

    private fun say(s: String, color: Int = C.DIM) = ui.post { status.text = s; status.setTextColor(color) }

    private fun start() {
        if (busy) return
        val um = getSystemService(USB_SERVICE) as? UsbManager ?: run { say("This phone has no USB host support", C.RED); return }
        val dev = um.deviceList.values.firstOrNull { UsbIds.supported(it) } ?: run { say("No KKL cable found. Check the OTG adapter.", C.AMBER); return }
        if (um.hasPermission(dev)) read(dev)
        else um.requestPermission(dev, PendingIntent.getBroadcast(this, 0, Intent(action).setPackage(packageName), if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
    }

    private fun read(dev: UsbDevice) {
        if (busy) return
        busy = true; result.removeAllViews()
        say("Waking the engine ECU… (takes up to 10 seconds)", C.AMBER)
        thread(name = "kline") {
            val um = getSystemService(USB_SERVICE) as UsbManager
            var port: KlinePort? = null
            try {
                val conn = um.openDevice(dev) ?: throw KwpError("Couldn't open the cable")
                port = if (dev.vendorId == UsbIds.FTDI) FtdiPort(conn, dev.getInterface(0)) else Ch340Port(conn, dev.getInterface(0))
                val k = Kwp2000(port)
                val how = k.connect()
                say("Connected: $how. Reading…", C.AMBER)
                val info = EcuInfo.read(k)
                k.stop()
                val v = Verdict.of(info)
                val g = k.greeting
                ui.post { show(info, v, g); say("Done – nothing was changed in the ECU.", C.GREEN) }
            } catch (e: Exception) {
                say(e.message ?: "Couldn't talk to the ECU", C.RED)
            } finally {
                port?.close(); busy = false
            }
        }
    }

    internal fun show(info: EcuInfo, v: Verdict, greeting: String? = null) {
        result.add(card(v.color).apply {
            addView(text(v.title, 16f, v.color, true))
            v.notes.forEach { add(text(it, 13.5f, C.DIM), 8) }
        }, 14)
        result.add(card().apply {
            addView(text("What the ECU says", 15f, C.CYAN, true))
            info.lines().forEach { (k, s) -> add(text(k, 12.5f, C.DIM), 10); addView(text(s, 15f, C.TEXT)) }
            greeting?.let { add(text("Said in KW1281 first", 12.5f, C.DIM), 10); addView(text(it, 15f, C.TEXT)) }
        }, 12)
    }
}
