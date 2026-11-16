package it.vdrive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagCodecTest {
    private val now = 1_000_000L
    private val permit = ClearPermit(address = 0x28, expiresAtMs = now + 60_000)

    private fun allowed(command: String, permit: ClearPermit? = null, target: Int? = 0x28) =
        DiagCodec.isAllowed(command, permit, target, now)

    @Test
    fun allowsReadingAndAddressing() {
        assertTrue(allowed("ATSH DA28F1"))
        assertTrue(allowed("ATCRA18DAF128"))
        assertTrue(allowed("ATFCSH18DA28F1"))
        assertTrue(allowed("ATST19"))
        assertTrue(allowed("19 02 FF"))
        assertTrue(allowed("1800FF00"))
        assertTrue(allowed("22F187"))
        assertEquals(0x28, DiagCodec.targetOf("atsh da28f1"))
        assertNull(DiagCodec.targetOf("ATSHDAF1F1"))
    }

    @Test
    fun clearingNeedsAValidPermitForTheAddressedEcu() {
        assertFalse(allowed("14FFFFFF"))
        assertTrue(allowed("14FFFFFF", permit))
        assertTrue(allowed("14 FF 00", permit))
        assertTrue(allowed("1003", permit))
        assertFalse(allowed("14FFFFFF", permit, target = 0x10))
        assertFalse(allowed("14FFFFFF", permit, target = null))
        assertFalse(allowed("14FFFFFF", permit.copy(expiresAtMs = now)))
    }

    @Test
    fun blocksWritingAndRiskyServicesEvenWithAPermit() {
        val risky = listOf(
            "2EF19000", "2F012303", "3101FF00", "2701", "1101", "2803", "8502", "3400", "3D00",
            "04", "1002", "ATMA", "ATSHDB33F1", "14", "1902FF00AA",
        )
        risky.forEach { assertFalse(it, allowed(it, permit)) }
        assertFalse(ObdCodec.isAllowed("14FFFFFF"))
    }

    @Test
    fun readsSingleAndMultiFramePayloads() {
        assertEquals(listOf(0x7E, 0x00), DiagCodec.payload("7E 00 \r\r>"))
        val multi = "00B\r0: 59 02 FF 04 01 00\r1: 2F 22 02 00 08 00 00\r\r>"
        assertEquals(11, DiagCodec.payload(multi)!!.size)
        assertEquals(listOf(0x54), DiagCodec.payload("7F 14 78\r54\r>"))
        assertNull(DiagCodec.payload("NO DATA\r>"))
    }

    @Test
    fun decodesUdsFaultsAndSkipsInactiveOnes() {
        val bytes = DiagCodec.payload("00F\r0: 59 02 FF 04 01 00\r1: 2F 20 02 00 08 C0 01\r2: 13 50\r>")
        val faults = DiagCodec.parseUdsFaults(bytes)!!
        assertEquals(listOf("P0401-00", "P2002-00"), faults.map { it.fullCode })
        assertEquals(listOf("presente ora", "in sospeso", "memorizzato"), DiagCodec.describeStatus(DiagProtocol.UDS, 0x2F))
        assertTrue(DiagCodec.parseUdsFaults(listOf(0x59, 0x02, 0xFF))!!.isEmpty())
        assertNull(DiagCodec.parseUdsFaults(listOf(0x7F, 0x19, 0x11)))
    }

    @Test
    fun decodesKwpFaultsAndNegativeResponses() {
        val faults = DiagCodec.parseKwpFaults(listOf(0x58, 0x02, 0x04, 0x01, 0x60, 0x90, 0x12, 0x20))!!
        assertEquals(listOf("P0401", "B1012"), faults.map { it.fullCode })
        assertEquals(listOf("presente ora"), DiagCodec.describeStatus(DiagProtocol.KWP, 0x60))
        assertEquals(0x11, DiagCodec.negativeCode(DiagCodec.payload("7F 19 11\r>"), 0x19))
        assertNull(DiagCodec.negativeCode(listOf(0x59, 0x02), 0x19))
    }

    @Test
    fun findsRespondingEcusWithOrWithoutLengthByte() {
        val raw = "18DAF110027E00\r18 DA F1 28 7E 00\r18DAF1587F3E11\r7E8064100\r>"
        assertEquals(setOf(0x10, 0x28, 0x58), DiagCodec.respondingAddresses(raw))
    }

    @Test
    fun readsTextIdentifiers() {
        val bytes = listOf(0x62, 0xF1, 0x87) + "51880000 ".map { it.code }
        assertEquals("51880000", DiagCodec.parseIdentifier(bytes, 0xF187))
        assertNull(DiagCodec.parseIdentifier(bytes, 0xF195))
        assertTrue(DiagCodec.isClearAccepted(listOf(0x54)))
        assertFalse(DiagCodec.isClearAccepted(listOf(0x7F, 0x14, 0x22)))
    }
}
