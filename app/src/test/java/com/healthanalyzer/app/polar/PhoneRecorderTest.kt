package com.healthanalyzer.app.polar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneRecorderTest {
    private val start = 1_765_000_000_000L

    @Test fun readingsLandOnTheirSecond() {
        val recorder = PhoneRecorder(start)
        recorder.add(start + 200, 120)
        recorder.add(start + 1_100, 121)
        // Bluetooth down for 3 seconds.
        recorder.add(start + 5_000, 125)
        val entity = recorder.entity("ABC123", "Polar H10", nowMs = 0)
        assertEquals("120,121,0,0,0,125", entity.bpmCsv)
        assertEquals(3, recorder.readings)
        assertTrue(entity.phoneCopy)
        assertEquals("ABC123#$start#phone", entity.id)
        assertEquals(start + 6_000, entity.endEpochMs)
    }

    @Test fun implausibleReadingsAreGaps() {
        val recorder = PhoneRecorder(start)
        recorder.add(start, 0)
        recorder.add(start + 1_000, 300)
        recorder.add(start + 2_000, 130)
        assertEquals("0,0,130", recorder.entity("A", "Polar H10", 0).bpmCsv)
    }

    @Test fun rrIntervalsKeepBreaks() {
        val recorder = PhoneRecorder(start)
        recorder.add(start, 120, listOf(500, 498))
        recorder.markBreak()
        recorder.markBreak()
        recorder.add(start + 9_000, 121, listOf(495))
        assertEquals("500,498,-1,495", recorder.entity("A", "Polar H10", 0).rrMsCsv)
    }

    @Test fun resumeCarriesOn() {
        val first = PhoneRecorder(start).apply { add(start, 120, listOf(500)) }
        val resumed = PhoneRecorder.resume(first.entity("A", "Polar H10", 0))
        resumed.add(start + 2_000, 122, listOf(490))
        val entity = resumed.entity("A", "Polar H10", 0)
        assertEquals("120,0,122", entity.bpmCsv)
        assertEquals("500,490", entity.rrMsCsv)
    }

    @Test fun jitterAroundSecondBoundaryLeavesNoGap() {
        val recorder = PhoneRecorder(start)
        listOf(20L, 980L, 2_010L, 2_990L).forEachIndexed { i, offset -> recorder.add(start + offset, 120 + i) }
        assertEquals("120,121,122,123", recorder.entity("A", "Polar H10", 0).bpmCsv)
        assertEquals(4, recorder.readings)
    }

    @Test fun twoPacketsInOneSecondKeepTheGrid() {
        val recorder = PhoneRecorder(start)
        recorder.add(start + 1_000, 120)
        recorder.add(start + 1_100, 121)
        // The next readings stay on their own seconds.
        recorder.add(start + 2_000, 122)
        recorder.add(start + 3_000, 123)
        assertEquals("0,120,122,123", recorder.entity("A", "Polar H10", 0).bpmCsv)
        assertEquals(3, recorder.readings)
    }

    @Test fun lostContactBreaksRrIntervals() {
        val recorder = PhoneRecorder(start)
        recorder.add(start, 120, listOf(500))
        recorder.add(start + 1_000, 0, listOf(900))
        recorder.add(start + 2_000, 121, listOf(495))
        assertEquals("500,-1,495", recorder.entity("A", "Polar H10", 0).rrMsCsv)
    }

    @Test fun readingsFarAfterTheStartAreIgnored() {
        val recorder = PhoneRecorder(start)
        recorder.add(start + (PhoneRecorder.MAX_HOURS + 1) * 3_600_000L, 120)
        assertEquals(0, recorder.readings)
        assertEquals("", recorder.entity("A", "Polar H10", 0).bpmCsv)
    }
}
