package cn.heartdiary.m1.lab.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class CoupleFieldPublicationTest {
    private val form=CoupleForm(target="peng",name="未保存的昵称",avatar="avatar-new",revision=3,
        publishedName="已经保存的昵称",publishedAvatar="avatar-old")

    @Test fun selectingAvatarDoesNotPublishTheOtherVisibleField() {
        val payload=coupleSubmissionPayload(form,"avatar")
        assertEquals("已经保存的昵称",payload.getString("name"))
        assertEquals("avatar-new",payload.getString("avatarAssetId"))
        assertEquals(2,payload.length())
    }

    @Test fun savingNicknameDoesNotPublishAnUnsubmittedAvatar() {
        val payload=coupleSubmissionPayload(form,"name")
        assertEquals("未保存的昵称",payload.getString("name"))
        assertEquals("avatar-old",payload.getString("avatarAssetId"))
    }

    private fun pending(part:String):Pair<String,JSONObject> {
        val key=checkNotNull(PrivateDraftForms.key("peng","preview-epoch","preview-device","couple","peng"))
        val wire=JSONObject().put("operationId","profile-field-operation").put("deviceId","preview-device")
            .put("datasetEpoch","preview-epoch").put("expectedRevision",3).put("payload",coupleSubmissionPayload(form,part))
        val row=JSONObject().put("target","peng").put("name",form.name).put("date","").put("avatar",form.avatar)
            .put("revision",3).put("phase","PENDING").put("frozen",wire.toString()).put("savePart",part)
            .put("publishedName",form.publishedName).put("publishedAvatar",form.publishedAvatar)
        return key to row
    }

    private fun receipt(revision:Long=4)=JSONObject().put("status",200).put("result",JSONObject()
        .put("kind","profile").put("id","peng").put("revision",revision))

    @Test fun backgroundAvatarReceiptRetainsUnsavedNicknameAndAdvancesItsBaseRevision() {
        val (key,row)=pending("avatar")
        val request=PrivateDraftForms.pendingReceipts("peng","preview-epoch","preview-device",key,row.toString()).single()
        val applied=checkNotNull(PrivateDraftForms.acceptReceipt("peng","preview-epoch","preview-device",key,row.toString(),request,200,receipt()))
        val restored=JSONObject(checkNotNull(applied.value))
        assertEquals("EDIT",restored.getString("phase"))
        assertEquals(form.name,restored.getString("name"))
        assertEquals(form.publishedName,restored.getString("publishedName"))
        assertEquals("avatar-new",restored.getString("publishedAvatar"))
        assertEquals(4,restored.getLong("revision"))
        assertTrue(restored.isNull("frozen"))
        val recaptured=PrivateDraftForms.capture("peng","preview-epoch","preview-device",key,row.toString(),restored.toString()).single()
        assertEquals(form.name,recaptured.content!!.getString("name"))
        assertNull(recaptured.operationId)
    }

    @Test fun backgroundNicknameReceiptRetainsUnpublishedAvatar() {
        val (key,row)=pending("name")
        val request=PrivateDraftForms.pendingReceipts("peng","preview-epoch","preview-device",key,row.toString()).single()
        val applied=checkNotNull(PrivateDraftForms.acceptReceipt("peng","preview-epoch","preview-device",key,row.toString(),request,200,receipt()))
        val restored=JSONObject(checkNotNull(applied.value))
        assertEquals("EDIT",restored.getString("phase"))
        assertEquals("avatar-new",restored.getString("avatar"))
        assertEquals("avatar-old",restored.getString("publishedAvatar"))
        assertEquals(form.name,restored.getString("publishedName"))
    }

    @Test fun wrongAccountOrRevisionCannotAcknowledgeThePartialSave() {
        val (key,row)=pending("avatar")
        val request=PrivateDraftForms.pendingReceipts("peng","preview-epoch","preview-device",key,row.toString()).single()
        assertNull(PrivateDraftForms.acceptReceipt("ping","preview-epoch","preview-device",key,row.toString(),request,200,receipt()))
        assertNull(PrivateDraftForms.acceptReceipt("peng","preview-epoch","preview-device",key,row.toString(),request,200,receipt(5)))
    }

    @Test fun unpublishedLocalAvatarDoesNotBlockRetryOfTheIndependentNicknameCommand() {
        fun request(part:String,wrongAvatar:Boolean=false):PrivateFormReceipt {
            val (key,row)=pending(part)
            row.put("local",JSONObject().put("accountKey","peng").put("datasetEpoch","preview-epoch")
                .put("bucket","drafts").put("assetId","avatar-new").put("localId","local-avatar-file"))
                .put("verified",false)
            if(wrongAvatar){val wire=JSONObject(row.getString("frozen"));wire.getJSONObject("payload").put("avatarAssetId","avatar-new");row.put("frozen",wire.toString())}
            return PrivateDraftForms.pendingReceipts("peng","preview-epoch","preview-device",key,row.toString()).single()
        }
        assertEquals("PUT",request("name").method)
        assertEquals("/api/v2/profiles/peng",request("name").path)
        assertNull(request("avatar").method)
        assertNull(request("name",wrongAvatar=true).method)
    }
}
