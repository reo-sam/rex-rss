package io.github.reosam.rex.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Scrolling just after a find of Listen's isn't the reader's; before any find, every scroll is. */
class FindScrollsTest {
    @Test fun noFindYetIsNeverRecent() {
        assertFalse(madeWithin(now = 5_000, at = null, ms = 1_500))
        assertFalse(madeWithin(now = 0, at = null, ms = 1_500))
    }

    @Test fun aFindIsRecentForTheMomentAfter() {
        assertTrue(madeWithin(now = 10_000, at = 9_000, ms = 1_500))
        assertFalse(madeWithin(now = 10_600, at = 9_000, ms = 1_500))
    }
}
