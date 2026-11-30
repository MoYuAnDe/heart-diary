package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.data.MoodForm
import cn.heartdiary.m1.lab.data.MoodView

/** Presentation only: the existing form and receipt phases continue to own saving. */
internal fun moodStatusCopy(form:MoodForm):String=when {
 form.phase=="SAVED"&&form.frozen==null->"心情已保存"
 form.phase=="EDIT"&&form.frozen==null&&form.pending->"正在保存心情选择…"
 form.phase=="EDIT"&&form.frozen==null&&form.message in listOf("已暂存本机，尚未同步","本机选择仍保留，尚未同步")->"已暂存，尚未保存"
 form.phase=="PENDING"&&form.frozen!=null->if(form.method=="DELETE")"暂时无法确认是否删除，请重试。"else"暂时无法确认是否保存，请重试。"
 else->editorStatusCopy(form.phase,form.message,form.frozen!=null,form.pending,form.method=="DELETE")
}

internal fun moodHistoryEmpty(view:MoodView)=view.phase=="READY"&&view.rows.isEmpty()

/** Widths include system-scaled, measured labels and the tile's horizontal padding. */
internal fun moodOptionColumns(availableWidthPx:Int,minimumOptionWidthPx:Int,gapPx:Int):Int=
 ((availableWidthPx+gapPx)/(minimumOptionWidthPx.coerceAtLeast(1)+gapPx)).coerceIn(1,3)
