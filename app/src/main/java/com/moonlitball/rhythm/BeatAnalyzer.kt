package com.moonlitball.rhythm

import kotlin.math.sqrt

data class TempoSegment(
    val startMs: Long,
    val endMs: Long,
    val bpm: Int,
    val confidence: Float
)

data class BeatFeatureEnvelope(
    val broadband: List<Float>,
    val low: List<Float>,
    val mid: List<Float>,
    val high: List<Float>
)

data class BeatAnalysis(
    val bpm: Int,
    val confidence: Float,
    val beatTimesMs: List<Long>,
    val tempoSegments: List<TempoSegment> = emptyList(),
    val beatAccents: List<BeatAccent> = emptyList(),
    val subdivisionTimesMs: List<Long> = emptyList()
)

/**
 * Windowed tempo tracker. It estimates tempo in overlapping windows so moderate
 * tempo changes are retained instead of extending one global BPM over the song.
 */
object BeatAnalyzer {
    private const val WINDOW_MS = 12_000.0
    private const val STEP_MS = 4_000.0

    fun analyze(
        rmsEnvelope: List<Float>,
        hopMs: Double,
        minBpm: Int = 60,
        maxBpm: Int = 180
    ): BeatAnalysis = analyze(
        BeatFeatureEnvelope(rmsEnvelope, rmsEnvelope, rmsEnvelope, rmsEnvelope),
        hopMs, minBpm, maxBpm
    )

    fun analyze(
        features: BeatFeatureEnvelope,
        hopMs: Double,
        minBpm: Int = 60,
        maxBpm: Int = 180
    ): BeatAnalysis {
        val rmsEnvelope = combineBands(features)
        require(hopMs.isFinite() && hopMs > 0.0) { "Invalid audio frame interval" }
        require(minBpm in 30..240 && maxBpm in minBpm..240)
        require(rmsEnvelope.size >= 32) { "Not enough audio frames to estimate tempo" }
        require(rmsEnvelope.all { it.isFinite() && it >= 0f }) { "Invalid PCM energy values" }

        val novelty = buildNovelty(rmsEnvelope)
        val peak = novelty.maxOrNull() ?: 0f
        require(peak > 1e-6f) { "Audio appears silent; no beat energy detected" }
        for (i in novelty.indices) novelty[i] /= peak

        val windowFrames = (WINDOW_MS / hopMs).toInt().coerceAtLeast(32)
        val stepFrames = (STEP_MS / hopMs).toInt().coerceAtLeast(1)
        val segments = ArrayList<TempoSegment>()
        val candidates = ArrayList<Pair<Long, Double>>()
        var start = 0
        while (start < novelty.size) {
            val end = (start + windowFrames).coerceAtMost(novelty.size)
            if (end - start >= (6_000.0 / hopMs).toInt()) {
                val local = novelty.copyOfRange(start, end)
                val estimate = estimateWindow(local, hopMs, minBpm, maxBpm)
                if (estimate != null) {
                    val startMs = (start * hopMs).toLong()
                    val endMs = (end * hopMs).toLong()
                    segments += TempoSegment(startMs, endMs, estimate.bpm, estimate.confidence)
                    var frame = start + estimate.phase
                    while (frame < end) {
                        val time = (frame * hopMs).toLong()
                        if (time >= 0L) candidates += time to estimate.confidence.toDouble()
                        frame += estimate.period
                    }
                }
            }
            if (end == novelty.size) break
            start += stepFrames
        }
        require(segments.isNotEmpty()) { "Could not find a stable beat" }

        val merged = mergeBeatCandidates(candidates, hopMs, segments)
        require(merged.size >= 2) { "Not enough repeated beats were detected" }
        val weightedBpm = segments.map { it.bpm }.sorted()[segments.size / 2]
        val confidence = segments.map { it.confidence }.average().toFloat().coerceIn(0f, 1f)
        val accents = merged.map { timeMs ->
            val index = (timeMs / hopMs).toInt().coerceIn(0, features.low.lastIndex)
            classifyAccent(features, index)
        }
        val subdivisions = detectSubdivisionOnsets(novelty, hopMs, merged)
        return BeatAnalysis(weightedBpm, confidence, merged, segments, accents, subdivisions)
    }

    private fun classifyAccent(features: BeatFeatureEnvelope, index: Int): BeatAccent {
        val low = features.low[index]
        val mid = features.mid[index]
        val high = features.high[index]
        val total = low + mid + high
        if (total <= 1e-7f) return BeatAccent.NORMAL
        val lowShare = low / total
        val midShare = mid / total
        val highShare = high / total
        return when {
            lowShare >= 0.52f -> BeatAccent.KICK
            highShare >= 0.42f -> BeatAccent.CYMBAL
            midShare >= 0.42f -> BeatAccent.SNARE
            else -> BeatAccent.NORMAL
        }
    }


