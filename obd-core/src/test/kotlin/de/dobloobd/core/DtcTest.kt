package de.dobloobd.core

import de.dobloobd.core.dtc.DtcDatabase
import de.dobloobd.core.obd.Dtc
import de.dobloobd.core.obd.DtcKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DtcTest {

    @Test
    fun `decodes SAE J2012 byte pairs`() {
        assertEquals("P0401", Dtc.decode(0x04, 0x01, DtcKind.STORED)?.code)
        assertEquals("P2463", Dtc.decode(0x24, 0x63, DtcKind.STORED)?.code)
        assertEquals("C0035", Dtc.decode(0x40, 0x35, DtcKind.STORED)?.code)
        assertEquals("B1A00", Dtc.decode(0x9A, 0x00, DtcKind.STORED)?.code)
        assertEquals("U0100", Dtc.decode(0xC1, 0x00, DtcKind.STORED)?.code)
        assertEquals("P242F", Dtc.decode(0x24, 0x2F, DtcKind.STORED)?.code)
        assertNull(Dtc.decode(0x00, 0x00, DtcKind.STORED))
    }

    @Test
    fun `parses CAN mode 03 response with count byte`() {
        val payload = listOf(0x43, 0x02, 0x04, 0x01, 0x24, 0x63)
        val dtcs = Dtc.parseResponse(payload, DtcKind.STORED, hasCountByte = true)
        assertEquals(listOf("P0401", "P2463"), dtcs.map { it.code })
    }

    @Test
    fun `parses legacy mode 03 response without count byte and skips padding`() {
        val payload = listOf(0x43, 0x01, 0x33, 0x00, 0x00, 0x00, 0x00)
        val dtcs = Dtc.parseResponse(payload, DtcKind.STORED, hasCountByte = false)
        assertEquals(listOf("P0133"), dtcs.map { it.code })
    }

    @Test
    fun `ignores response of wrong service`() {
        assertTrue(Dtc.parseResponse(listOf(0x47, 0x01, 0x04, 0x01), DtcKind.STORED, true).isEmpty())
    }

    @Test
    fun `classifies manufacturer specific codes`() {
        assertTrue(Dtc("P1101", DtcKind.STORED).isManufacturerSpecific)
        assertTrue(Dtc("B1A00", DtcKind.STORED).isManufacturerSpecific)
        assertFalse(Dtc("P0401", DtcKind.STORED).isManufacturerSpecific)
        assertFalse(Dtc("U0100", DtcKind.STORED).isManufacturerSpecific)
    }

    @Test
    fun `database resolves known codes and falls back for unknown`() {
        val db = DtcDatabase.loadDefault()
        assertTrue(db.size > 150)
        assertTrue(db.describe("p2463").contains("Partikelfilter"))
        assertTrue(db.describe("P1234").startsWith("Herstellerspezifischer Fiat-Code"))
        assertTrue(db.describe("P0499").contains("Abgasreinigung"))
        assertFalse(db.isKnown("P0499"))
    }
}
