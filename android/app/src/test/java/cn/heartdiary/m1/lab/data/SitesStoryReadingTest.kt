package cn.heartdiary.m1.lab.data

import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Protects the month/day split and the filters sent before pagination begins. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SitesStoryReadingTest {
    @Test fun monthAndFavoritesAreSentToServerBeforeTheFirstPage() {
        val query = storyEntryQuery(StoryReading(month = "2024-02", favoritesOnly = true, timelineDay = "2024-02-29"))
        assertEquals("/api/v3/entries?from=2024-02-01&to=2024-02-29&favorite=1&limit=24", query.path())
        assertEquals("/api/v3/entries?from=2024-02-01&to=2024-02-29&favorite=1&limit=24&cursor=second.signature", query.path("second.signature"))
        assertFalse(query.acceptsDay(LocalDate.parse("2024-01-31")))
        assertFalse(query.acceptsDay(LocalDate.parse("2024-03-01")))
    }

    @Test fun calendarUsesOneDayAndUndatedRetainsFavoriteScope() {
        assertEquals("/api/v3/entries?date=2024-02-29&limit=24",
            storyEntryQuery(StoryReading(calendar = true, month = "2024-02", day = "2024-02-29")).path())
        assertEquals("/api/v3/entries?undated=1&favorite=1&limit=24",
            storyEntryQuery(StoryReading(month = "2024-02", favoritesOnly = true), undated = true).path())
    }

    @Test fun normalizationAndDurableEncodingKeepTheChosenModeMonthAndFavorites() {
        val chosen = StoryReading(calendar = false, month = "2023-12", favoritesOnly = true, timelineDay = "2023-12-31")
        val restored = StoryReadingPolicy.timeline(StoryReadingPolicy.decode(StoryReadingPolicy.encode(chosen)))
        assertFalse(restored.calendar)
        assertEquals("2023-12", restored.month)
        assertTrue(restored.favoritesOnly)
        assertEquals("2023-12-31", restored.timelineDay)
        val calendar = StoryReadingPolicy.timeline(StoryReading(calendar = true, month = "2024-02", day = "2024-02-29"))
        assertTrue(calendar.calendar)
        assertEquals("2024-02-29", calendar.day)
        assertEquals(calendar, StoryReadingPolicy.restore(StoryReadingPolicy.encode(calendar)))
    }

    @Test fun anOldDayOnlyNavigationCacheBecomesTheSameCalendarDay() {
        val restored = StoryReadingPolicy.restore("L|*|*|0|0|2024-02-29")
        assertTrue(restored.calendar)
        assertEquals("2024-02", restored.month)
        assertEquals("2024-02-29", restored.day)
        assertEquals("2024-02-29", restored.timelineDay)
    }

    @Test fun switchingTabsRestoresIndependentMonthAndCalendarSelections() {
        val tabs = StoryReadingTabs()
            .remember(StoryReading(month = "2023-12", favoritesOnly = true, timelineDay = "2023-12-31"))
            .remember(StoryReading(calendar = true, month = "2024-02", day = "2024-02-29", timelineDay = "2024-02-29"))
        val month = tabs.resolve(StoryReading())
        val day = tabs.resolve(StoryReading(calendar = true))
        assertEquals("2023-12", month.month)
        assertTrue(month.favoritesOnly)
        assertFalse(month.calendar)
        assertEquals("2024-02-29", day.timelineDay)
        assertTrue(day.calendar)
        assertFalse(day.favoritesOnly)
        val restored = StoryReadingTabs.restore(StoryReadingPolicy.encode(month), StoryReadingPolicy.encode(day))
        assertEquals(month, restored.resolve(StoryReading()))
        assertEquals(day, restored.resolve(StoryReading(calendar = true)))
    }

    @Test fun legacyFallbackFiltersTheWholeResponseAndKeepsUndatedItemsSeparate() {
        fun row(id: String, date: String?, favorite: Boolean) = JSONObject()
            .put("id", id).put("date", date ?: JSONObject.NULL).put("favorite", favorite).put("time", "12:00")
        val response = (1..40).map { row("outside-$it", "2024-03-01", true) } + listOf(
            row("feb-ordinary", "2024-02-28", false),
            row("feb-first", "2024-02-01", true),
            row("feb-last", "2024-02-29", true),
            row("undated", null, true),
            row("last-year", "2023-02-28", true))
        val month = legacyStoryWindow(response, storyEntryQuery(StoryReading(month = "2024-02", favoritesOnly = true)))
        assertEquals(listOf("feb-last", "feb-first"), month.rows.map { it.getString("id") })
        assertNull(month.nextCursor)
        val calendar = legacyStoryWindow(response, storyEntryQuery(StoryReading(calendar = true, day = "2024-02-28")))
        assertEquals(listOf("feb-ordinary"), calendar.rows.map { it.getString("id") })
        val undated = legacyStoryWindow(response, storyEntryQuery(StoryReading(favoritesOnly = true), undated = true))
        assertEquals(listOf("undated"), undated.rows.map { it.getString("id") })
    }

    @Test fun leapMonthGridIsMondayFirstAndKeepsEveryDate() {
        val days = StoryReadingPolicy.cells("2024-02")
        assertEquals(35, days.size)
        assertEquals(listOf(null, null, null, LocalDate.parse("2024-02-01")), days.take(4))
        assertEquals(29, days.filterNotNull().size)
        assertEquals(LocalDate.parse("2024-02-29"), days.filterNotNull().last())
    }
}