    /**
     * Finds at most one clear off-beat transient between adjacent detected beats.
     * A candidate must be a local peak, exceed a conservative normalized floor,
     * and stand well above the interval's average novelty. This intentionally
     * favors sparse, obvious syncopations over filling every quiet gap.
     */
    internal fun detectSubdivisionOnsets(
        novelty: FloatArray,
        hopMs: Double,
        beatTimesMs: List<Long>
    ): List<Long> {
        if (novelty.size < 3 || hopMs <= 0.0 || beatTimesMs.size < 2) return emptyList()
        val result = ArrayList<Long>()
        for ((startMs, endMs) in beatTimesMs.zipWithNext()) {
            val intervalMs = endMs - startMs
            if (intervalMs <= 0L) continue
            val start = (startMs / hopMs).toInt().coerceAtLeast(0)
            val end = (endMs / hopMs).toInt().coerceAtMost(novelty.lastIndex)
            if (end - start < 5) continue
            val margin = ((end - start) * 0.20).toInt().coerceAtLeast(1)
            val candidateStart = start + margin
            val candidateEnd = end - margin
            if (candidateEnd <= candidateStart) continue
            var sum = 0.0
            var count = 0
            for (i in start..end) {
                sum += novelty[i]
                count++
            }
            val average = (sum / count).toFloat()
            var bestIndex = -1
            var bestValue = 0f
            for (i in candidateStart..candidateEnd) {
                val value = novelty[i]
                val isPeak = value >= novelty[i - 1] && value > novelty[i + 1]
                if (isPeak && value >= 0.30f && value >= average * 2.5f && value > bestValue) {
                    bestIndex = i
                    bestValue = value
                }
            }
            if (bestIndex >= 0) result += (bestIndex * hopMs).toLong()
        }
        return result.distinct().sorted()
    }

    private fun combineBands(features: BeatFeatureEnvelope): List<Float> {
        val bands = listOf(features.broadband, features.low, features.mid, features.high)
        val size = bands.first().size
        require(size >= 32 && bands.all { it.size == size }) { "Invalid audio feature envelope lengths" }
        require(bands.all { band -> band.all { it.isFinite() && it >= 0f } }) {
            "Invalid PCM feature values"
        }
        val weights = floatArrayOf(0.20f, 0.40f, 0.25f, 0.15f)
        val scales = bands.map { band -> band.maxOrNull()?.coerceAtLeast(1e-6f) ?: 1e-6f }
        return List(size) { index ->
            var combined = 0f
            for (band in bands.indices) {
                combined += (bands[band][index] / scales[band]).coerceIn(0f, 1f) * weights[band]
            }
            combined
        }
    }

    private data class WindowEstimate(
        val bpm: Int,
        val confidence: Float,
        val period: Int,
        val phase: Int
    )

    private fun estimateWindow(
        values: FloatArray,
        hopMs: Double,
        minBpm: Int,
        maxBpm: Int
    ): WindowEstimate? {
        val minLag = (60_000.0 / (maxBpm * hopMs)).toInt().coerceAtLeast(1)
        val maxLag = (60_000.0 / (minBpm * hopMs)).toInt().coerceAtMost(values.size / 2)
        if (maxLag < minLag) return null
        val correlations = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) correlations[lag] = normalizedCorrelation(values, lag)

