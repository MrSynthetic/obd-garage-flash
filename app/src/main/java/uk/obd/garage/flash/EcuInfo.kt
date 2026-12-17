/*
 * OBD Garage Flash – what the engine ECU says about itself (read-only).
 * Copyright (C) 2026 ServerGodz Ltd. Licensed under the GNU GPL v3 or later – see LICENSE.
 *
 * Option numbers: ISO 14230-3 ReadEcuIdentification. 0x9B (VAG calibration id) and 0x9C (VAG flash status:
 * consistency, attempts, successful attempts, programming preconditions) as documented by NefMoto
 * (Communication/KWP2000Constants.cs, KWP2000Identification.cs). Serial number (0x8C) and VIN (0x90) are never read.
 */
package uk.obd.garage.flash

data class EcuInfo(
    val part: String?, val swNumber: String?, val supplierHw: String?, val supplierSw: String?,
    val calibration: String?, val flash: IntArray?,
) {
    val bosch get() = supplierHw?.replace(" ", "")?.let { it.startsWith("0261") || it.startsWith("0281") } == true
    val diesel get() = supplierHw?.replace(" ", "")?.startsWith("0281") == true

    /** Problems the ECU itself reports with its flash memory (byte 0 of 0x9C). */
    fun flashProblems(): List<String> {
        val f = flash ?: return emptyList()
        val p = mutableListOf<String>()
        if (f[0] and 0x01 != 0) p += "ECU says it can't be programmed"
        if (f[0] and 0x02 != 0) p += "last flash failed (communication error)"
        if (f[0] and 0x04 != 0) p += "flash defect reported"
        if (f[0] and 0x08 != 0) p += "EEPROM error reported"
        if (f[0] and 0x80 != 0) p += "flash marked inconsistent (an unfinished write)"
        return p
    }

    /** Reasons the ECU would refuse a programming session right now (byte 3 of 0x9C). */
    fun blockers(): List<String> {
        val f = flash ?: return emptyList()
        val p = mutableListOf<String>()
        if (f[3] and 0x01 != 0) p += "engine running"
        if (f[3] and 0x02 != 0) p += "immobiliser hasn't accepted the key"
        if (f[3] and 0x04 != 0) p += "security lock-out timer running"
        if (f[3] and 0xF8 != 0) p += "other condition (%02X)".format(f[3] and 0xF8)
        return p
    }

    fun lines(): List<Pair<String, String>> = buildList {
        part?.let { add("VW part number" to it) }
        swNumber?.let { add("VW software number" to it) }
        supplierHw?.let { add("Bosch/maker hardware number" to it) }
        supplierSw?.let { add("Bosch/maker software number" to it) }
        calibration?.let { add("Calibration" to it) }
        flash?.let { f ->
            add("Times flashed" to "${f[1]} attempt${if (f[1] == 1) "" else "s"}, ${f[2]} successful")
            add("Flash memory" to flashProblems().joinToString("; ").ifEmpty { "No problems reported" })
            add("Ready to program?" to blockers().joinToString(", ").ifEmpty { "No blockers reported" }.let { if (blockers().isEmpty()) it else "No – $it" })
        }
    }

    companion object {
        fun ascii(b: IntArray?): String? = b?.filter { it in 0x20..0x7E }?.map { it.toChar() }?.joinToString("")?.trim()?.ifEmpty { null }

        fun read(k: Kwp2000): EcuInfo {
            fun o(x: Int) = try { k.ident(x) } catch (e: KwpError) { null }
            return EcuInfo(ascii(o(0x87)), ascii(o(0x88)), ascii(o(0x92)), ascii(o(0x94)), ascii(o(0x9B)), o(0x9C)?.takeIf { it.size >= 4 })
        }
    }
}
