package com.moonlitball.rhythm

import kotlin.math.abs
import kotlin.math.sqrt

data class BeatAnalysis(
    val bpm: Int,
    val confidence: Float,
    val beatTimesMs: List<Long>
)

/**
 * Estimates a steady pulse from a short-time RMS energy envelope.
 * The envelope is expected to come from decoded PCM audio, not compressed bytes.
 */
object BeatAnalyzer {
    fun analyze(
        rmsEnvelope: List<Float>,
        hopMs: Double,
        minBpm: Int = 60,
        maxBpm: Int = 180
    ): BeatAnalysis {
        require(hopMs > 0.0)
        require(minBpm in 30..240 && maxBpm in minBpm..240)
        require(rmsEnvelope.size >= 32) { "Not enough audio frames to estimate tempo" }

        val novelty = FloatArray(rmsEnvelope.size)
        var peak = 0f
        for (i in rmsEnvelope.indices) {
            val from = (i - 4).coerceAtLeast(0)
            var baseline = 0f
            var count = 0
            for (j in from until i) {
                baseline += rmsEnvelope[j].coerceAtLeast(0f)
                count++
            }
            val localBaseline = if (count == 0) 0f else baseline / count
            novelty[i] = (rmsEnvelope[i].coerceAtLeast(0f) - localBaseline).coerceAtLeast(0f)
            peak = maxOf(peak, novelty[i])
        }
        require(peak > 1e-6f) { "Audio appears silent; no beat energy detected" }
        for (i in novelty.indices) novelty[i] /= peak

        val minLag = (60_000.0 / (maxBpm * hopMs)).toInt().coerceAtLeast(1)
        val maxLag = (60_000.0 / (minBpm * hopMs)).toInt().coerceAtMost(novelty.size / 2)
        require(maxLag >= minLag) { "Audio is too short for the selected BPM range" }

        var bestLag = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            var dot = 0.0
            var leftEnergy = 0.0
            var rightEnergy = 0.0
            val pairs = novelty.size - lag
            for (i in 0 until pairs) {
                val a = novelty[i].toDouble()
                val b = novelty[i + lag].toDouble()
                dot += a * b
                leftEnergy += a * a
                rightEnergy += b * b
            }
            val denominator = sqrt(leftEnergy * rightEnergy)
            if (denominator <= 1e-12) continue
            val correlation = dot / denominator
            // Slightly favor a candidate supported by more repeated beats.
            val score = correlation * sqrt(pairs.toDouble() / novelty.size)
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }
        require(bestLag > 0 && bestScore.isFinite()) { "Could not find a stable beat" }

        var bestPhase = 0
        var phaseEnergy = Double.NEGATIVE_INFINITY
        for (phase in 0 until bestLag) {
            var energy = 0.0
            var i = phase
            while (i < novelty.size) {
                energy += novelty[i]
                i += bestLag
            }
            if (energy > phaseEnergy) {
                phaseEnergy = energy
                bestPhase = phase
            }
        }

        var firstBeatFrame = bestPhase
        while (firstBeatFrame < novelty.size && novelty[firstBeatFrame] < 0.08f) {
            firstBeatFrame += bestLag
        }
        if (firstBeatFrame >= novelty.size) firstBeatFrame = bestPhase
        val beatMs = bestLag * hopMs
        val bpm = (60_000.0 / beatMs).toInt().coerceIn(minBpm, maxBpm)
        val durationMs = rmsEnvelope.size * hopMs
        val beats = buildList {
            var time = firstBeatFrame * hopMs
            while (time < durationMs) {
                add(time.toLong())
                time += beatMs
            }
        }
        return BeatAnalysis(bpm, bestScore.coerceIn(0.0, 1.0).toFloat(), beats)
    }

    fun createChart(analysis: BeatAnalysis, durationMs: Long? = null): List<ChartNote> {
        val lanes = listOf(
            DanceLane.LEFT, DanceLane.UP, DanceLane.RIGHT, DanceLane.DOWN,
            DanceLane.LEFT, DanceLane.RIGHT, DanceLane.UP, DanceLane.DOWN
        )
        val beatTimes = if (
            durationMs != null && durationMs > 0 && analysis.beatTimesMs.size >= 2
        ) {
            val first = analysis.beatTimesMs.first()
            val interval = analysis.beatTimesMs[1] - first
            if (interval > 0) buildList {
                var time = first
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
