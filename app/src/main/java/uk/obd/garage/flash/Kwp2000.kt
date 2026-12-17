/*
 * OBD Garage Flash – KWP2000 (ISO 14230) over the K-line.
 * Copyright (C) 2026 ServerGodz Ltd. Licensed under the GNU GPL v3 or later – see LICENSE.
 *
 * Written from ISO 14230-2/-3. ME7-specific behaviour (connect addresses 0x11 / 0x01, key bytes EF 8F,
 * 1-byte headers after slow init, the W4 window, VAG ident option 0x9C = flash status) is as documented by
 * the NefMoto ME7 flasher (GPL-3, https://github.com/NefMoto/NefMotoOpenSource, docs/KWP2000.md).
 *
 * READ-ONLY SO FAR: only StartCommunication-by-slow-init, ReadEcuIdentification (0x1A), TesterPresent (0x3E)
 * and StopCommunication (0x82). Nothing here can change the ECU. See SAFETY.md before adding anything else.
 */
package uk.obd.garage.flash

import java.io.IOException

class KwpError(msg: String) : IOException(msg)

class Kwp2000(private val port: KlinePort, private val log: (String) -> Unit = {}) {
    var connected = false; private set
    var keyBytes: Pair<Int, Int>? = null; private set

    /** Services this phase is allowed to send. Anything else is refused before a byte goes out. */
    private val allowed = setOf(0x1A, 0x3E, 0x82)

    // ------------------------------------------------------------------ connect

    /** What the ECU said during the KW1281 greeting, if it needed one. */
    var greeting: String? = null; private set

    /**
     * Slow init (5 baud), as NefMoto does by default: address 0x01 first. If the ECU answers KW1281 there (keys 01 8A),
     * run the short KW1281 greeting, wait 1.5 s and wake 0x01 again – with the engine off that second wake is KWP2000.
     * Then 0x11 (direct KWP2000) as a fallback. Returns a short description.
     */
    fun connect(addresses: List<Int> = listOf(0x01, 0x11)): String {
        var last = "No answer from the engine ECU"
        for (addr in addresses) {
            try {
                var (k1, k2) = slowInit(addr)
                if (isKw1281(k1, k2) && addr == 0x01) {
                    greeting = Kw1281Greeting(port).run()
                    Thread.sleep(KW1281_GAP_MS)
                    val again = slowInit(addr); k1 = again.first; k2 = again.second
                    if (isKw1281(k1, k2)) throw KwpError("The ECU stayed in KW1281. Switch the engine OFF (ignition ON) and try again.")
                }
                keyBytes = k1 to k2
                if (k1 == 0xEF && k2 == 0x8F) {
                    connected = true
                    return "KWP2000 at address %02X%s".format(addr, if (greeting != null) " (after the KW1281 greeting)" else "")
                }
                last = if (isKw1281(k1, k2)) "The ECU answered only in KW1281 at %02X".format(addr)
                    else "Unexpected key bytes %02X %02X at %02X".format(k1, k2, addr)
                log(last)
            } catch (e: KwpError) {
                last = e.message ?: last; log(last)
                if (last.startsWith("The ECU stayed in KW1281")) throw e
            }
            Thread.sleep(W5_MS)
        }
        throw KwpError(last)
    }

    private fun isKw1281(k1: Int, k2: Int) = (k1 and 0x7F) == 0x01 && (k2 and 0x7F) == 0x0A

