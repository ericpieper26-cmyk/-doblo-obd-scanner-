package de.dobloobd.core

import de.dobloobd.core.dtc.DtcDatabase
import de.dobloobd.core.obd.ManufacturerDiagnostics
import de.dobloobd.core.obd.StartDiagnosis
import de.dobloobd.core.transport.TcpTransport
import de.dobloobd.core.transport.TransportException
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StartDiagnosisTest {
    private fun run(vararg v: Pair<Double, Double>) = StartDiagnosis().apply { v.forEach { add(it.first, it.second) } }.result

    @Test
    fun `Erics log from 28 December is reported as too little pressure`() {
        val r = run(0.0 to 0.0, 175.0 to 20.0, 195.0 to 50.0, 190.0 to 56.0, 198.0 to 60.0, 198.0 to 64.0, 196.0 to 10.0, 0.0 to 0.0)!!
        assertEquals(64.0, r.maxRailBar)
        assertTrue(r.pressureTooLow)
    }

    @Test
    fun `no false alarm when engine starts or already runs`() {
        val r = run(190.0 to 100.0, 200.0 to 150.0, 210.0 to 190.0, 850.0 to 300.0)!!
        assertTrue(r.started && !r.pressureTooLow)
        assertNull(run(850.0 to 280.0, 840.0 to 280.0))
        assertTrue(!run(190.0 to 40.0)!!.pressureTooLow)
        assertTrue(!run(190.0 to 210.0, 190.0 to 260.0, 190.0 to 280.0)!!.pressureTooLow)
    }

    @Test
    fun `second attempt replaces the first`() {
        val r = run(190.0 to 64.0, 190.0 to 60.0, 190.0 to 60.0, 0.0 to 0.0, 200.0 to 40.0, 200.0 to 56.0)!!
        assertEquals(56.0, r.maxRailBar)
    }

    @Test
    fun `pending only code is shown with readable failure type`() {
        val d = ManufacturerDiagnostics.parseUds(listOf(0x59, 0x02, 0xCF, 0x00, 0x89, 0x13, 0x04))!!.single()
        assertEquals("P0089", d.code)
        assertEquals("ausstehend, Fehlerart 13 = Unterbrechung", d.detail)
    }

    @Test
    fun `injector circuit texts exist`() {
        val db = DtcDatabase.loadDefault()
        assertTrue(listOf("P0261", "P0262", "P0265", "P0268", "P0271").all(db::isKnown))
    }

    @Test
    fun `asks for the current wifi on every attempt`() = runTest {
        var calls = 0
        val t = TcpTransport("127.0.0.1", 1) { calls++; throw IOException("Handy ist nicht im WLAN des Adapters") }
        repeat(2) { assertTrue(assertFailsWith<TransportException> { t.open() }.message!!.contains("nicht im WLAN")) }
        assertEquals(2, calls)
    }
}
