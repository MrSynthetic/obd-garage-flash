package uk.obd.garage.flash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class Kwp2000Test {
    @Test fun connectsDirectAndReadsIdentity() {
        val ecu = SimEcu(setOf(0x11), SimEcu.DEMO)
        val k = Kwp2000(ecu)
        assertTrue(k.connect().startsWith("KWP2000 at address 11"))
        val info = EcuInfo.read(k)
        assertEquals("06A906032XX", info.part)
        assertEquals("0261000000", info.supplierHw)
        assertTrue(info.bosch); assertFalse(info.diesel)
        assertTrue(info.flashProblems().isEmpty())
        assertTrue(info.blockers().isEmpty())
        // never asks for the serial number or the VIN
        assertTrue(ecu.received.none { it[0] == 0x1A && (it[1] == 0x8C || it[1] == 0x90) })
    }

    @Test fun directAt01() {
        val k = Kwp2000(SimEcu(setOf(0x01), SimEcu.DEMO))
        assertTrue(k.connect().startsWith("KWP2000 at address 01"))
        assertNull(k.greeting)
    }

    @Test fun kw1281GreetingThenKwp2000() {
        val ecu = SimEcu(emptySet(), SimEcu.DEMO, handoff = true)
        val k = Kwp2000(ecu)
        assertEquals("KWP2000 at address 01 (after the KW1281 greeting)", k.connect())
        assertEquals("06A906032XX 1.8L R4/5VT SIM", k.greeting)
        // only ACK (09) and end-of-communication (06) blocks were sent in KW1281
        assertEquals(listOf(0x09, 0x09, 0x06), ecu.kwBlocksFromTester)
        assertEquals("06A906032XX", EcuInfo.read(k).part)
    }

    @Test fun engineRunningStaysKw1281() {
        try { Kwp2000(SimEcu(emptySet(), handoff = true, engineRunning = true)).connect(); fail() }
        catch (e: KwpError) { assertTrue(e.message!!.contains("Switch the engine OFF")) }
    }

    @Test fun nothingAnswering() {
        try { Kwp2000(SimEcu(emptySet())).connect(); fail() }
        catch (e: KwpError) { assertTrue(e.message!!.startsWith("Nothing answered")) }
    }

    @Test fun responsePendingIsWaitedFor() {
        val k = Kwp2000(SimEcu(setOf(0x11), SimEcu.DEMO, pendingFirst = true))
        k.connect()
        assertEquals("06A906032XX", EcuInfo.ascii(k.ident(0x87)))
    }

    @Test fun badChecksumIsAnError() {
        val ecu = SimEcu(setOf(0x11), SimEcu.DEMO)
        val k = Kwp2000(ecu); k.connect()
        ecu.corruptNext = true
        try { k.ident(0x87); fail() } catch (e: KwpError) { assertTrue(e.message!!.contains("checksum")) }
    }

    @Test fun refusedOptionIsNull() {
        val k = Kwp2000(SimEcu(setOf(0x11), mapOf()))
        k.connect()
        assertNull(k.ident(0x87))
    }

    /** Phase 1 is read-only: anything that could change the ECU is refused before a byte is sent. */
    @Test fun writeServicesAreBlocked() {
        val ecu = SimEcu(setOf(0x11), SimEcu.DEMO)
        val k = Kwp2000(ecu); k.connect()
        // 0x10 session, 0x27 security access, 0x31 routine (erase), 0x34 download, 0x36 transfer, 0x3B write, 0x14 clear codes
        for (s in listOf(0x10, 0x27, 0x31, 0x34, 0x35, 0x36, 0x37, 0x3B, 0x14, 0x11)) {
            try { k.request(intArrayOf(s, 0x00)); fail("service %02X went out".format(s)) }
            catch (e: KwpError) { assertTrue(e.message!!.contains("not allowed")) }
        }
        assertTrue(ecu.received.none { it[0] !in setOf(0x1A, 0x3E, 0x82) })
    }

    @Test fun flashStatusIsExplained() {
        val bad = EcuInfo("x", null, "0261000000", null, null, intArrayOf(0x82, 5, 3, 0x03))
        assertEquals(listOf("last flash failed (communication error)", "flash marked inconsistent (an unfinished write)"), bad.flashProblems())
        assertEquals(listOf("engine running", "immobiliser hasn't accepted the key"), bad.blockers())
        assertTrue(bad.lines().toMap()["Ready to program?"]!!.startsWith("No – engine running"))
    }
}
