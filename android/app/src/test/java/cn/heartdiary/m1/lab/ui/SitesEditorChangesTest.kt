package cn.heartdiary.m1.lab.ui

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[35])
class SitesEditorChangesTest {
    private fun entry()=JSONObject().put("date","2026-11-18").put("time","08:30").put("text","一起散步")
    @Test fun acknowledgementMetadataIsNotAnEditableChange(){
        assertFalse(sitesEntryFieldsChanged(entry().put("revision",9).put("owner_role","peng"),entry().put("revision",8)))
    }
    @Test fun missingOptionalDefaultsDoNotInventUnsavedWork(){
        assertFalse(sitesEntryFieldsChanged(entry().put("why","").put("memorial",false).put("moodOptionId",JSONObject.NULL),entry()))
    }
    @Test fun editingThenRestoringOriginalTextIsClean(){
        val changed=entry().put("text","散步后看了电影")
        assertTrue(sitesEntryFieldsChanged(changed,entry()))
        changed.put("text","一起散步")
        assertFalse(sitesEntryFieldsChanged(changed,entry()))
    }
    @Test fun dateMoodStickerAndFlagsArePartOfTheDecision(){
        for((key,value)in listOf("date" to "2026-11-17","time" to "10:00","moodOptionId" to "calm","stickerId" to "smile","favorite" to true,"memorial" to true))
            assertTrue(key,sitesEntryFieldsChanged(entry().put(key,value),entry()))
    }
    @Test fun locationChangesAndClearsTriggerUnsavedCheck(){
        val place=JSONObject().put("coordinateSystem","WGS84").put("latitude",31.2397).put("longitude",121.4998)
            .put("address","外滩").put("city",JSONObject().put("name","上海市"))
        val samePlace=JSONObject().put("city",JSONObject().put("name","上海市")).put("address","外滩")
            .put("longitude",121.4998).put("latitude",31.2397).put("coordinateSystem","WGS84")
        assertTrue(sitesEntryFieldsChanged(entry().put("location",place),entry()))
        assertTrue(sitesEntryFieldsChanged(entry().put("location",JSONObject.NULL),entry().put("location",place)))
        assertFalse(sitesEntryFieldsChanged(entry().put("location",place),entry().put("location",samePlace)))
    }
}
