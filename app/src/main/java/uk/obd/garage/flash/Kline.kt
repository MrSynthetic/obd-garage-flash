/*
 * OBD Garage Flash – K-line access over a KKL USB cable (FTDI or CH340).
 * Copyright (C) 2026 ServerGodz Ltd. Licensed under the GNU GPL v3 or later – see LICENSE.
 * This file is ServerGodz's own KKL driver from OBD Garage, released here under the GPL.
 */
package uk.obd.garage.flash

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import java.io.IOException

/** Raw K-line access: what a KKL (VAG-COM 409.1) cable gives you. Everything sent is echoed back. */
interface KlinePort {
    val name: String
    fun setBaud(baud: Int)
    fun setBreak(on: Boolean)
    fun write(b: Int)
    fun writeAll(b: ByteArray) { for (x in b) write(x.toInt() and 0xFF) }
    /** Next byte, or -1 on timeout. */
    fun read(timeoutMs: Long): Int
    fun clear()
    fun close()

    /** Send an address at 5 baud by toggling the break line: start bit, 8 data bits (8N1, as ME7 expects), stop bit. */
    fun fiveBaud(address: Int) {
        val b = address and 0xFF
        val bitNs = 200_000_000L
        setBreak(false)
        var next = System.nanoTime()
        fun bit(v: Boolean) { waitUntil(next); setBreak(!v); next += bitNs }
        bit(false)
        for (i in 0 until 8) bit((b shr i) and 1 == 1)
        bit(true)
        waitUntil(next)
    }
}

internal fun waitUntil(tNs: Long) {
    while (true) {
        val left = tNs - System.nanoTime()
        if (left <= 0) return
        if (left > 3_000_000) Thread.sleep((left - 2_000_000) / 1_000_000)
    }
}

object UsbIds {
    const val FTDI = 0x0403
    const val WCH = 0x1A86
    fun supported(d: UsbDevice) = d.vendorId == FTDI || d.vendorId == WCH
}

internal fun usbBulkEndpoints(intf: UsbInterface): Pair<UsbEndpoint, UsbEndpoint> {
    var ein: UsbEndpoint? = null; var eout: UsbEndpoint? = null
    for (i in 0 until intf.endpointCount) {
        val e = intf.getEndpoint(i)
        if (e.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
        if (e.direction == UsbConstants.USB_DIR_IN) ein = e else eout = e
    }
    if (ein == null || eout == null) throw IOException("Cable has no data endpoints")
    return ein to eout
}

/** FTDI FT232R/RL – the chip in most VAG-COM KKL 409.1 cables. */
class FtdiPort(private val conn: UsbDeviceConnection, private val intf: UsbInterface) : KlinePort {
    override val name = "KKL cable (FTDI)"
    private val epIn: UsbEndpoint
    private val epOut: UsbEndpoint
    private val buf = ArrayDeque<Int>()
    private val rx = ByteArray(512)
    private var dataValue = 0x0008 // 8N1

    init {
        if (!conn.claimInterface(intf, true)) throw IOException("Couldn't claim the USB cable")
        val (i, o) = usbBulkEndpoints(intf); epIn = i; epOut = o
        ctl(0, 0)            // reset
        ctl(9, 2)            // latency timer 2 ms – needed for byte-by-byte KW1281 timing
        ctl(2, 0)            // no flow control
        ctl(1, 0x0101)       // DTR on
        ctl(1, 0x0200)       // RTS off
        ctl(4, dataValue)    // 8N1, break off
        setBaud(10400)
    }

    private fun ctl(req: Int, value: Int, index: Int = 1) {
        if (conn.controlTransfer(0x40, req, value, index, null, 0, 500) < 0) throw IOException("USB control request $req failed")
    }

    override fun setBaud(baud: Int) {
        // FT232R: 3 MHz / (n + frac/8), frac encoded with this lookup
        val eighths = ((3_000_000L * 8) + baud / 2) / baud
        val whole = (eighths shr 3).toInt()
        val frac = (eighths and 7).toInt()
        val code = intArrayOf(0, 3, 2, 4, 1, 5, 6, 7)[frac]
        val value = whole or ((code and 3) shl 14)
        val index = code shr 2
        if (conn.controlTransfer(0x40, 3, value, index, null, 0, 500) < 0) throw IOException("Couldn't set baud rate")
    }

    override fun setBreak(on: Boolean) = ctl(4, if (on) dataValue or 0x4000 else dataValue)

    override fun write(b: Int) {
        if (conn.bulkTransfer(epOut, byteArrayOf(b.toByte()), 1, 300) != 1) throw IOException("USB write failed – cable unplugged?")
    }
    override fun writeAll(b: ByteArray) {
        if (conn.bulkTransfer(epOut, b, b.size, 500) != b.size) throw IOException("USB write failed – cable unplugged?")
    }

    override fun read(timeoutMs: Long): Int {
        val end = System.currentTimeMillis() + timeoutMs
        while (buf.isEmpty()) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) return -1
            val n = conn.bulkTransfer(epIn, rx, rx.size, minOf(left, 50L).toInt().coerceAtLeast(1))
            if (n > 2) {
                // every max-packet chunk starts with 2 modem-status bytes
                val mps = epIn.maxPacketSize
                var p = 0
                while (p < n) {
                    val end2 = minOf(n, p + mps)
                    for (k in p + 2 until end2) buf.addLast(rx[k].toInt() and 0xFF)
                    p += mps
                }
            }
        }
        return buf.removeFirst()
    }

    override fun clear() {
        buf.clear()
        try { ctl(0, 1) } catch (_: IOException) {} // purge RX
        while (conn.bulkTransfer(epIn, rx, rx.size, 5) > 2) { /* drain */ }
    }

    override fun close() { try { conn.releaseInterface(intf); conn.close() } catch (_: Exception) {} }
}

