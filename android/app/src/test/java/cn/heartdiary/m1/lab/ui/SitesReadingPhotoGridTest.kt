package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.readingPhotoRows
import org.junit.Assert.assertEquals
import org.junit.Test

class SitesReadingPhotoGridTest {
 @Test fun oneAndTwoPhotosKeepTheirFullWidthRows(){
  assertEquals(listOf(listOf(0)),readingPhotoRows(1).map{it.toList()})
  assertEquals(listOf(listOf(0,1)),readingPhotoRows(2).map{it.toList()})
 }
 @Test fun ninePhotosRemainVisibleInThreeRows(){
  assertEquals(listOf(listOf(0,1,2),listOf(3,4,5),listOf(6,7,8)),readingPhotoRows(9).map{it.toList()})
 }
 @Test fun incompleteLastRowsKeepTheirOriginalAttachmentOrder(){
  assertEquals(listOf(listOf(0,1,2),listOf(3)),readingPhotoRows(4).map{it.toList()})
  assertEquals(listOf(listOf(0,1,2),listOf(3,4,5),listOf(6,7)),readingPhotoRows(8).map{it.toList()})
 }
}
