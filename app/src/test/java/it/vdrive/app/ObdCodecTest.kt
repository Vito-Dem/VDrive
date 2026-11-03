package it.vdrive.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdCodecTest {
    @Test
    fun blocksWriteCommands() {
        assertFalse(ObdCodec.isAllowed("04"))
        assertFalse(ObdCodec.isAllowed("14"))
        assertFalse(ObdCodec.isAllowed("ATMA"))
        assertTrue(ObdCodec.isAllowed(" 010c "))
    }

    @Test
    fun parsesRpmWithSpacesAndPrompt() {
        assertEquals(1726.0, ObdCodec.parseRpm("SEARCHING...\r41 0C 1A F8 \r\r>")!!, 0.0)
    }

    @Test
    fun parsesSpeed() {
        assertEquals(100, ObdCodec.parseSpeedKmh("410D64\r"))
    }

    @Test
    fun rejectsMissingData() {
        assertNull(ObdCodec.parseRpm("NO DATA\r"))
        assertNull(ObdCodec.parseRpm("410C1A\r"))
        assertTrue(ObdCodec.hasError("UNABLE TO CONNECT\r"))
    }

    @Test
    fun decodesSupportedPids() {
        val pids = ObdCodec.parseSupportedPids("4100BE3FA813\r", 0x00)
        assertEquals(setOf(1, 3, 4, 5, 6, 7, 11, 12, 13, 14, 15, 16, 17, 19, 21, 28, 31, 32), pids)
    }

    @Test
    fun mergesSupportedPidsFromSeveralEcus() {
        val pids = ObdCodec.parseSupportedPids("41200000001\r412080000000\r", 0x20)
        assertEquals(setOf(0x21), pids)
    }
}
