package io.github.reosam.rex.data

import kotlin.test.Test
import kotlin.test.assertEquals

class TitlesTest {
    @Test
    fun formattingTagsLeaveTitlesAndOtherAngleBracketsStay() {
        assertEquals(
            "Prime Commercial Bank Ltd. (PCBL) falls 1.79% to 274.00",
            withoutInlineTags("Prime Commercial Bank Ltd. (<b>PCBL</b>) falls 1.79% to 274.00"),
        )
        assertEquals("Bold and italic", withoutInlineTags("<B>Bold</B> and <i class=\"x\">italic</i>"))
        assertEquals("One two", withoutInlineTags("One<br/>two"))
        assertEquals("Why <details> is useful", withoutInlineTags("Why <details> is useful"))
        assertEquals("a < b and c > d", withoutInlineTags("a < b and c > d"))
        assertEquals("<article> stays, an abbr goes", withoutInlineTags("<article> stays, an <abbr>abbr</abbr> goes"))
        assertEquals("Plain title", withoutInlineTags("Plain title"))
    }

    @Test
    fun titlesStoredWithTagsAreCleanedOnce() {
        val t = LevelTestData()
        t.blog(1)
        val id = t.post(1, HOUR_MS)
        t.q.updateEntryText("Bank (<b>PCBL</b>) falls", "", "", t.now - HOUR_MS, t.now, 500, id)
        t.repo.cleanStoredTitlesOnce()
        assertEquals("Bank (PCBL) falls", t.q.entryById(id).executeAsOne().title)
        t.q.updateEntryText("Bank (<b>PCBL</b>) falls", "", "", t.now - HOUR_MS, t.now, 500, id)
        t.repo.cleanStoredTitlesOnce()
        assertEquals("Bank (<b>PCBL</b>) falls", t.q.entryById(id).executeAsOne().title, "only once")
    }
}
