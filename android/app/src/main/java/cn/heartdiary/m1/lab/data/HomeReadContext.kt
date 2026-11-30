package cn.heartdiary.m1.lab.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import java.io.IOException
import javax.net.ssl.SSLException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** A home read owns one Shanghai date; cache-only reads cannot start HTTP. */
internal class HomeReadContext(
 val current:()->Boolean,
 val cacheOnly:Boolean,
 val date:String,
):AbstractCoroutineContextElement(Key){
 companion object Key:CoroutineContext.Key<HomeReadContext>
 var status:Int?=null
 var failure:String?=null
 fun check(){if(!current())throw CancellationException("Obsolete home read")}
 val connectionFailure get()=cacheOnly||status in setOf(429,502,503,504)||failure in setOf("timeout","transport")
 val retryable get()=connectionFailure||status?.let{it>=500}==true
}

internal fun readFailureKind(e:Exception):String=when(e){
 is java.net.SocketTimeoutException->"timeout"
 is SSLException->"tls"
 is IOException->"transport"
 is org.json.JSONException->"parse"
 else->"invalid"
}

internal suspend fun homeReadContext()=currentCoroutineContext()[HomeReadContext]
