package io.github.reosam.rex.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The reader's bar: hidden by a scroll down and brought back by a scroll up, however small the steps. */
class BarTravelTest {
    @Test fun aSlowScrollInSmallStepsHidesTheBar() {
        val bar = BarTravel(slop = 24)
        val answers = List(10) { bar.step(4, end = false) }
        assertEquals(true, answers.filterNotNull().first())
    }

    @Test fun aSlowScrollUpBringsItBack() {
        val bar = BarTravel(slop = 24)
        assertEquals(false, List(10) { bar.step(-3, end = false) }.filterNotNull().first())
    }

    @Test fun backAndForthJitterLeavesItAlone() {
        val bar = BarTravel(slop = 24)
        repeat(20) { assertNull(bar.step(if (it % 2 == 0) 10 else -10, end = false)) }
    }

    @Test fun theEndOfThePostShowsIt() {
        val bar = BarTravel(slop = 24)
        assertEquals(false, bar.step(100, end = true))
        assertNull(bar.step(0, end = false))
    }
}
