package com.moonlitball.rhythm

import org.junit.Assert.assertEquals
import org.junit.Test

class RhythmEngineTest {
    private fun engine() = RhythmEngine(
        listOf(
            ChartNote(1, 1000, DanceLane.LEFT),
            ChartNote(2, 2000, DanceLane.RIGHT)
        )
    )

    @Test fun judgesPerfectAndTracksCombo() {
        val game = engine()
        val result = game.hit(DanceLane.LEFT, 1040)
        assertEquals(Judgement.PERFECT, result.judgement)
        val state = game.snapshot(1040)
        assertEquals(1, state.combo)
        assertEquals(1, state.perfect)
        assertEquals(100f, state.accuracy, 0.001f)
    }

    @Test fun judgesGreatAndGoodAtTheirBoundaries() {
        val game = RhythmEngine(
            listOf(ChartNote(1, 1000, DanceLane.LEFT), ChartNote(2, 2000, DanceLane.DOWN))
        )
        assertEquals(Judgement.GREAT, game.hit(DanceLane.LEFT, 1080).judgement)
        assertEquals(Judgement.GOOD, game.hit(DanceLane.DOWN, 2170).judgement)
    }

    @Test fun expiresMissAndResetsCombo() {
        val game = engine()
        game.hit(DanceLane.LEFT, 1000)
        val state = game.advance(2181)
        assertEquals(0, state.combo)
        assertEquals(1, state.miss)
        assertEquals(1, state.maxCombo)
    }

    @Test fun wrongLaneConsumesTheBeatAsMiss() {
        val game = engine()
        val miss = game.hit(DanceLane.RIGHT, 1000)
        assertEquals(1, miss.noteId)
        assertEquals(Judgement.MISS, miss.judgement)
        val state = game.snapshot(1000)
        assertEquals(1, state.miss)
        assertEquals(2, state.nextNote!!.id)
    }

    @Test fun finishMarksAllRemainingNotesAsMissed() {
        val game = engine()
        game.hit(DanceLane.LEFT, 1000)
        val state = game.finish()
        assertEquals(1, state.perfect)
        assertEquals(1, state.miss)
        assertEquals(true, state.finished)
        assertEquals(0, state.combo)
    }

    @Test fun pointTouchJudgesTheTappedCueWithoutLaneInput() {
        val game = engine()
        val result = game.tap(1, 1040)
        assertEquals(1, result.noteId)
        assertEquals(Judgement.PERFECT, result.judgement)
        assertEquals(1, game.snapshot(1040).combo)
    }

    @Test fun pointTouchCannotHitAnUnknownOrAlreadyResolvedCue() {
        val game = engine()
        val unknown = game.tap(999, 1000)
        assertEquals(null, unknown.noteId)
        val first = game.tap(1, 1000)
        assertEquals(Judgement.PERFECT, first.judgement)
        val duplicate = game.tap(1, 1000)
        assertEquals(null, duplicate.noteId)
        assertEquals(1, game.snapshot(1000).perfect)
    }

    @Test fun outOfWindowPointTapCountsOneMissAndCannotBeCountedAgain() {
        val game = engine()
        val early = game.tap(1, 700)
        assertEquals(1, early.noteId)
        assertEquals(Judgement.MISS, early.judgement)
        assertEquals(1, game.snapshot(700).miss)
        val duplicate = game.tap(1, 1000)
        assertEquals(null, duplicate.noteId)
        assertEquals(1, game.advance(2000).miss)
    }

    @Test fun demoChartUsesBeatIntervals() {
        val notes = createDemoChart(bpm = 120, noteCount = 3)
        assertEquals(listOf(2000L, 2500L, 3000L), notes.map { it.timeMs })
    }
}
