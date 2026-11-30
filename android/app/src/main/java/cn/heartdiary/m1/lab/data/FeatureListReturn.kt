package cn.heartdiary.m1.lab.data

/** A row's position in the viewport, independent of its current group or sort order. */
data class FeatureListReturn(val anchor:String?=null,val anchorOffset:Int=0,val draftsOpen:Boolean=false)

internal fun featureListRestoredScroll(saved:Int,anchorTop:Int?,anchorOffset:Int,max:Int):Int =
 (anchorTop?.let{it-anchorOffset}?:saved).coerceIn(0,max.coerceAtLeast(0))
