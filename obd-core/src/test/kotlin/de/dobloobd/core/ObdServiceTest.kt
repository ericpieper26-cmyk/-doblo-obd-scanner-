package de.dobloobd.core

import de.dobloobd.core.elm.BusType
import de.dobloobd.core.obd.DtcKind
import de.dobloobd.core.obd.ObdService
import de.dobloobd.core.transport.SimulatedTransport
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ObdServiceTest {

    @Test
    fun `full session against simulated Doblo`() = runTest {
        val sim = SimulatedTransport(latencyMs = 0)
        val obd = ObdService(sim)

        val info = obd.connect()
        assertEquals(BusType.CAN_11, info.bus)
        assertTrue(info.version.contains("ELM327"))

        assertEquals("ZFA26300000771932", obd.readVin())

        val stored = obd.readDtcs(DtcKind.STORED)
        assertEquals(listOf("P0401", "P2463"), stored.single().dtcs.map { it.code })
        assertTrue(stored.single().ecu.startsWith("Motorsteuergerät"))

        val all = obd.readAllDtcs()
        assertEquals(3, all.ecus.single().dtcs.size)
        assertTrue(all.problems.isEmpty())

        val status = obd.readMonitorStatus()!!
        assertTrue(status.milOn)
        assertTrue(status.isDiesel)

        val supported = obd.supportedPids()
        assertTrue(0x0C in supported && 0x42 in supported)
        assertEquals(12.7, obd.readPid(0x42)!!.value, 0.001)

        val clear = obd.clearDtcs()
        assertTrue(clear.single().success)
        assertTrue(obd.readDtcs(DtcKind.STORED).isEmpty())
        assertFalse(obd.readMonitorStatus()!!.milOn)
    }

    @Test
    fun `clear is rejected while engine runs`() = runTest {
        val sim = SimulatedTransport(latencyMs = 0)
        val obd = ObdService(sim)
        obd.connect()
        sim.setEngineRunning(true)
        val result = obd.clearDtcs().single()
        assertFalse(result.success)
        assertTrue(result.message.contains("Motor aus"))
        assertEquals(2, obd.readDtcs(DtcKind.STORED).single().dtcs.size)
    }

    @Test
    fun `many stored codes arrive as multi frame`() = runTest {
        val codes = listOf("P0401", "P2463", "P0299", "P0087", "P0380")
        val obd = ObdService(SimulatedTransport(latencyMs = 0, initialDtcs = codes, pendingDtcs = emptyList()))
        obd.connect()
        assertEquals(codes, obd.readDtcs(DtcKind.STORED).single().dtcs.map { it.code })
    }

    @Test
    fun `finds Fiat manufacturer codes when generic OBD reports none`() = runTest {
        // Situation am Doblo: Glühwendel-Leuchte an, Mode 03/07 leer.
        val sim = SimulatedTransport(latencyMs = 0, initialDtcs = emptyList(), pendingDtcs = emptyList())
        val obd = ObdService(sim)
        obd.connect()

        assertTrue(obd.readAllDtcs().ecus.isEmpty())
        assertTrue(obd.readMonitorStatus()!!.milOn)

        val fiat = obd.readManufacturerDtcs()
        assertEquals("KWP2000 29 Bit (Adresse 10)", fiat.route?.name)
        assertEquals(listOf("P0380", "P0670"), fiat.dtcs.map { it.code })
        assertTrue(fiat.dtcs.all { it.kind == DtcKind.MANUFACTURER && it.detail!!.contains("aktiv") })

        // Nach der Fiat-Abfrage funktioniert generisches OBD weiter (Protokoll wiederhergestellt).
        assertEquals(12.7, obd.readPid(0x42)!!.value, 0.001)

        val clear = obd.clearDtcs()
        assertTrue(clear.all { it.success }, clear.toString())
        assertTrue(obd.readManufacturerDtcs().dtcs.isEmpty())
    }

    @Test
    fun `29 bit vehicle like Erics Doblo - generic, live and Fiat memory`() = runTest {
        val sim = SimulatedTransport(latencyMs = 0, initialDtcs = emptyList(), pendingDtcs = emptyList(), canId29 = true)
        val obd = ObdService(sim)
        val info = obd.connect()
        assertEquals(BusType.CAN_29, info.bus)

        val status = obd.readMonitorStatus()!!
        assertTrue(status.ecu!!.startsWith("Motorsteuergerät"))
        assertTrue(obd.livePids().any { it.pid == 0x0C })
        assertEquals("ZFA26300000771932", obd.readVin())

        val fiat = obd.readManufacturerDtcs()
        // Bei 29-Bit-Fahrzeugen werden die 29-Bit-Routen zuerst probiert.
        assertTrue(fiat.route!!.protocol == "7")
        assertEquals(listOf("P0380", "P0670"), fiat.dtcs.map { it.code })
        assertEquals(12.7, obd.readPid(0x42)!!.value, 0.001)
    }

    @Test
    fun `scans all control units and clears every reachable one`() = runTest {
        val sim = SimulatedTransport(latencyMs = 0, initialDtcs = emptyList(), pendingDtcs = emptyList(), canId29 = true)
        val obd = ObdService(sim)
        obd.connect()

        val progress = mutableListOf<String>()
        val results = obd.readAllEcus { progress += it }
        assertEquals(9, progress.size)
        val reachable = results.filter { it.route != null }.associate { it.ecu to it.dtcs.map { d -> d.code } }
        assertEquals(mapOf("Motorsteuergerät" to listOf("P0380", "P0670"), "Airbag" to listOf("B1A00")), reachable)

        val cleared = obd.clearDtcs()
        assertTrue(cleared.all { it.success }, cleared.toString())
        assertEquals(3, cleared.size) // Mode 04 + Motor + Airbag
        assertTrue(obd.readAllEcus().all { it.dtcs.isEmpty() })
        assertEquals(12.7, obd.readPid(0x42)!!.value, 0.001)
    }

    @Test
    fun `Doblo engine - narrow UDS mask avoids buffer overflow`() = runTest {
        val sim = SimulatedTransport(
            latencyMs = 0, initialDtcs = emptyList(), pendingDtcs = emptyList(),
            canId29 = true, engineUdsLikeDoblo = true,
        )
        val obd = ObdService(sim)
        obd.connect()
        val engine = obd.readManufacturerDtcs()
        assertEquals("UDS 29 Bit (Adresse 10)", engine.route?.name)
        assertEquals(listOf("P0380", "P0670"), engine.dtcs.map { it.code })
        assertTrue(!engine.truncated)
        assertTrue(obd.clearDtcs().all { it.success })
        assertTrue(obd.readManufacturerDtcs().dtcs.isEmpty())
    }

    @Test
    fun `buffer full keeps partial data instead of failing`() = runTest {
        val elm = de.dobloobd.core.elm.Elm327(object : de.dobloobd.core.transport.ObdTransport {
            override val isOpen = true
            override suspend fun open() {}
            override fun close() {}
            override suspend fun send(command: String, timeoutMs: Long) =
                if (command.startsWith("AT")) "OK\r"
                else "18DAF110100B5902FF038013\r18DAF110210906701309\rBUFFER FULL\r"
        })
        // Bus manuell auf 29 Bit stellen
        elm.setProtocol("7")
        val msgs = elm.obd("190209")
        assertTrue(elm.lastResponseTruncated)
        val dtcs = de.dobloobd.core.obd.ManufacturerDiagnostics.parseUds(msgs.single().payload)!!
        assertEquals(listOf("P0380", "P0670"), dtcs.map { it.code })
    }

    @Test
    fun `reconnects after the adapter dropped the connection`() = runTest {
        val sim = SimulatedTransport(latencyMs = 0, canId29 = true)
        val obd = ObdService(sim)
        obd.connect()
        sim.close() // Adapter trennt (wie im Feldtest nach dem Scan)
        assertEquals("ZFA26300000771932", obd.withReconnect { readVin() })
        assertTrue(obd.withReconnect { livePids() }.isNotEmpty())
    }
}
