package com.moonlitball.rhythm

import kotlin.math.sqrt

data class BeatAnalysis(
    val bpm: Int,
    val confidence: Float,
    val beatTimesMs: List<Long>
)

/**
 * Estimates a steady pulse from decoded PCM RMS frames.
 *
 * The detector removes the local energy floor, compresses large transients,
 * evaluates tempo candidates with normalized autocorrelation and harmonic
 * support, then estimates phase from a folded onset-energy profile.
 */
object BeatAnalyzer {
    fun analyze(
        rmsEnvelope: List<Float>,
        hopMs: Double,
        minBpm: Int = 60,
        maxBpm: Int = 180
    ): BeatAnalysis {
        require(hopMs.isFinite() && hopMs > 0.0) { "Invalid audio frame interval" }
        require(minBpm in 30..240 && maxBpm in minBpm..240)
        require(rmsEnvelope.size >= 32) { "Not enough audio frames to estimate tempo" }
        require(rmsEnvelope.all { it.isFinite() && it >= 0f }) { "Invalid PCM energy values" }

        val novelty = buildNovelty(rmsEnvelope)
        val peak = novelty.maxOrNull() ?: 0f
        require(peak > 1e-6f) { "Audio appears silent; no beat energy detected" }
        for (i in novelty.indices) novelty[i] /= peak

        val minLag = (60_000.0 / (maxBpm * hopMs)).toInt().coerceAtLeast(1)
        val maxLag = (60_000.0 / (minBpm * hopMs)).toInt().coerceAtMost(novelty.size / 2)
        require(maxLag >= minLag) { "Audio is too short for the selected BPM range" }

        val correlations = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) correlations[lag] = normalizedCorrelation(novelty, lag)

        var bestLag = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            val fundamental = correlations[lag]
            if (fundamental <= 0.0) continue
            // Favor a pulse whose subdivisions and repeated beats agree with it.
            val half = if (lag / 2 >= minLag) correlations[lag / 2] else 0.0
            val double = if (lag * 2 <= maxLag) correlations[lag * 2] else 0.0
            val score = fundamental + 0.18 * half + 0.22 * double
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }
        require(bestLag > 0 && bestScore.isFinite()) { "Could not find a stable beat" }

        val phase = estimatePhase(novelty, bestLag)
        val firstFrame = findFirstOnset(novelty, phase, bestLag)
        val intervalMs = bestLag * hopMs
        val bpm = (60_000.0 / intervalMs).toInt().coerceIn(minBpm, maxBpm)
        val durationMs = rmsEnvelope.size * hopMs
        val beats = buildList {
            var time = firstFrame * hopMs
            while (time < durationMs) {
                add(time.toLong())
                time += intervalMs
            }
        }
        val confidence = (correlations[bestLag] * (1.0 - 1.0 / (1.0 + novelty.size / (bestLag * 4.0))))
            .coerceIn(0.0, 1.0).toFloat()
        require(beats.size >= 2) { "Not enough repeated beats were detected" }
        return BeatAnalysis(bpm, confidence, beats)
    }

    private fun buildNovelty(envelope: List<Float>): FloatArray {
        val result = FloatArray(envelope.size)
        for (i in envelope.indices) {
            val from = (i - 6).coerceAtLeast(0)
            var floor = 0.0
            var count = 0
            for (j in from until i) {
                floor += envelope[j]
                count++
            }
            val baseline = if (count == 0) 0.0 else floor / count
            // Square-root compression prevents a few loud transients dominating.
            val rise = (envelope[i] - baseline.toFloat()).coerceAtLeast(0f)
            result[i] = sqrt(rise.toDouble()).toFloat()
        }
        return result
    }

    private fun normalizedCorrelation(values: FloatArray, lag: Int): Double {
        val pairs = values.size - lag
        if (pairs < values.size / 4) return 0.0
        var dot = 0.0
        var leftEnergy = 0.0
        var rightEnergy = 0.0
        for (i in 0 until pairs) {
            val a = values[i].toDouble()
            val b = values[i + lag].toDouble()
            dot += a * b
            leftEnergy += a * a
            rightEnergy += b * b
        }
        val denominator = sqrt(leftEnergy * rightEnergy)
        return if (denominator <= 1e-12) 0.0 else dot / denominator
    }

    private fun estimatePhase(values: FloatArray, period: Int): Int {
        val folded = DoubleArray(period)
        for (i in values.indices) folded[i % period] += values[i]
        var bestPhase = 0
        var bestEnergy = Double.NEGATIVE_INFINITY
        for (phase in 0 until period) {
            // A small circular window tolerates onset energy split across frame edges.
            val energy = folded[phase] +
                folded[(phase - 1 + period) % period] * 0.5 +
                folded[(phase + 1) % period] * 0.5
            if (energy > bestEnergy) {
                bestEnergy = energy
                bestPhase = phase
            }
        }
        return bestPhase
    }

    private fun findFirstOnset(values: FloatArray, phase: Int, period: Int): Int {
        var bestIndex = phase.coerceAtMost(values.lastIndex)
        var bestValue = 0f
        var beat = phase
        while (beat < values.size) {
            val from = (beat - 2).coerceAtLeast(0)
            val until = (beat + 3).coerceAtMost(values.size)
            for (index in from until until) {
                if (values[index] > bestValue) {
                    bestValue = values[index]
                    bestIndex = index
                }
            }
            if (bestValue > 0.08f) return bestIndex
            beat += period
        }
        return bestIndex
    }

    fun createChart(analysis: BeatAnalysis, durationMs: Long? = null): List<ChartNote> {
        val lanes = listOf(
            DanceLane.LEFT, DanceLane.UP, DanceLane.RIGHT, DanceLane.DOWN,
            DanceLane.LEFT, DanceLane.RIGHT, DanceLane.UP, DanceLane.DOWN
        )
        val beatTimes = if (
            durationMs != null && durationMs > 0 && analysis.beatTimesMs.size >= 2
        ) {
            val interval = analysis.beatTimesMs[1] - analysis.beatTimesMs[0]
            if (interval > 0) buildList {
                var time = analysis.beatTimesMs.first()
                while (time < durationMs) {
                    add(time)
                    time += interval
                }
            } else analysis.beatTimesMs
        } else analysis.beatTimesMs
        return beatTimes.mapIndexed { index, time ->
            ChartNote(index, time, lanes[index % lanes.size])
        }
    }
}

/** Builds a usable chart from a user-supplied tempo when automatic detection fails. */
fun createManualChart(bpm: Int, durationMs: Long): List<ChartNote> {
    require(bpm in 40..240) { "BPM 必须在 40 到 240 之间" }
    val safeDuration = durationMs.takeIf { it > 0L } ?: 180_000L
    val beatMs = 60_000L / bpm
    val lanes = listOf(
        DanceLane.LEFT, DanceLane.UP, DanceLane.RIGHT, DanceLane.DOWN,
        DanceLane.LEFT, DanceLane.RIGHT, DanceLane.UP, DanceLane.DOWN
    )
    return buildList {
        var time = 2_000L
        var index = 0
        while (time < safeDuration) {
            add(ChartNote(index, time, lanes[index % lanes.size]))
            time += beatMs
            index++
        }
    }
}
