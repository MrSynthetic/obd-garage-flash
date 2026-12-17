/*
 * OBD Garage Flash – plain-English verdict on what was read. Copyright (C) 2026 ServerGodz Ltd. GNU GPL v3 or later.
 */
package uk.obd.garage.flash

data class Verdict(val title: String, val color: Int, val notes: List<String>) {
    companion object {
        fun of(i: EcuInfo): Verdict {
            val notes = mutableListOf<String>()
            val problems = i.flashProblems(); val blockers = i.blockers()
            val (title, color) = when {
                i.supplierHw != null && !i.bosch -> "Not a Bosch ECU – this app doesn't support it" to C.RED
                i.diesel -> "Bosch diesel ECU – bench boot mode only, not supported here" to C.AMBER
                problems.isNotEmpty() -> "The ECU reports a flash problem – don't remap it" to C.RED
                i.bosch && i.flash != null -> "Looks like a Bosch ME7-type ECU" to C.GREEN
                else -> "Couldn't tell for sure" to C.AMBER
            }
            if (problems.isNotEmpty()) notes += "Problems: " + problems.joinToString("; ") + ". Get it checked by a specialist first."
            if (blockers.isNotEmpty()) notes += "Right now it would refuse to be programmed: " + blockers.joinToString(", ") + "."
            notes += "Check the label on the ECU says ME7 (ME7.1 / ME7.5) – the app can't read that word from every ECU."
            notes += "Nothing was changed. This version is read-only."
            return Verdict(title, color, notes)
        }
    }
}
