package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.AlbumRules
import cn.heartdiary.m1.lab.data.albumApiPathAllowed
import org.junit.Assert.*
import org.junit.Test

/** Catches invented date components, diary's nine-photo limit, and UTF-16-only caption checks. */
class AlbumRulesTest {
 @Test fun partialDatesNeverInventMonthOrDay() {
  assertTrue(AlbumRules.validDate("2024","year"))
  assertTrue(AlbumRules.validDate("2024-02","month"))
  assertTrue(AlbumRules.validDate("2024-02-29","day"))
  assertTrue(AlbumRules.validDate("","unknown"))
  assertFalse(AlbumRules.validDate("2023-02-29","day"))
  assertFalse(AlbumRules.validDate("2024-01-01","year"))
  assertFalse(AlbumRules.validDate("2024","unknown"))
  assertEquals("2024 年",AlbumRules.dateLabel("2024","year"))
  assertEquals("日期未知",AlbumRules.dateLabel(null,"unknown"))
 }
 @Test fun batchAcceptsTwelveAndRejectsThirteenWithoutTruncation() {
  assertTrue(AlbumRules.canAppend(9,3));assertFalse(AlbumRules.canAppend(9,4))
  assertTrue(AlbumRules.canAppend(0,12));assertFalse(AlbumRules.canAppend(0,13))
 }
 @Test fun captionsCountGraphemeClustersAndBoundStorage() {
  assertTrue(AlbumRules.captionValid("👨‍👩‍👧‍👦".repeat(200)))
  assertFalse(AlbumRules.captionValid("👨‍👩‍👧‍👦".repeat(201)))
  assertFalse(AlbumRules.captionValid("a"+"\u0301".repeat(10000)))
 }
 @Test fun filtersAreExclusiveAndDatesRemainExact() {
  assertEquals("?year=2024",AlbumRules.filterQuery("year:2024"))
  assertEquals("?month=2024-02",AlbumRules.filterQuery("month:2024-02"))
  assertEquals("?date=2024-02-29",AlbumRules.filterQuery("day:2024-02-29"))
  assertEquals("",AlbumRules.filterQuery(""))
 }
 @Test fun albumApiAllowlistKeepsQueryAndLegacyIdBoundaries() {
  assertTrue(albumApiPathAllowed("/api/v2/album?date=2024-02-29&cursor=abc_-123"))
  assertTrue(albumApiPathAllowed("/api/v2/album/legacy%3Aphoto"))
  assertFalse(albumApiPathAllowed("/api/v2/album?year=2024&month=2024-02"))
  assertFalse(albumApiPathAllowed("/api/v2/album/%2Fprivate"))
  assertFalse(albumApiPathAllowed("/api/v2/album?date=2023-02-29"))
 }
}
