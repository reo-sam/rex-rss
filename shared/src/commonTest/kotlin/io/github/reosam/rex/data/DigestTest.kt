package io.github.reosam.rex.data

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DigestTest {
    private fun at(local: String, zone: String): Long =
        LocalDateTime.parse(local).toInstant(TimeZone.of(zone)).toEpochMilliseconds()

    private fun iso(ms: Long) = Instant.fromEpochMilliseconds(ms).toString()

    @Test
    fun aWeekStartsMondayMidnightInTheGivenZone() {
        assertEquals(at("2026-12-14T00:00", "UTC"), weekStartOf(at("2026-12-16T10:00", "UTC"), "UTC"))
        // Monday 00:00 itself starts the week; Sunday 23:59:59.999 is the week before
        assertEquals(at("2026-12-14T00:00", "UTC"), weekStartOf(at("2026-12-14T00:00", "UTC"), "UTC"))
        assertEquals(at("2026-12-07T00:00", "UTC"), weekStartOf(at("2026-12-14T00:00", "UTC") - 1, "UTC"))
    }

    @Test
    fun theWeekFollowsThePhonesZoneNotUtc() {
        val kolkata = "Asia/Kolkata"
        // Monday 01:30 in Kolkata is still Sunday evening in UTC
        val mondayEarly = at("2026-12-14T01:30", kolkata)
        assertEquals("2026-12-13T20:00:00Z", iso(mondayEarly))
        assertEquals(at("2026-12-14T00:00", kolkata), weekStartOf(mondayEarly, kolkata))
        assertEquals("2026-12-13T18:30:00Z", iso(weekStartOf(mondayEarly, kolkata)))
        assertEquals(at("2026-12-07T00:00", "UTC"), weekStartOf(mondayEarly, "UTC"))
        // Sunday 23:30 in Kolkata belongs to the week before
        assertEquals(at("2026-12-07T00:00", kolkata), weekStartOf(at("2026-12-13T23:30", kolkata), kolkata))
    }

    @Test
    fun aWeekWithAClockChangeStillRunsMondayToMonday() {
        val ny = "America/New_York"
        // Clocks go forward on Sunday 8 March 2026, so that week is an hour short
        val start = weekStartOf(at("2026-03-05T12:00", ny), ny)
        assertEquals(at("2026-03-02T00:00", ny), start)
        val next = addWeeks(start, 1, ny)
        assertEquals(at("2026-03-09T00:00", ny), next)
        assertEquals(7 * DAY_MS - HOUR_MS, next - start)
        assertEquals(start, addWeeks(next, -1, ny))
        // And back in November, an hour long
        val fall = weekStartOf(at("2026-11-01T12:00", ny), ny)
        assertEquals(7 * DAY_MS + HOUR_MS, addWeeks(fall, 1, ny) - fall)
        // Sunday 23:30 after the change is still the same week
        assertEquals(start, weekStartOf(at("2026-03-08T23:30", ny), ny))
    }

    @Test
    fun weekLabelsNameMondayAndSunday() {
        assertEquals("14 to 20 Dec", weekLabel(at("2026-12-14T00:00", "UTC"), "UTC"))
        assertEquals("28 Dec to 3 Jan", weekLabel(at("2026-12-28T00:00", "UTC"), "UTC"))
        assertEquals("14 to 20 Dec", weekLabel(at("2026-12-14T00:00", "Asia/Kolkata"), "Asia/Kolkata"))
    }

    /** Wednesday 16 Dec 2026, 10:00 UTC. */
    private val wednesday = at("2026-12-16T10:00", "UTC")
    private val thisMonday = at("2026-12-14T00:00", "UTC")

    private fun data() = LevelTestData(now = wednesday).apply {
        blog(1, "Alice"); blog(2, "Bob"); blog(3, "Carol"); blog(4, "Shelf blog")
        repo.setLevel(1, Level.Digest); repo.setLevel(2, Level.Digest); repo.setLevel(3, Level.Digest)
    }

    @Test
    fun theIssueHoldsDigestBlogsPostsOfTheWeekGroupedNewestBlogFirst() {
        val d = data()
        val a1 = d.postAt(1, thisMonday + 2 * HOUR_MS)
        val b1 = d.postAt(2, thisMonday + 30 * HOUR_MS)
        val a2 = d.postAt(1, thisMonday + 20 * HOUR_MS)
        val c1 = d.postAt(3, thisMonday) // Monday 00:00 exactly is this week
        d.postAt(3, thisMonday - 1) // Sunday 23:59:59.999 is last week
        d.postAt(4, thisMonday + HOUR_MS) // a Shelf blog is not in the Digest
        val issue = d.repo.digest().first()
        assertEquals(thisMonday, issue.weekStart)
        assertEquals(listOf(2L, 1L, 3L), issue.blogs.map { it.feedId }, "blog with the newest post first")
        assertEquals(listOf("Bob", "Alice", "Carol"), issue.blogs.map { it.title })
        assertEquals(listOf(a2, a1), issue.blogs[1].posts.map { it.id }, "newest post first within a blog")
        assertEquals(listOf(b1, a2, a1, c1), issue.postIds)
    }

    @Test
    fun thisWeeksIssueFillsInAsPostsArrive() {
        val d = data()
        assertTrue(d.repo.digest().first().blogs.isEmpty())
        val p = d.postAt(1, thisMonday + HOUR_MS)
        assertEquals(listOf(p), d.repo.digest().first().postIds)
        d.now += DAY_MS
        val q = d.postAt(2, d.now - HOUR_MS)
        assertEquals(listOf(q, p), d.repo.digest().first().postIds)
    }

    @Test
    fun pastIssuesGoBackTwelveWeeksNewestFirst() {
        val d = data()
        val lastWeek = d.postAt(1, thisMonday - 3 * DAY_MS)
        val twelveBack = d.postAt(2, thisMonday - 12 * 7 * DAY_MS + HOUR_MS)
        d.postAt(3, thisMonday - 12 * 7 * DAY_MS - HOUR_MS) // thirteen weeks back: gone
        val issues = d.repo.digest()
        assertEquals(13, issues.size, "this week and 12 past weeks")
        assertEquals((0..12).map { thisMonday - it * 7 * DAY_MS }, issues.map { it.weekStart })
        assertEquals(listOf(lastWeek), issues[1].postIds)
        assertEquals(listOf(twelveBack), issues[12].postIds)
        assertEquals(listOf(lastWeek, twelveBack), issues.flatMap { it.postIds })
        // Each issue's end is the next one's start
        for (i in 1 until issues.size) assertEquals(issues[i - 1].weekStart, issues[i].weekEnd)
    }

    @Test
    fun aBlogMovedOffDigestLeavesTheIssue() {
        val d = data()
        d.postAt(1, thisMonday + HOUR_MS)
        val b = d.postAt(2, thisMonday + 2 * HOUR_MS)
        d.repo.setLevel(1, Level.Shelf)
        assertEquals(listOf(b), d.repo.digest().first().postIds)
    }

    @Test
    fun nextWalksTheIssueInOrder() {
        val d = data()
        val a1 = d.postAt(1, thisMonday + 2 * HOUR_MS)
        val b1 = d.postAt(2, thisMonday + 30 * HOUR_MS)
        val a2 = d.postAt(1, thisMonday + 20 * HOUR_MS)
        val origin = ReaderOrigin.Digest(thisMonday)
        assertEquals(a2, d.repo.nextPost(b1, origin))
        assertEquals(a1, d.repo.nextPost(a2, origin))
        assertNull(d.repo.nextPost(a1, origin), "the issue ends at its last post")
        // A past issue walks its own posts
        val old1 = d.postAt(3, thisMonday - 2 * DAY_MS)
        val old2 = d.postAt(3, thisMonday - 3 * DAY_MS)
        val lastWeek = ReaderOrigin.Digest(thisMonday - 7 * DAY_MS)
        assertEquals(old2, d.repo.nextPost(old1, lastWeek))
        assertNull(d.repo.nextPost(old2, lastWeek))
    }

    @Test
    fun theCurrentWeekUsesThePhonesZone() {
        // Monday 01:30 in Kolkata: the new week has begun there though UTC is still on Sunday
        val d = LevelTestData(now = at("2026-12-14T01:30", "Asia/Kolkata"), zoneId = "Asia/Kolkata")
        assertEquals(at("2026-12-14T00:00", "Asia/Kolkata"), d.repo.currentWeekStart())
        assertEquals("14 to 20 Dec", d.repo.weekLabel(d.repo.currentWeekStart()))
    }

    @Test
    fun fortnightsAndMonthsHaveFixedStartsAndLabels() {
        val z = "UTC"
        // Fortnights count from Monday 1 January 2024: 14 Dec 2026 is week 154, an even week, so it starts one
        assertEquals(at("2026-12-14T00:00", z), issueStartOf(at("2026-12-20T23:00", z), DigestPeriod.Fortnightly, z))
        assertEquals(at("2026-12-14T00:00", z), issueStartOf(at("2026-12-27T23:00", z), DigestPeriod.Fortnightly, z))
        assertEquals(at("2026-12-28T00:00", z), issueStartOf(at("2026-12-28T00:00", z), DigestPeriod.Fortnightly, z))
        assertEquals("14 to 27 Dec", issueLabel(at("2026-12-14T00:00", z), DigestPeriod.Fortnightly, z))
        assertEquals("28 Dec to 10 Jan", issueLabel(at("2026-12-28T00:00", z), DigestPeriod.Fortnightly, z))
        // Months start on the 1st, in the phone's zone
        assertEquals(at("2026-12-01T00:00", "Asia/Kolkata"), issueStartOf(at("2026-12-31T23:00", "Asia/Kolkata"), DigestPeriod.Monthly, "Asia/Kolkata"))
        assertEquals(at("2027-01-01T00:00", z), addIssues(at("2026-12-01T00:00", z), 1, DigestPeriod.Monthly, z))
        assertEquals(at("2026-11-01T00:00", z), addIssues(at("2026-12-01T00:00", z), -1, DigestPeriod.Monthly, z))
        assertEquals("December 2026", issueLabel(at("2026-12-01T00:00", z), DigestPeriod.Monthly, z))
        assertEquals(DigestPeriod.Weekly, DigestPeriod.decode(null))
    }
}
