package com.moonlitball.rhythm

/**
 * Deterministic rhythm judgement engine. All timestamps are milliseconds on the
 * media timeline, not wall-clock time, so pause/resume and seeking stay aligned.
 */
enum class DanceLane(val label: String) {
    LEFT("左"), DOWN("下"), UP("上"), RIGHT("右")
}

enum class BeatAccent { NORMAL, KICK, SNARE, CYMBAL, SYNCOPATION }

enum class Judgement(val points: Int) {
    PERFECT(1000), GREAT(700), GOOD(400), MISS(0)
}

data class ChartNote(
    val id: Int,
    val timeMs: Long,
    val lane: DanceLane,
    val accent: BeatAccent = BeatAccent.NORMAL
)

data class HitResult(
    val noteId: Int?,
    val judgement: Judgement,
    val offsetMs: Long?
)

data class RhythmSnapshot(
    val score: Long,
    val combo: Int,
    val maxCombo: Int,
    val perfect: Int,
    val great: Int,
    val good: Int,
    val miss: Int,
    val accuracy: Float,
    val lastJudgement: Judgement?,
    val nextNote: ChartNote?,
    val activeNotes: List<ChartNote>,
    val finished: Boolean
)

class RhythmEngine(
    notes: List<ChartNote>,
    private val perfectWindowMs: Long = 55,
    private val greatWindowMs: Long = 110,
    private val goodWindowMs: Long = 180
) {
    private val chart = notes.sortedBy { it.timeMs }
    private val resolved = HashSet<Int>()
    private var score = 0L
    private var combo = 0
    private var maxCombo = 0
    private var perfect = 0
    private var great = 0
    private var good = 0
    private var miss = 0
    private var last: Judgement? = null

    init {
        require(perfectWindowMs >= 0)
        require(greatWindowMs >= perfectWindowMs)
        require(goodWindowMs >= greatWindowMs)
        require(chart.map { it.id }.distinct().size == chart.size) { "Note ids must be unique" }
        require(chart.all { it.timeMs >= 0 }) { "Note times cannot be negative" }
    }

    @Synchronized
    fun hit(lane: DanceLane, mediaPositionMs: Long): HitResult {
        val candidate = chart.asSequence()
            .filter { it.id !in resolved }
            .map { it to (mediaPositionMs - it.timeMs) }
            .filter { kotlin.math.abs(it.second) <= goodWindowMs }
            .minByOrNull { kotlin.math.abs(it.second) }

        if (candidate == null) {
            return HitResult(null, Judgement.MISS, null).also { last = Judgement.MISS }
        }

        val (note, offset) = candidate
        resolved += note.id
        if (note.lane != lane) {
            apply(Judgement.MISS)
            return HitResult(note.id, Judgement.MISS, offset)
        }
        return judge(note, offset)
    }

    /** Point-touch input: the tapped on-screen cue identifies the note; timing determines the grade. */
    @Synchronized
    fun tap(noteId: Int, mediaPositionMs: Long): HitResult {
        val note = chart.firstOrNull { it.id == noteId && it.id !in resolved }
            ?: return HitResult(null, Judgement.MISS, null)
        val offset = mediaPositionMs - note.timeMs
        if (kotlin.math.abs(offset) > goodWindowMs) {
            return HitResult(null, Judgement.MISS, offset)
        }
        resolved += note.id
        return judge(note, offset)
    }

    private fun judge(note: ChartNote, offset: Long): HitResult {
        val distance = kotlin.math.abs(offset)
        val judgement = when {
            distance <= perfectWindowMs -> Judgement.PERFECT
            distance <= greatWindowMs -> Judgement.GREAT
            else -> Judgement.GOOD
        }
        apply(judgement)
        return HitResult(note.id, judgement, offset)
    }

    /** Resolves every remaining note when the media track ends before the chart does. */
    @Synchronized
    fun finish(): RhythmSnapshot {
        chart.asSequence()
            .filter { it.id !in resolved }
            .forEach {
                resolved += it.id
                apply(Judgement.MISS)
            }
        return snapshot(chart.lastOrNull()?.timeMs ?: 0L)
    }

    /** Marks notes as missed only after their complete input window has passed. */
    @Synchronized
    fun advance(mediaPositionMs: Long): RhythmSnapshot {
        chart.asSequence()
            .filter { it.id !in resolved && mediaPositionMs > it.timeMs + goodWindowMs }
            .forEach {
                resolved += it.id
                apply(Judgement.MISS)
            }
        return snapshot(mediaPositionMs)
    }

    @Synchronized
    fun snapshot(mediaPositionMs: Long): RhythmSnapshot {
        val next = chart.firstOrNull { it.id !in resolved }
        val total = perfect + great + good + miss
        val earned = perfect * 1f + great * 0.7f + good * 0.4f
        val accuracy = if (total == 0) 100f else earned / total * 100f
        val visible = chart.filter {
            it.id !in resolved && it.timeMs >= mediaPositionMs - goodWindowMs &&
                it.timeMs <= mediaPositionMs + 2200
        }
        return RhythmSnapshot(
            score, combo, maxCombo, perfect, great, good, miss, accuracy,
            last, next, visible, resolved.size == chart.size
        )
    }

    private fun apply(judgement: Judgement) {
        last = judgement
        when (judgement) {
            Judgement.PERFECT -> perfect++
            Judgement.GREAT -> great++
            Judgement.GOOD -> good++
            Judgement.MISS -> miss++
        }
        if (judgement == Judgement.MISS) {
            combo = 0
        } else {
            combo++
            maxCombo = maxOf(maxCombo, combo)
            score += judgement.points.toLong() + (combo.coerceAtMost(100) * 5L)
        }
    }
}

/** A deterministic starter chart; later replaced by analyzed/imported chart data. */
fun createDemoChart(bpm: Int = 100, noteCount: Int = 120): List<ChartNote> {
    require(bpm in 40..240)
    require(noteCount >= 0)
    val beatMs = 60_000L / bpm
    val pattern = listOf(
        DanceLane.LEFT, DanceLane.UP, DanceLane.RIGHT, DanceLane.DOWN,
        DanceLane.LEFT, DanceLane.RIGHT, DanceLane.UP, DanceLane.DOWN
    )
    return (0 until noteCount).map { index ->
        ChartNote(index, 2000L + index * beatMs, pattern[index % pattern.size])
    }
}
