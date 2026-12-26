package com.moonlitball.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatAnalyzerTest {
    @Test fun estimatesTempoFromRegularPulseEnvelope() {
        val hopMs = 10.0
        val envelope = MutableList(2400) { 0.02f }
        for (time in 100 until envelope.size step 50) {
            envelope[time] = 1f
        }
        val result = BeatAnalyzer.analyze(envelope, hopMs)
        assertTrue(kotlin.math.abs(result.bpm - 120) <= 2)
        assertTrue(result.confidence > 0.5f)
        assertTrue(result.beatTimesMs.size > 20)
        assertEquals(1000L, result.beatTimesMs.first())
    }

    @Test fun extendsDetectedTempoAcrossFullSongDuration() {
        val analysis = BeatAnalysis(120, 0.9f, listOf(1000, 1500, 2000))
        val chart = BeatAnalyzer.createChart(analysis, durationMs = 3000)
        assertEquals(listOf(1000L, 1500L, 2000L, 2500L), chart.map { it.timeMs })
    }

    @Test fun convertsDetectedBeatsIntoAlternatingDanceLanes() {
        val analysis = BeatAnalysis(120, 0.9f, listOf(500, 1000, 1500, 2000))
        val chart = BeatAnalyzer.createChart(analysis)
        assertEquals(4, chart.size)
        assertEquals(listOf(500L, 1000L, 1500L, 2000L), chart.map { it.timeMs })
        assertEquals(DanceLane.LEFT, chart.first().lane)
        assertEquals(DanceLane.DOWN, chart.last().lane)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSilentEnvelope() {
        BeatAnalyzer.analyze(List(500) { 0f }, 10.0)
    }
}
