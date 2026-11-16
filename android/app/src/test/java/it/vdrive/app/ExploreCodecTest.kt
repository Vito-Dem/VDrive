package it.vdrive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreCodecTest {
    @Test
    fun allowsOnlyReadServices() {
        listOf("010C", "01A6", "020500", "0601", "0902", "22F190", "2201AB", "2101", "1A87").forEach {
            assertTrue(it, ExploreCodec.isAllowed(it))
        }
        listOf("2E0100AA", "2F010003", "3101FF00", "2701", "1101", "04", "14FFFFFF", "0205", "22F1", "21010203", "1003").forEach {
            assertFalse(it, ExploreCodec.isAllowed(it))
        }
    }

    @Test
    fun readsSupportBitmaps() {
        assertEquals(setOf(0x01, 0x03, 0x20), ExploreCodec.parseSupport(listOf(0x41, 0x00, 0xA0, 0x00, 0x00, 0x01), 0x01, 0x00))
        assertEquals(setOf(0x22), ExploreCodec.parseSupport(listOf(0x42, 0x20, 0x00, 0x40, 0x00, 0x00, 0x00), 0x02, 0x20))
        assertTrue(ExploreCodec.parseSupport(listOf(0x7F, 0x01, 0x11), 0x01, 0x00).isEmpty())
        assertTrue(ExploreCodec.isSupportPid(0x40))
        assertFalse(ExploreCodec.isSupportPid(0x41))
    }

    @Test
    fun extractsPositiveDataPerService() {
        assertEquals(listOf(0x1A, 0xF8), ExploreCodec.positiveData(listOf(0x41, 0x0C, 0x1A, 0xF8), 0x01, 0x0C))
        assertEquals(listOf(0x41), ExploreCodec.positiveData(listOf(0x62, 0xF1, 0x87, 0x41), 0x22, 0xF187))
        assertNull(ExploreCodec.positiveData(listOf(0x62, 0xF1, 0x88, 0x41), 0x22, 0xF187))
        assertNull(ExploreCodec.positiveData(listOf(0x7F, 0x22, 0x31), 0x22, 0xF187))
        assertEquals(listOf(0x5A), ExploreCodec.positiveData(listOf(0x42, 0x05, 0x00, 0x5A), 0x02, 0x05))
    }

    @Test
    fun decodesKnownPids() {
        assertEquals("1726 giri/min", ExploreCodec.decode(0x01, 0x0C, listOf(0x1A, 0xF8)))
        assertEquals("85 °C", ExploreCodec.decode(0x01, 0x05, listOf(125)))
        assertEquals("spia spenta, errori memorizzati: 1", ExploreCodec.decode(0x01, 0x01, listOf(0x01, 0, 0, 0)))
        assertEquals("gasolio", ExploreCodec.decode(0x01, 0x51, listOf(4)))
        assertNull(ExploreCodec.decode(0x01, 0x7A, listOf(1, 2, 3)))
        assertEquals("Filtro antiparticolato: pressione differenziale banco 1", ExploreCodec.name(0x01, 0x7A))
    }

    @Test
    fun decodesTextAndVin() {
        val vin = "ZAR94000007123456".map { it.code }
        assertEquals("ZAR94000007123456", ExploreCodec.decode(0x09, 0x02, listOf(1) + vin))
        assertEquals("51935284", ExploreCodec.decode(0x22, 0xF187, "51935284".map { it.code }))
        assertNull(ExploreCodec.decode(0x22, 0x1234, listOf(0x00, 0x8F, 0x12)))
        assertEquals("Codice ricambio", ExploreCodec.name(0x22, 0xF187))
        assertEquals("Identificativo 1234", ExploreCodec.name(0x22, 0x1234))
    }

    @Test
    fun decodesMonitorResultsAndFlagsFailures() {
        // Monitor 01 (sonda lambda 1-1): due test, il secondo fuori dai limiti.
        val bytes = listOf(0x46) +
            listOf(0x01, 0x81, 0x0A, 0x0A, 0x00, 0x05, 0x00, 0x0B, 0x00) +
            listOf(0x01, 0x82, 0x0C, 0x00, 0x20, 0x00, 0x00, 0x00, 0x10)
        val text = ExploreCodec.decode(0x06, 0x01, ExploreCodec.positiveData(bytes, 0x06, 0x01)!!)!!
        assertTrue(text, text.startsWith("test 81: 2560 (limiti 1280–2816)"))
        assertTrue(text, text.endsWith("FUORI LIMITE"))
        assertEquals("Sonda lambda 1-1", ExploreCodec.name(0x06, 0x01))
    }

    @Test
    fun keepsValuesWithinServerLimits() {
        val long = "A".repeat(400).map { it.code }
        assertEquals(ExploreCodec.MAX_DECODED_CHARS, ExploreCodec.decode(0x22, 0x1234, long)!!.length)
        assertEquals(1024, ExploreCodec.hex(List(600) { 0xAB }).length)
        val identifier = listOf(0x62, 0xF1, 0x95) + "X".repeat(60).map { it.code }
        assertEquals(40, DiagCodec.parseIdentifier(identifier, 0xF195)!!.length)
    }

    @Test
    fun estimatesFullScanDuration() {
        assertEquals(3932L, ExploreCodec.fullScanSeconds(65536))
    }
}
