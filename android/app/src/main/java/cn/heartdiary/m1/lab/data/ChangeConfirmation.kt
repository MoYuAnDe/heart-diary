package cn.heartdiary.m1.lab.data

/** The version rendered by the initiating page, including the selected historical snapshot. */
data class ChangeVersion(
 val entryId:String,
 val revision:Long,
 val orderRevision:Long?,
 val content:String,
 val historyId:String?=null,
 val historySnapshot:String?=null
)

internal fun revisionForChange(shown:ChangeVersion,observed:ChangeVersion):Long {
 check(shown.revision>0&&shown==observed){"DISPLAYED_CHANGE_CONFLICT"}
 return shown.revision
}
