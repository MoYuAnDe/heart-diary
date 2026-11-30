package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.DiaryPage
import cn.heartdiary.m1.lab.data.Screen
import org.json.JSONObject

private val entryDecisionFields=listOf("date","time","text","why","mood","moodOptionId","stickerId","favorite","memorial","location")

private fun normalizedLocationValue(value:Any?):Any? = when(value){
    null,JSONObject.NULL->null
    is JSONObject->buildMap<String,Any?>{
        val keys=value.keys()
        while(keys.hasNext()){
            val k=keys.next()
            val v=normalizedLocationValue(value.opt(k))
            if(v!=null)put(k,v)
        }
    }.takeIf{it.isNotEmpty()}
    is org.json.JSONArray->List(value.length()){normalizedLocationValue(value.opt(it))}
    is Number->value.toDouble()
    is String->value.trim().takeUnless{it.isBlank()||it=="null"}
    else->value
}

/** Compare the editable value, rather than treating the local persistence flag as unsaved work. */
internal fun sitesEntryFieldsChanged(current:JSONObject,original:JSONObject):Boolean = entryDecisionFields.any { key ->
    fun value(source:JSONObject):Any? = when(key){
        "favorite","memorial"->source.optBoolean(key,false)
        "text","why"->source.optString(key,"")
        "location"->normalizedLocationValue(source.opt("location"))
        else->source.opt(key).takeUnless{it==JSONObject.NULL||it==""}
    }
    value(current)!=value(original)
}

internal fun sitesEditorHasUnsavedChanges(page:DiaryPage):Boolean {
    if(page.screen!=Screen.EDITOR)return false
    if(page.formPending)return true
    val draft=page.editor?:return false
    if(draft.pendingSelection)return true
    val row=draft.row
    if(row.lastAckRevision==row.localRevision&&draft.operation?.state=="ACK")return false
    if(!draft.sourceCurrent||page.editorReviewRequired)return true
    val remote=page.entry?.takeIf{row.remoteRevision!=null&&it.optLong("revision",-1)==row.remoteRevision}
    if(remote!=null){
        val photos=remote.optJSONArray("photos")
        val savedAssets=(0 until (photos?.length()?:0)).map{photos!!.getJSONObject(it).getString("assetId")}
        return sitesEntryFieldsChanged(draft.fields,remote)||draft.photos.map{it.assetId}!=savedAssets||
            draft.photos.any{!it.serverLinked}
    }
    if(row.remoteRevision!=null)return row.localRevision>(row.lastAckRevision?:0)
    return draft.hasContent||draft.operation!=null
}
