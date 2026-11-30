package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.footprintsApiPathAllowed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FootprintCityAlbumTest {
    @Test fun cityDiariesUseReadOnlySignedPagination() {
        val path = "/api/v2/footprints/cities/310000/entries"
        val cursor = "boundary." + "s".repeat(43)
        assertTrue(footprintsApiPathAllowed("GET", path))
        assertTrue(footprintsApiPathAllowed("GET", "$path?cursor=$cursor"))
        assertFalse(footprintsApiPathAllowed("POST", path))
        assertFalse(footprintsApiPathAllowed("GET", "$path?cursor=0"))
        assertFalse(footprintsApiPathAllowed("GET", "$path?after=1"))
        assertFalse(footprintsApiPathAllowed("GET", "$path?cursor=$cursor&cursor=$cursor"))
    }

    @Test fun captureTimeUsesTheDayInItsRecordedOffset() {
        assertEquals("2026-11-25",
            cityAlbumDate("2026-11-25T23:40:00-05:00", "2026-11-26", "day"))
        assertEquals("2026-11-25", cityAlbumDate("2026-11-25 23:40:00", null, "unknown"))
    }

    @Test fun noCaptureTimeKeepsTheExistingAlbumDatePrecision() {
        assertEquals("2026-11", cityAlbumDate(null, "2026-11", "month"))
        assertEquals("2026", cityAlbumDate("invalid", "2026", "year"))
        assertEquals("2026-11-25", cityAlbumDate(null, "2026-11-25", "day"))
    }

    @Test fun missingOrInvalidDatesStayUnknown() {
        assertNull(cityAlbumDate(null, null, "unknown"))
        assertNull(cityAlbumDate("2026-02-30T12:00:00Z", "2026-02-30", "day"))
    }
}