        var bestLag = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (lag in minLag..maxLag) {
            val fundamental = correlations[lag]
            if (fundamental <= 0.0) continue
            val half = if (lag / 2 >= minLag) correlations[lag / 2] else 0.0
            val double = if (lag * 2 <= maxLag) correlations[lag * 2] else 0.0
            // When every other pulse is substantially weaker, the shorter
            // lag can mistake a half-time groove for the true beat. Compare
            // energy in the two halves of a doubled candidate period: a clear
            // alternating strong/weak pattern is evidence for the longer lag.
            val halfTimePenalty = alternatingHalfContrast(values, lag)
            val score = fundamental + 0.15 * half + 0.20 * double +
                0.25 * halfTimePenalty
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }
        if (bestLag <= 0 || !bestScore.isFinite()) return null
        val phase = estimatePhase(values, bestLag)
        val bpm = (60_000.0 / (bestLag * hopMs)).toInt().coerceIn(minBpm, maxBpm)
        val lengthFactor = (values.size / (bestLag * 4.0)) / (1.0 + values.size / (bestLag * 4.0))
        val confidence = (correlations[bestLag] * lengthFactor).coerceIn(0.0, 1.0).toFloat()
        return WindowEstimate(bpm, confidence, bestLag, phase)
    }

    internal fun mergeBeatCandidates(
        candidates: List<Pair<Long, Double>>,
        hopMs: Double,
        segments: List<TempoSegment>
    ): List<Long> {
        if (candidates.isEmpty() || segments.isEmpty()) return emptyList()
        val sorted = candidates.sortedBy { it.first }
        val result = ArrayList<Long>()
        val typicalPeriod = segments.map { 60_000.0 / it.bpm }.average()
        // Candidates from overlapping windows can drift within one beat. Anchor
        // each cluster to its first item instead of chaining against the previous
        // item, which could otherwise merge several consecutive beats into one.
        val mergeDistance = (typicalPeriod * 0.42).toLong().coerceAtLeast((hopMs * 2).toLong())
        var group = ArrayList<Pair<Long, Double>>()
        fun flushGroup() {
            if (group.isEmpty()) return
            val totalWeight = group.sumOf { it.second.coerceAtLeast(0.0001) }
            val weightedTime = group.sumOf { it.first.toDouble() * it.second.coerceAtLeast(0.0001) }
            result += (weightedTime / totalWeight).toLong()
            group = ArrayList()
        }
        for (candidate in sorted) {
            if (group.isNotEmpty() && candidate.first - group.first().first > mergeDistance) {
                flushGroup()
            }
            group += candidate
        }
        flushGroup()
        return result.distinct().sorted()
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
            result[i] = sqrt((envelope[i] - baseline.toFloat()).coerceAtLeast(0f).toDouble()).toFloat()
        }
        return result
    }

    /**
     * Returns 0 for equally strong half-beats and approaches 1 when one half
     * of a doubled period is consistently stronger than the other. This helps
     * distinguish a genuine slower pulse from a fast pulse train with weak
     * intervening transients; perfectly even pulses remain intentionally
     * tempo-ambiguous.
     */
    private fun alternatingHalfContrast(values: FloatArray, lag: Int): Double {
        if (lag <= 0 || lag * 2 >= values.size) return 0.0
        val folded = DoubleArray(lag * 2)
        for (i in values.indices) folded[i % (lag * 2)] += values[i].toDouble()
        var strongestPair = 0.0
        var weakerHalf = 0.0
        for (phase in 0 until lag) {
            val first = folded[phase]
            val second = folded[phase + lag]
            val pair = first + second
            if (pair > strongestPair) {
                strongestPair = pair
                weakerHalf = minOf(first, second)
            }
        }
        if (strongestPair <= 1e-9) return 0.0
        return (1.0 - 2.0 * weakerHalf / strongestPair).coerceIn(0.0, 1.0)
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
            val energy = folded[phase] +
                folded[(phase - 1 + period) % period] * 0.5 +
                folded[(phase + 1) % period] * 0.5
            if (energy > bestEnergy) {
                bestEnergy = energy
                bestPhase = phase
            }
        }
        // The folded phase is only a residue modulo the beat period. Starting
        // the chart at that residue can invent beats before the first real onset
        // (for example, a pulse train whose first hit is at frame 100). Anchor
        // the phase to the first sufficiently strong observed onset instead.
        val onsetFloor = (values.maxOrNull() ?: 0f) * 0.20f
        var firstOnset = bestPhase
        while (firstOnset < values.size && values[firstOnset] < onsetFloor) {
            firstOnset += period
        }
        return if (firstOnset < values.size) firstOnset else bestPhase
    }

    fun createChart(analysis: BeatAnalysis, durationMs: Long? = null): List<ChartNote> {
        val lanes = listOf(
            DanceLane.LEFT, DanceLane.UP, DanceLane.RIGHT, DanceLane.DOWN,
            DanceLane.LEFT, DanceLane.RIGHT, DanceLane.UP, DanceLane.DOWN
        )
        val times = analysis.beatTimesMs.toMutableList()
        val target = durationMs ?: 0L
        if (target > 0L && times.isNotEmpty()) {
            val lastSegment = analysis.tempoSegments.lastOrNull()
            val interval = lastSegment?.let { 60_000L / it.bpm }
                ?: (times.zipWithNext().map { it.second - it.first }.filter { it > 0 }.average().toLong())
            if (interval > 0L) {
                var next = times.last() + interval
                while (next < target) {
                    times += next
                    next += interval
                }
            }
        }
        val accentsByTime = analysis.beatTimesMs.zip(analysis.beatAccents).toMap()
        val subdivisionSet = analysis.subdivisionTimesMs.toSet()
        val allTimes = (times + subdivisionSet).distinct().sorted()
        return allTimes.mapIndexed { index, time ->
            val accent = when {
                time in subdivisionSet -> BeatAccent.SYNCOPATION
                else -> accentsByTime[time] ?: BeatAccent.NORMAL
            }
            val lane = when (accent) {
                BeatAccent.KICK -> DanceLane.DOWN
                BeatAccent.SNARE -> DanceLane.LEFT
                BeatAccent.CYMBAL -> DanceLane.RIGHT
                BeatAccent.SYNCOPATION -> if (index % 2 == 0) DanceLane.UP else DanceLane.RIGHT
                BeatAccent.NORMAL -> lanes[index % lanes.size]
            }
            ChartNote(index, time, lane, accent)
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
            add(ChartNote(index, time, lanes[index % lanes.size], BeatAccent.NORMAL))
            time += beatMs
            index++
        }
    }
}
