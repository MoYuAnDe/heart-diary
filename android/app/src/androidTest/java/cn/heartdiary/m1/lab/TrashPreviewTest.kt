package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.trashPreview
import org.json.*
import org.junit.Assert.*
import org.junit.Test

/** Pure presentation policies, executed on Android's real JSONObject implementation. */
class TrashPreviewTest {
 private fun tomb()=JSONObject().put("id","entry-A").put("owner_role","peng").put("deleted_revision",4).put("deleted_at",2222222222222L)
 private fun entry()=JSONObject().put("id","entry-A").put("owner_role","peng").put("date","2026-10-23").put("text","original A").put("photos",JSONArray().put(JSONObject().put("assetId","asset-A").put("sortOrder",0)))
 private fun history(e:JSONObject=entry())=JSONObject().put("history",JSONArray().put(JSONObject().put("fromRevision",3).put("toRevision",4).put("snapshot",JSONObject().put("entry",e).put("deleted",false))))
 @Test fun exactDeletionSnapshotSuppliesOriginalFieldsWithoutMutatingTheTombstone(){val t=tomb();val before=t.toString();val p=trashPreview(t,history())!!;assertEquals("2026-10-23",p.date);assertEquals("original A",p.text);assertEquals("peng",p.ownerRole);assertEquals(listOf("asset-A"),p.photos);assertEquals(before,t.toString());assertFalse(t.has("date"))}
 @Test fun staleWrongEntryWrongOwnerAndAmbiguousSnapshotAreRefused(){
  assertNull(trashPreview(tomb(),history().apply{getJSONArray("history").getJSONObject(0).put("toRevision",3)}))
  assertNull(trashPreview(tomb(),history(entry().put("id","entry-B"))))
  assertNull(trashPreview(tomb(),history(entry().put("owner_role","ping"))))
  assertNull(trashPreview(tomb(),history().apply{getJSONArray("history").put(getJSONArray("history").getJSONObject(0))}))
  assertNull(trashPreview(tomb(),history().apply{getJSONArray("history").getJSONObject(0).getJSONObject("snapshot").put("deleted",true)}))
 }
 @Test fun missingNullAndInvalidFieldsRemainUnknownAndNeverUseDeletionDate(){val e=entry().put("date",JSONObject.NULL).put("text",3);e.remove("photos");val p=trashPreview(tomb(),history(e))!!;assertNull(p.date);assertNull(p.text);assertNull(p.photos);assertNull(trashPreview(tomb(),history(entry().put("date","2026-13-60")))!!.date)}
 @Test fun validEmptyPhotosDifferFromUnknownAndLegacyReferencesRemainReadable(){assertEquals(emptyList<String>(),trashPreview(tomb(),history(entry().put("photos",JSONArray())))!!.photos);val e=entry();e.remove("photos");e.put("assetId","legacy-asset");assertEquals(listOf("legacy-asset"),trashPreview(tomb(),history(e))!!.photos)}
 @Test fun malformedOrderOrDuplicateAssetsDoNotInventAUsablePhotoList(){assertNull(trashPreview(tomb(),history(entry().put("photos",JSONArray().put(JSONObject().put("assetId","asset-A").put("sortOrder",0.5)))))!!.photos);val a=JSONArray().put(JSONObject().put("assetId","asset-A").put("sortOrder",0)).put(JSONObject().put("assetId","asset-A").put("sortOrder",1));assertNull(trashPreview(tomb(),history(entry().put("photos",a)))!!.photos);assertNull(trashPreview(tomb().put("deleted_revision","4"),history()))}
}
