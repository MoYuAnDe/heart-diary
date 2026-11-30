package cn.heartdiary.m1.lab.data

/** DEBUG-only observation/barrier for a completed real GET; never supplies data or a save result. */
internal object EditorReadRuntimeProbe {
 @Volatile var afterRead:(suspend (String,Long)->Unit)?=null
 suspend fun observed(id:String,revision:Long){if(cn.heartdiary.m1.lab.BuildConfig.DEBUG)afterRead?.invoke(id,revision)}
}
