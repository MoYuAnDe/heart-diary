package cn.heartdiary.m1.lab.data

import org.json.JSONObject

/** A profile field action never publishes another field's private, unsaved edits. */
internal fun coupleSubmissionPayload(form:CoupleForm,part:String):JSONObject {
    require(part in setOf("all","name","avatar"))
    if(form.target=="start")return JSONObject().put("date",form.date)
    val name=if(part=="avatar")form.publishedName else form.name.trim()
    val avatar=if(part=="name")form.publishedAvatar else form.avatar
    return JSONObject().put("name",name).put("avatarAssetId",avatar?:JSONObject.NULL)
}
