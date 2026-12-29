package com.moonlitball.rhythm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BeatAnalyzerTest {

    @Test fun overlappingWindowCandidatesDoNotChainAcrossMultipleBeats() {
        val candidates = listOf(
            0L to 0.9, 200L to 0.9, 400L to 0.9,
            500L to 0.9, 700L to 0.9, 900L to 0.9
        )
        val merged = BeatAnalyzer.mergeBeatCandidates(
            candidates, 10.0, listOf(TempoSegment(0, 5_000, 120, 0.9f))
        )
        // A rolling "previous candidate" comparison chains all six candidates
        // into one group; fixed cluster anchors preserve separate beat groups.
        assertEquals(listOf(100L, 450L, 800L), merged)
    }

    @Test fun subdivisionRejectsWeakTransientNoise() {
        val novelty = FloatArray(101) { 0.10f }
        novelty[50] = 0.22f
        val subdivisions = BeatAnalyzer.detectSubdivisionOnsets(
            novelty, 10.0, listOf(0L, 1_000L)
        )
        assertTrue(subdivisions.isEmpty())
    }

    @Test fun subdivisionKeepsOneClearStrongOffbeatPerBeat() {
        val novelty = FloatArray(201) { 0.08f }
        novelty[50] = 0.70f
        novelty[150] = 0.65f
        val subdivisions = BeatAnalyzer.detectSubdivisionOnsets(
            novelty, 10.0, listOf(0L, 1_000L, 2_000L)
        )
        assertEquals(listOf(500L, 1_500L), subdivisions)
    }

    @Test fun prefersSlowerPulseWhenInterveningHalfBeatsAreConsistentlyWeaker() {
        val hopMs = 10.0
        val envelope = MutableList(2_400) { 0.02f }
        // A 60 BPM pulse with weaker off-beat transients halfway between beats.
        for (time in 100 until envelope.size step 100) {
            envelope[time] = 1.0f
            if (time + 50 < envelope.size) envelope[time + 50] = 0.68f
        }
        val result = BeatAnalyzer.analyze(envelope, hopMs)
        assertTrue(kotlin.math.abs(result.bpm - 60) <= 2)
    }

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

    @Test fun estimatesTempoWithChangingVolumeAndBackgroundNoise() {
        val hopMs = 10.0
        val envelope = MutableList(3_000) { index ->
            0.018f + ((index % 17) * 0.0002f)
        }
        var beat = 80
        var count = 0
        while (beat < envelope.size) {
            val amplitude = if (count % 4 == 0) 0.45f else 0.9f
            envelope[beat] = amplitude
            if (beat + 1 < envelope.size) envelope[beat + 1] = amplitude * 0.35f
            beat += 60 // 100 BPM
            count++
        }
        val result = BeatAnalyzer.analyze(envelope, hopMs)
        assertTrue(kotlin.math.abs(result.bpm - 100) <= 2)
        assertTrue(result.beatTimesMs.size > 30)
    }

    @Test fun tracksTempoChangeAcrossSongSections() {
        val hopMs = 10.0
        val envelope = MutableList(3_600) { 0.015f }
        // First 18 seconds: 120 BPM; second 18 seconds: 150 BPM.
        for (time in 100 until 1_800 step 50) envelope[time] = 0.9f
        for (time in 1_820 until envelope.size step 40) envelope[time] = 0.9f

        val result = BeatAnalyzer.analyze(envelope, hopMs)
        assertTrue(result.tempoSegments.any { kotlin.math.abs(it.bpm - 120) <= 2 })
        assertTrue(result.tempoSegments.any { kotlin.math.abs(it.bpm - 150) <= 3 })
        assertTrue(result.beatTimesMs.zipWithNext().any { (a, b) -> b - a in 390L..410L })
    }

    @Test fun chartUsesLastDetectedTempoWhenExtendingBeyondAnalysisWindow() {
        val analysis = BeatAnalysis(
            120, 0.9f, listOf(1_000L, 1_500L, 2_000L),
            listOf(TempoSegment(0, 2_000, 120, 0.9f), TempoSegment(2_000, 3_000, 150, 0.9f))
        )
        val chart = BeatAnalyzer.createChart(analysis, durationMs = 3_500)
        assertEquals(listOf(1_000L, 1_500L, 2_000L, 2_400L, 2_800L, 3_200L), chart.map { it.timeMs })
    }

    @Test fun analyzesCombinedFrequencyBandFeatures() {
        val hopMs = 10.0
        val size = 2_400
        val broadband = MutableList(size) { 0.01f }
        val low = MutableList(size) { 0.005f }
        val mid = MutableList(size) { 0.004f }
        val high = MutableList(size) { 0.003f }
        for (beat in 100 until size step 50) {
            low[beat] = 0.8f
            broadband[beat] = 0.7f
        }
        val result = BeatAnalyzer.analyze(
            BeatFeatureEnvelope(broadband, low, mid, high), hopMs
        )
        assertTrue(kotlin.math.abs(result.bpm - 120) <= 2)
        assertTrue(result.beatTimesMs.size > 20)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMismatchedFrequencyBandLengths() {
        BeatAnalyzer.analyze(
            BeatFeatureEnvelope(List(100) { 0.1f }, List(99) { 0.1f }, List(100) { 0.1f }, List(100) { 0.1f }),
            10.0
        )
    }

    @Test fun rejectsNonFiniteEnergyValues() {
        val envelope = MutableList(500) { 0.02f }
        envelope[100] = Float.NaN
        try {
            BeatAnalyzer.analyze(envelope, 10.0)
            throw AssertionError("Expected invalid PCM data to be rejected")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun classifiesBeatAccentsFromFrequencyBandDominance() {
        val size = 2_400
        val broadband = MutableList(size) { 0.01f }
        val low = MutableList(size) { 0.001f }
        val mid = MutableList(size) { 0.001f }
        val high = MutableList(size) { 0.001f }
        val expected = listOf(BeatAccent.KICK, BeatAccent.SNARE, BeatAccent.CYMBAL)
        var beat = 100
        var count = 0
        while (beat < size) {
            broadband[beat] = 1f
            when (count % 3) {
                0 -> low[beat] = 1f
                1 -> mid[beat] = 1f
                else -> high[beat] = 1f
            }
            beat += 50
            count++
        }
        val result = BeatAnalyzer.analyze(
            BeatFeatureEnvelope(broadband, low, mid, high), 10.0
        )
        assertTrue(result.beatAccents.containsAll(expected))
    }

    @Test fun chartMapsKickSnareAndCymbalToDistinctDanceLanes() {
        val analysis = BeatAnalysis(
            120, 0.9f, listOf(500L, 1000L, 1500L),
            beatAccents = listOf(BeatAccent.KICK, BeatAccent.SNARE, BeatAccent.CYMBAL)
        )
        val chart = BeatAnalyzer.createChart(analysis)
        assertEquals(listOf(DanceLane.DOWN, DanceLane.LEFT, DanceLane.RIGHT), chart.map { it.lane })
        assertEquals(listOf(BeatAccent.KICK, BeatAccent.SNARE, BeatAccent.CYMBAL), chart.map { it.accent })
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

    @Test fun manualTempoCreatesFallbackChartForSongDuration() {
        val chart = createManualChart(120, 5_000)
        assertEquals(listOf(2_000L, 2_500L, 3_000L, 3_500L, 4_000L, 4_500L), chart.map { it.timeMs })
        assertEquals(DanceLane.LEFT, chart.first().lane)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsManualTempoOutsideSupportedRange() {
        createManualChart(300, 10_000)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSilentEnvelope() {
        BeatAnalyzer.analyze(List(500) { 0f }, 10.0)
    }
}
