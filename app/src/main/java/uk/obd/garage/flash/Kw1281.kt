/*
 * OBD Garage Flash – the short KW1281 greeting some ME7 ECUs need before they will talk KWP2000.
 * Copyright (C) 2026 ServerGodz Ltd. Licensed under the GNU GPL v3 or later – see LICENSE.
 *
 * Block handling is ServerGodz's own KW1281 code from OBD Garage. The sequence (read the ident blocks, ACK each,
 * end with title 0x06 after the ECU's ACK, wait 1.5 s, slow init 0x01 again) is as documented by NefMoto
 * (docs/ME7-K-line-addresses.md, "KWP1281 then KWP2000 on 0x01"; KWP2000SettingsDefaults.TimeBetweenSlowInitForKWP2000MS).
 * Only ACK (0x09) and end-of-communication (0x06) blocks are ever sent. Read-only.
 */
package uk.obd.garage.flash

class Kw1281Greeting(private val port: KlinePort) {
    private var counter = 0

    private fun read(): Int = port.read(1000).also { if (it < 0) throw KwpError("The ECU stopped answering (KW1281)") }
    private fun writeEcho(b: Int) {
        port.write(b and 0xFF)
        if (port.read(100) != (b and 0xFF)) throw KwpError("Cable echo missing – is it a plain KKL cable?")
    }
    private fun recvAck(): Int { val b = read(); Thread.sleep(2); writeEcho(b.inv()); return b }
    private fun sendAck(b: Int) {
        writeEcho(b)
        val c = read()
        if (c != (b.inv() and 0xFF)) throw KwpError("Bad KW1281 acknowledge %02X for %02X".format(c, b))
    }

    private fun recvBlock(): Pair<Int, IntArray> {
        val len = recvAck(); counter = recvAck(); val title = recvAck()
        val data = IntArray((len - 3).coerceAtLeast(0)) { recvAck() }
        if (read() != 0x03) throw KwpError("Bad KW1281 block end")
        return title to data
    }

    private fun sendBlock(title: Int) {
        Thread.sleep(25)
        counter = (counter + 1) and 0xFF
        for (b in listOf(3, counter, title)) { Thread.sleep(2); sendAck(b) }
        writeEcho(0x03)
    }

    /** Runs the greeting; returns the ident text the ECU sent (e.g. part number + engine). */
    fun run(): String {
        val text = StringBuilder()
        repeat(40) {
            val (title, data) = recvBlock()
            if (title == 0x09) { sendBlock(0x06); return text.toString().replace(Regex("\\s+"), " ").trim() }
            if (title == 0xF6) data.forEach { if (it in 0x20..0x7E) text.append(it.toChar()) }
            sendBlock(0x09)
        }
        throw KwpError("Too many KW1281 blocks")
    }
}
