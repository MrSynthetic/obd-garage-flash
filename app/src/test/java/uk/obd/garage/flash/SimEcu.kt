package uk.obd.garage.flash

/**
 * A pretend ME7 engine ECU on a pretend KKL cable, for tests. No real car or cable is ever touched in tests.
 * Echoes every byte like a real K-line, answers slow init at [addresses] with keys EF 8F, and answers
 * ReadEcuIdentification from [ident].
 */
class SimEcu(
    val addresses: Set<Int> = setOf(0x11),
    val ident: Map<Int, IntArray> = emptyMap(),
    val kw1281At: Set<Int> = emptySet(),
    val pendingFirst: Boolean = false,
) : KlinePort {
    override val name = "Sim"
    private val out = ArrayDeque<Int>()
    private var addr = -1
    private var stage = 0          // 0 idle, 1 waiting for ~KB2, 2 session
    private val msg = mutableListOf<Int>()
    val received = mutableListOf<IntArray>()
    var corruptNext = false

    override fun setBaud(baud: Int) {}
    override fun setBreak(on: Boolean) {}
    override fun fiveBaud(address: Int) {
        addr = address; msg.clear()
        when (address) {
            in addresses -> { out += listOf(0x55, 0xEF, 0x8F); stage = 1 }
            in kw1281At -> { out += listOf(0x55, 0x01, 0x8A); stage = 1 }
            else -> stage = 0
        }
    }
    override fun clear() {}
    override fun close() {}
    override fun read(timeoutMs: Long): Int = out.removeFirstOrNull() ?: -1

    override fun write(b: Int) {
        out += b // echo
        when (stage) {
            1 -> { out += addr.inv() and 0xFF; stage = 2 }
            2 -> {
                msg += b
                val len = msg[0] and 0x3F
                if (msg.size == len + 2) {
                    val data = msg.subList(1, 1 + len).toIntArray()
                    check(msg.last() == (msg.dropLast(1).sum() and 0xFF)) { "tester sent a bad checksum" }
                    msg.clear(); received += data
                    answer(data)
                }
            }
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