    private fun slowInit(addr: Int): Pair<Int, Int> {
        port.setBaud(10400)
        port.fiveBaud(addr)
        port.clear()
        val sync = port.read(W1_MAX_MS + USB_MARGIN_MS)
        if (sync < 0) throw KwpError("Nothing answered at address %02X".format(addr))
        if (sync != 0x55) throw KwpError("Bad sync byte %02X at %02X".format(sync, addr))
        val k1 = port.read(100); val k2 = port.read(100)
        if (k1 < 0 || k2 < 0) throw KwpError("Key bytes missing at %02X".format(addr))
        // W4 is a hard 25–50 ms window: no logging or other work in here.
        Thread.sleep(W4_MIN_MS)
        writeEcho(k2.inv() and 0xFF)
        // Only a KWP2000 wake sends the address complement back; KW1281 goes straight to its first block.
        if (!isKw1281(k1, k2)) {
            val comp = port.read(100)
            if (comp != (addr.inv() and 0xFF)) throw KwpError("ECU didn't confirm the connection (got %s)".format(if (comp < 0) "nothing" else "%02X".format(comp)))
        }
        return k1 to k2
    }

    // ------------------------------------------------------------------ messages

    private fun writeEcho(b: Int) {
        port.write(b)
        val e = port.read(100)
        if (e != b) throw KwpError("Cable echo missing – is it a plain KKL cable?")
    }

    /** One request, one answer. Handles "response pending" (7F xx 78). Returns the answer's data bytes. */
    fun request(data: IntArray): IntArray {
        if (!connected) throw KwpError("Not connected")
        require(data.isNotEmpty() && data.size <= 63)
        if (data[0] !in allowed) throw KwpError("Service %02X is not allowed in this version (read-only)".format(data[0]))
        Thread.sleep(P3_MIN_MS)
        val msg = intArrayOf(data.size) + data
        for (b in msg + checksum(msg)) { writeEcho(b); Thread.sleep(P4_MS) }
        val deadline = System.currentTimeMillis() + 5000
        while (true) {
            val r = readMessage(P2_MAX_MS + USB_MARGIN_MS)
            if (r.size >= 3 && r[0] == 0x7F && r[1] == data[0] && r[2] == 0x78 && System.currentTimeMillis() < deadline) continue
            return r
        }
    }

    private fun readMessage(firstTimeout: Long): IntArray {
        val fmt = port.read(firstTimeout)
        if (fmt < 0) throw KwpError("The ECU stopped answering")
        val head = mutableListOf(fmt)
        fun next(): Int = port.read(P1_MAX_MS + USB_MARGIN_MS).also { if (it < 0) throw KwpError("Answer cut short") ; head += it }
        if (fmt and 0xC0 != 0) { next(); next() }          // target + source
        var len = fmt and 0x3F
        if (len == 0) len = next()
        val body = IntArray(len) { next() }
        val cs = port.read(P1_MAX_MS + USB_MARGIN_MS)
        if (cs < 0) throw KwpError("Answer cut short")
        if (cs != checksum(head.toIntArray())) throw KwpError("Bad checksum – the line is noisy")
        return body
    }

    fun stop() {
        if (!connected) return
        try { request(intArrayOf(0x82)) } catch (_: Exception) {}
        connected = false
    }

    // ------------------------------------------------------------------ identification (read-only)

    /** ReadEcuIdentification option → answer bytes (after 5A <opt>), or null if refused. */
    fun ident(option: Int): IntArray? {
        val r = request(intArrayOf(0x1A, option))
        return if (r.size >= 2 && r[0] == 0x5A && r[1] == option) r.copyOfRange(2, r.size) else null
    }

    companion object {
        // ISO 14230-2 timings (ms); USB adds latency on Android, so reads get a margin.
        const val W1_MAX_MS = 450L   // NefMoto docs: 60–450 ms in practice
        const val W4_MIN_MS = 25L
        const val W5_MS = 300L
        const val KW1281_GAP_MS = 1500L   // NefMoto TimeBetweenSlowInitForKWP2000MS
        const val P1_MAX_MS = 20L
        const val P2_MAX_MS = 50L
        const val P3_MIN_MS = 55L
        const val P4_MS = 5L
        const val USB_MARGIN_MS = 150L

        fun checksum(b: IntArray): Int = b.sum() and 0xFF
    }
}
