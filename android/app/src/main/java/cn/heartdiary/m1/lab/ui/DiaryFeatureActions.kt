package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.PageStamp
import cn.heartdiary.m1.lab.data.Screen
import org.json.JSONObject

internal suspend fun DiaryScreenModel.openMoodDraft(p:PageStamp,date:String,role:String) {
    moods.openDraft(p,date,role) { day ->
        go(p,Screen.MOODS,day,filter="draft")
        checkNotNull(state.value.stamp)
    }
}

internal suspend fun DiaryScreenModel.openDraftBoxItem(p:PageStamp,module:String,id:String) {
    val row=draftBox.openTarget(p,module,id)
    val screen=Screen.valueOf(row.getString("targetScreen"))
    val target=(row.opt("targetId") as? String)?.takeIf{it.isNotBlank()}
    val filter=(row.opt("targetFilter") as? String).orEmpty()
    go(p,screen,target,filter=filter)
    val next=state.value.stamp?:return
    if(!current(next)||state.value.screen!=screen||state.value.id!=target||state.value.filter!=filter)return
    if(module=="catalogs"){
        catalogs.select(next,id)
        check(current(next)&&state.value.screen==screen){"STALE_DRAFT_DESTINATION"}
    }
    if(module=="moods"&&moods.view.value.phase=="READY"){
        moods.selectRole(next,row.getString("role"))
        check(current(next)&&state.value.screen==screen){"STALE_DRAFT_DESTINATION"}
    }
}

internal suspend fun DiaryScreenModel.openSystemNotification(p:PageStamp,id:String,revision:Long,visibleNow:()->Boolean) {
    val row=notifications.systemRow(p,id,revision,visibleNow)?:return
    if(visibleNow()&&current(p))openNotification(p,row,visibleNow)
}

internal suspend fun DiaryScreenModel.openNotification(p:PageStamp,row:JSONObject,visibleNow:()->Boolean={true}) {
    notifications.open(p,row,visibleNow) { target, onEnter ->
        when(target.getString("kind")){
            "small_note"->goFromNotification(p,Screen.NOTE_EDITOR,target.getString("noteId"),onEnter=onEnter)
            "entry"->goFromNotification(p,Screen.DETAIL,target.getString("entryId"),
                filter=if(target.has("commentId"))"notification-comment:"+target.getString("commentId") else "",onEnter=onEnter)
            "suggestion"->goFromNotification(p,Screen.SUGGESTION_EDITOR,target.getString("suggestionId"),onEnter=onEnter)
            "question"->goFromNotification(p,Screen.QUESTION_DAY,target.getString("date"),onEnter=onEnter)
            else->return@open false
        }
        true
    }
}
