package it.vdrive.app

import it.vdrive.app.recording.FuelAmounts
import it.vdrive.app.recording.FuelFill
import it.vdrive.app.recording.RecorderEvent
import it.vdrive.app.recording.RecorderMachine
import it.vdrive.app.recording.RecorderState
import it.vdrive.app.recording.TripCalculator
import it.vdrive.app.recording.TripPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingLogicTest {
    private fun run(vararg events: RecorderEvent) =
        events.fold(RecorderState.Idle) { state, event -> RecorderMachine.next(state, event) }

    private fun point(seconds: Long, speed: Double? = 0.0, maf: Double? = null, fuel: Double? = null) =
        TripPoint(seconds * 1000, speed, null, 800.0, maf, fuel)

    @Test
    fun normalTripReachesRecordingAndFinishes() {
        val recording = run(
            RecorderEvent.CarConnected, RecorderEvent.AdapterConnected, RecorderEvent.EngineRunning,
        )
        assertEquals(RecorderState.Recording, recording)
        assertEquals(RecorderState.Finishing, RecorderMachine.next(recording, RecorderEvent.EngineOffTimeout))
    }

    @Test
    fun lostLinkCanResumeTheSameTrip() {
        val lost = run(
            RecorderEvent.CarConnected, RecorderEvent.AdapterConnected,
            RecorderEvent.EngineRunning, RecorderEvent.LinkLost,
        )
        assertEquals(RecorderState.Reconnecting, lost)
        assertEquals(RecorderState.Recording, RecorderMachine.next(lost, RecorderEvent.AdapterConnected))
        assertEquals(RecorderState.Finishing, RecorderMachine.next(lost, RecorderEvent.AdapterUnavailable))
    }

    @Test
    fun missingAdapterNeverStartsATrip() {
        assertEquals(RecorderState.Idle, run(RecorderEvent.CarConnected, RecorderEvent.AdapterUnavailable))
        assertEquals(RecorderState.Idle, run(RecorderEvent.EngineRunning))
    }

    @Test
    fun largeGapsDoNotInventDistance() {
        assertEquals(0.0, TripCalculator.summarize(listOf(point(0, 100.0), point(3600, 100.0))).distanceKm, 0.0)
    }

    @Test
    fun fuelRateIsPreferredOverEstimate() {
        val measured = TripCalculator.summarize(listOf(point(0, maf = 20.0, fuel = 6.0), point(10)))
        val estimated = TripCalculator.summarize(listOf(point(0, maf = 20.0), point(10)))
        assertFalse(measured.fuelEstimated)
        assertEquals(6.0 * 10 / 3600, measured.fuelLiters!!, 1e-9)
        assertTrue(estimated.fuelEstimated)
    }

    @Test
    fun engineOffBurnsNoFuelEvenWithABogusMaf() {
        val running = point(0, maf = 20.0)
        val stopped = { seconds: Long -> TripPoint(seconds * 1000, 0.0, null, 0.0, 178.9, null) }
        val withStop = TripCalculator.summarize(listOf(running, stopped(10), stopped(20)))
        val withoutStop = TripCalculator.summarize(listOf(running, stopped(10)))
        assertEquals(withoutStop.fuelLiters!!, withStop.fuelLiters!!, 1e-9)
        assertTrue(withStop.fuelEstimated)
    }

    @Test
    fun engineOffAloneIsNotFuelData() {
        val stopped = { seconds: Long -> TripPoint(seconds * 1000, 0.0, null, 0.0, 178.9, null) }
        assertNull(TripCalculator.summarize(listOf(stopped(0), stopped(10))).fuelLiters)
    }

    @Test
    fun realConsumptionIgnoresFirstFill() {
        val fills = listOf(FuelFill(0, 1000, 50.0, true), FuelFill(1, 1400, 10.0, false), FuelFill(2, 2000, 40.0, true))
        assertEquals(5.0, TripCalculator.realLitersPer100Km(fills)!!, 1e-9)
        assertNull(TripCalculator.realLitersPer100Km(fills.take(2)))
    }

    @Test
    fun realConsumptionHandlesMissingDetails() {
        val fills = listOf(
            FuelFill(0, 1000, 50.0, true),
            FuelFill(1, null, null, true),
            FuelFill(2, 2000, 40.0, true),
            FuelFill(3, null, 10.0, false),
            FuelFill(4, 2500, 20.0, true),
        )
        assertNull(TripCalculator.realLitersPer100Km(fills.take(3)))
        assertEquals(6.0, TripCalculator.realLitersPer100Km(fills)!!, 1e-9)
    }

    @Test
    fun twoFuelAmountsGiveTheThird() {
        val complete = FuelAmounts(40.0, 1.659, 66.36)
        assertEquals(complete, FuelAmounts(40.0, 1.659, null).completed())
        assertEquals(complete, FuelAmounts(40.0, null, 66.36).completed())
        assertEquals(complete, FuelAmounts(null, 1.659, 66.36).completed())
        assertEquals(FuelAmounts(null, null, 50.0), FuelAmounts(null, null, 50.0).completed())
        assertFalse(FuelAmounts(0.5, null, 500.0).completed().isValid)
        assertTrue(FuelAmounts(null, null, null).completed().isValid)
    }

    @Test
    fun distanceBetweenPointsIsPlausible() {
        val meters = TripCalculator.distanceMeters(41.0, 16.0, 41.0, 16.01)
        assertTrue(meters in 830.0..850.0)
    }

    @Test
    fun faultCodesFromSingleLineAndCanFrames() {
        assertEquals(setOf("P0401", "C0300"), ObdCodec.parseFaultCodes("43 02 04 01 43 00\r", "43"))
        assertEquals(setOf("P0401"), ObdCodec.parseFaultCodes("43 04 01 00 00 00 00\r", "43"))
        assertEquals(
            setOf("P0401", "P2002", "U0100", "B1234"),
            ObdCodec.parseFaultCodes("00A\r0:4704040120\r1:02C1009234\r", "47"),
        )
        assertTrue(ObdCodec.parseFaultCodes("NO DATA\r", "43").isEmpty())
    }

    @Test
    fun sensorValuesAreDecoded() {
        assertEquals(90, ObdCodec.parseCoolantC("41 05 82"))
        assertEquals(12.0, ObdCodec.parseFuelRateLitersPerHour("41 5E 00 F0")!!, 0.0)
        assertEquals(14.1, ObdCodec.parseVoltage("14.1V\r")!!, 0.0)
        assertFalse(ObdCodec.isAllowed("04"))
    }
}
