package de.dobloobd.core

import de.dobloobd.core.elm.BusType
import de.dobloobd.core.elm.ElmError
import de.dobloobd.core.elm.ElmResponse
import de.dobloobd.core.elm.FrameAssembler
import de.dobloobd.core.obd.MonitorStatus
import de.dobloobd.core.obd.Pids
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParserTest {

    @Test
    fun `cleans echo, searching and detects errors`() {
        val c = ElmResponse.clean("0100\rSEARCHING...\r7E8 06 41 00 BE 3F A8 13\r\r", "0100")
        assertEquals(listOf("7E8 06 41 00 BE 3F A8 13"), c.lines)
        assertNull(c.error)

        assertEquals(ElmError.NO_DATA, ElmResponse.clean("NO DATA\r", "03").error)
        assertEquals(ElmError.UNABLE_TO_CONNECT, ElmResponse.clean("SEARCHING...\rUNABLE TO CONNECT\r", "0100").error)
        assertEquals(ElmError.CAN_ERROR, ElmResponse.clean("CAN ERROR", "0100").error)
        assertEquals(ElmError.UNKNOWN_COMMAND, ElmResponse.clean("?", "ATXYZ").error)
    }

    @Test
    fun `detects bus type from ATDPN`() {
        assertEquals(BusType.CAN_11, BusType.fromDpn("A6"))
        assertEquals(BusType.CAN_29, BusType.fromDpn("7"))
        assertEquals(BusType.LEGACY, BusType.fromDpn("A3"))
    }

    @Test
    fun `assembles single and multi frame CAN 11 bit responses per ECU`() {
        val lines = listOf(
            "7E8 10 14 49 02 01 5A 46 41",
            "7E9 06 41 00 BE 3F A8 13",
            "7E8 21 32 36 33 30 30 30 30",
            "7E8 22 30 37 37 31 39 33 32",
        )
        val msgs = FrameAssembler.assemble(lines, BusType.CAN_11)
        assertEquals(2, msgs.size)
        val vin = msgs.first { it.header == "7E8" }
        assertEquals(20, vin.payload.size)
        assertEquals("ZFA26300000771932", vin.payload.drop(3).map { it.toChar() }.joinToString(""))
        assertEquals(listOf(0x41, 0x00, 0xBE, 0x3F, 0xA8, 0x13), msgs.first { it.header == "7E9" }.payload)
    }

    @Test
    fun `assembles CAN 29 bit response`() {
        val msgs = FrameAssembler.assemble(listOf("18 DA F1 10 03 41 05 7B"), BusType.CAN_29)
        assertEquals("18DAF110", msgs.single().header)
        assertEquals(listOf(0x41, 0x05, 0x7B), msgs.single().payload)
    }

    @Test
    fun `decodes PIDs`() {
        assertEquals(850.0, Pids.decode(listOf(0x41, 0x0C, 0x0D, 0x48))!!.value)
        assertEquals(83.0, Pids.decode(listOf(0x41, 0x05, 0x7B))!!.value)
        assertEquals(12.7, Pids.decode(listOf(0x41, 0x42, 0x31, 0x9C))!!.value, 0.001)
        assertEquals(400.0, Pids.decode(listOf(0x41, 0x23, 0x0F, 0xA0))!!.value, 0.001)
        assertNull(Pids.decode(listOf(0x41, 0x0C, 0x0D)))
    }

    @Test
    fun `parses supported PID bitmask`() {
        val s = Pids.parseSupported(listOf(0x41, 0x00, 0x98, 0x3B, 0xA0, 0x13))
        assertTrue(listOf(0x01, 0x04, 0x05, 0x0C, 0x0D, 0x20).all { it in s })
        assertFalse(0x02 in s)
    }

    @Test
    fun `parses diesel monitor status`() {
        val st = MonitorStatus.parse(listOf(0x41, 0x01, 0x82, 0x0F, 0xE1, 0xA1))
        assertNotNull(st)
        assertTrue(st.milOn)
        assertEquals(2, st.dtcCount)
        assertTrue(st.isDiesel)
        val dpf = st.monitors.first { it.name.contains("DPF") }
        assertTrue(dpf.complete)
        val egr = st.monitors.first { it.name.startsWith("AGR") }
        assertFalse(egr.complete)
    }

    @Test
    fun `parses CAN lines without spaces`() {
        val msgs = FrameAssembler.assemble(listOf("7E8044301038000"), BusType.CAN_11)
        assertEquals(listOf(0x43, 0x01, 0x03, 0x80), msgs.single().payload)
        val m29 = FrameAssembler.assemble(listOf("18DAF11003410C1A"), BusType.CAN_29)
        assertEquals(listOf(0x41, 0x0C, 0x1A), m29.single().payload)
    }

    @Test
    fun `parses UDS and KWP manufacturer DTC responses`() {
        val uds = de.dobloobd.core.obd.ManufacturerDiagnostics.parseUds(
            listOf(0x59, 0x02, 0xFF, 0x03, 0x80, 0x13, 0x09, 0x06, 0x70, 0x00, 0x00, 0x01, 0x18, 0x00, 0x00),
        )!!
        assertEquals(listOf("P0380"), uds.map { it.code }) // Status 0 wird ignoriert
        assertTrue(uds.single().detail!!.contains("aktiv"))
        assertTrue(uds.single().detail!!.contains("Fehlerart 13"))

        val kwp = de.dobloobd.core.obd.ManufacturerDiagnostics.parseKwp(listOf(0x58, 0x02, 0x03, 0x80, 0xE0, 0x24, 0x63, 0x20))!!
        assertEquals(listOf("P0380", "P2463"), kwp.map { it.code })
        assertTrue(kwp[0].detail!!.startsWith("aktiv"))
        assertTrue(kwp[1].detail!!.startsWith("gespeichert"))
        assertNull(de.dobloobd.core.obd.ManufacturerDiagnostics.parseKwp(listOf(0x7F, 0x18, 0x11)))
    }
}