/** WCH CH340/CH341 – used by many cheap "KKL" clones. */
class Ch340Port(private val conn: UsbDeviceConnection, private val intf: UsbInterface) : KlinePort {
    override val name = "KKL cable (CH340)"
    private val epIn: UsbEndpoint
    private val epOut: UsbEndpoint
    private val buf = ArrayDeque<Int>()
    private val rx = ByteArray(256)

    init {
        if (!conn.claimInterface(intf, true)) throw IOException("Couldn't claim the USB cable")
        val (i, o) = usbBulkEndpoints(intf); epIn = i; epOut = o
        val two = ByteArray(2)
        ctlIn(0x5F, 0, 0, two)
        ctlOut(0xA1, 0, 0)
        setBaud(10400)
        ctlIn(0x95, 0x2518, 0, two)
        ctlOut(0x9A, 0x2518, 0xC3)          // enable RX/TX, 8 data bits
        ctlIn(0x95, 0x0706, 0, two)
        ctlOut(0xA1, 0x501F, 0xD90A)
        setBaud(10400)
        ctlOut(0xA4, (1 shl 5).inv() and 0xFF, 0) // DTR on, RTS off (active-low)
        ctlIn(0x95, 0x0706, 0, two)
    }

    private fun ctlOut(req: Int, value: Int, index: Int) {
        if (conn.controlTransfer(0x40, req, value, index, null, 0, 500) < 0) throw IOException("USB request failed")
    }
    private fun ctlIn(req: Int, value: Int, index: Int, b: ByteArray) {
        if (conn.controlTransfer(0xC0, req, value, index, b, b.size, 500) < 0) throw IOException("USB request failed")
    }

    override fun setBaud(baud: Int) {
        var factor = 1532620800L / baud
        var divisor = 3L
        while (factor > 0xFFF0 && divisor > 0) { factor = factor shr 3; divisor-- }
        factor = 0x10000 - factor
        divisor = divisor or 0x80
        ctlOut(0x9A, 0x1312, ((factor and 0xFF00) or divisor).toInt())
        ctlOut(0x9A, 0x0F2C, (factor and 0xFF).toInt())
    }

    override fun setBreak(on: Boolean) {
        val r = ByteArray(2)
        ctlIn(0x95, 0x1805, 0, r)
        var lo = r[0].toInt() and 0xFF; var hi = r[1].toInt() and 0xFF
        if (on) { lo = lo and 1.inv(); hi = hi and 0x40.inv() } else { lo = lo or 1; hi = hi or 0x40 }
        ctlOut(0x9A, 0x1805, (hi shl 8) or lo)
    }

    override fun write(b: Int) {
        if (conn.bulkTransfer(epOut, byteArrayOf(b.toByte()), 1, 300) != 1) throw IOException("USB write failed – cable unplugged?")
    }
    override fun writeAll(b: ByteArray) {
        if (conn.bulkTransfer(epOut, b, b.size, 500) != b.size) throw IOException("USB write failed – cable unplugged?")
    }

    override fun read(timeoutMs: Long): Int {
        val end = System.currentTimeMillis() + timeoutMs
        while (buf.isEmpty()) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) return -1
            val n = conn.bulkTransfer(epIn, rx, rx.size, minOf(left, 50L).toInt().coerceAtLeast(1))
            for (k in 0 until n) buf.addLast(rx[k].toInt() and 0xFF)
        }
        return buf.removeFirst()
    }

    override fun clear() { buf.clear(); while (conn.bulkTransfer(epIn, rx, rx.size, 5) > 0) { } }
    override fun close() { try { conn.releaseInterface(intf); conn.close() } catch (_: Exception) {} }
}
