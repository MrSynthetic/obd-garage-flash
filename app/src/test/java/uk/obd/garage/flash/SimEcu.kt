package uk.obd.garage.flash

/**
 * A pretend ME7 engine ECU on a pretend KKL cable, for tests. No real car or cable is ever touched in tests.
 * Echoes every byte like a real K-line.
 * - [addresses]: answers slow init there with KWP2000 keys EF 8F straight away (a "direct" image).
 * - [handoff]: answers 0x01 with KW1281 (keys 01 8A), sends ident blocks, and after the tester ends the
 *   greeting the next 0x01 wake answers KWP2000 – unless [engineRunning], then it stays KW1281.
 */
class SimEcu(
    val addresses: Set<Int> = setOf(0x11),
    val ident: Map<Int, IntArray> = emptyMap(),
    val handoff: Boolean = false,
    val engineRunning: Boolean = false,
    val pendingFirst: Boolean = false,
) : KlinePort {
    override val name = "Sim"
    private val out = ArrayDeque<Int>()
    private var addr = -1
    private enum class St { IDLE, KEYS_KWP, KEYS_1281, KWP, KW_SEND, KW_RECV }
    private var st = St.IDLE
    private val msg = mutableListOf<Int>()
    val received = mutableListOf<IntArray>()
    val kwBlocksFromTester = mutableListOf<Int>()   // titles
    var corruptNext = false
    var greeted = false; private set

    override fun setBaud(baud: Int) {}
    override fun setBreak(on: Boolean) {}
    override fun fiveBaud(address: Int) {
        addr = address; msg.clear(); out.clear()
        st = when {
            address == 0x01 && handoff && (!greeted || engineRunning) -> { out += listOf(0x55, 0x01, 0x8A); St.KEYS_1281 }
            address == 0x01 && handoff && greeted -> { out += listOf(0x55, 0xEF, 0x8F); St.KEYS_KWP }
            address in addresses -> { out += listOf(0x55, 0xEF, 0x8F); St.KEYS_KWP }
            else -> St.IDLE
        }
    }
    override fun clear() {}
    override fun close() {}
    override fun read(timeoutMs: Long): Int = out.removeFirstOrNull() ?: -1

    // ---- KW1281 side
    private val blocks = ArrayDeque<List<Int>>()
    private var sending: List<Int> = emptyList(); private var si = 0
    private var cnt = 0
    private val rx = mutableListOf<Int>()

    private fun startBlock(title: Int, data: List<Int> = emptyList()) {
        cnt = (cnt + 1) and 0xFF
        sending = listOf(data.size + 3, cnt, title) + data + 0x03; si = 0
        st = St.KW_SEND; sendNext()
    }
    private fun sendNext() {
        out += sending[si]
        if (si == sending.size - 1) { st = St.KW_RECV; rx.clear() }   // block end: no ack, now the tester talks
    }

    override fun write(b: Int) {
        out += b // echo
        when (st) {
            St.KEYS_KWP -> { out += addr.inv() and 0xFF; st = St.KWP }
            St.KEYS_1281 -> {
                blocks.clear()
                blocks += listOf(0xF6) + "06A906032XX ".map { it.code }
                blocks += listOf(0xF6) + "1.8L R4/5VT SIM".map { it.code }
                val first = blocks.removeFirst(); startBlock(first[0], first.drop(1))
            }
            St.KW_SEND -> { check(b == sending[si].inv() and 0xFF) { "bad ack from tester" }; si++; sendNext() }
            St.KW_RECV -> {
                rx += b
                val len = rx[0]
                if (rx.size <= len) { out += b.inv() and 0xFF; return }   // ack every byte but the end
                check(b == 0x03)
                cnt = rx[1]; val title = rx[2]; kwBlocksFromTester += title
                when (title) {
                    0x09 -> if (blocks.isNotEmpty()) { val n = blocks.removeFirst(); startBlock(n[0], n.drop(1)) } else startBlock(0x09)
                    0x06 -> { greeted = true; st = St.IDLE }
                    else -> error("tester sent KW1281 title %02X".format(title))
                }
            }
            St.KWP -> {
                msg += b
                val len = msg[0] and 0x3F
                if (msg.size == len + 2) {
                    val data = msg.subList(1, 1 + len).toIntArray()
                    check(msg.last() == (msg.dropLast(1).sum() and 0xFF)) { "tester sent a bad checksum" }
                    msg.clear(); received += data
                    answer(data)
                }
            }
            St.IDLE -> {}
        }
    }

    private var pendingSent = false
    private fun answer(d: IntArray) {
        if (pendingFirst && !pendingSent) { pendingSent = true; send(intArrayOf(0x7F, d[0], 0x78)) }
        val r = when (d[0]) {
            0x1A -> ident[d[1]]?.let { intArrayOf(0x5A, d[1]) + it } ?: intArrayOf(0x7F, 0x1A, 0x12)
            0x3E -> intArrayOf(0x7E)
            0x82 -> intArrayOf(0xC2)
            else -> intArrayOf(0x7F, d[0], 0x11)
        }
        send(r)
    }

    private fun send(r: IntArray) {
        val m = intArrayOf(r.size) + r
        val cs = m.sum() and 0xFF
        out += m.toList()
        out += if (corruptNext) { corruptNext = false; cs xor 0x01 } else cs
    }

    companion object {
        fun ascii(s: String) = s.map { it.code }.toIntArray()
        /** A made-up ME7-style identity – not a real car's numbers. */
        val DEMO = mapOf(
            0x87 to ascii("06A906032XX "),
            0x88 to ascii("SIM0000000"),
            0x92 to ascii("0261000000"),
            0x94 to ascii("1037000000"),
            0x9B to ascii("SIMULATED"),
            0x9C to intArrayOf(0x00, 0x02, 0x02, 0x00),
        )
    }
}
