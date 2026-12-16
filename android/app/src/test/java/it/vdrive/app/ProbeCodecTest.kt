package it.vdrive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeCodecTest {
    @Test
    fun allowsOnlyAdapterSetupAndListening() {
        listOf("ATI", "STI", "STDI", "STP 54", "STP71", "STPBR 50000", "STCMM 0", "STMA", "VTSWGP FCAN1", "VTSWGP FCAN0", "ATZ")
            .forEach { assertTrue(it, ProbeCodec.isAllowed(it)) }
        // Ascolto non silenzioso, altre velocità, altri interruttori e qualsiasi trasmissione restano fuori.
        listOf("STCMM 1", "STPBR 500000", "VTSWGP P1S1", "VTSWGP KWF1", "STP 5", "ATMA", "STM", "18DAF1103E00", "14FFFFFF", "STPO")
            .forEach { assertFalse(it, ProbeCodec.isAllowed(it)) }
    }

    @Test
    fun busSetupCommandsPassTheCommandPolicy() {
        val allowed = { command: String ->
            ObdCodec.isAllowed(command) || ExploreCodec.isAllowed(command) || ProbeCodec.isAllowed(command) ||
                DiagCodec.isAllowed(command, null, null, 0)
        }
        CanBus.entries.flatMap { it.setup }.forEach { assertTrue(it, allowed(it)) }
        // L'OBD di legge del motore: protocollo automatico, versione e filtro della risposta a 11 bit.
        listOf("ATSP0", "ATDPN", "ATCRA7E8", "ATCRA18DAF110").forEach { assertTrue(it, allowed(it)) }
        assertFalse(allowed("ATCRA7DF"))
    }

    @Test
    fun keepsTheMainBusOutOfTheListening() {
        assertEquals(listOf(52, 54, 72), ProbeCodec.listenPresets(listOf(31, 33, 34, 52, 54, 72)))
    }

    @Test
    fun readsOkAndRejection() {
        assertTrue(ProbeCodec.accepted("OK\r\r>"))
        assertFalse(ProbeCodec.accepted("?\r\r>"))
    }

    @Test
    fun summarisesCapturedFrames() {
        val raw = "STMA\r06A1122334455\r06A1122334456\r0C2AABB\r1E3F41004101020304\rCAN ERROR\rBUFFER FULL\r>"
        val capture = ProbeCodec.parseCapture(raw)
        assertEquals(4, capture.frames)
        assertEquals(setOf("06A", "0C2", "1E3F4100"), capture.identifiers)
        assertEquals(2, capture.errors)
        assertEquals("06A1122334455", capture.samples.first())
    }
}
