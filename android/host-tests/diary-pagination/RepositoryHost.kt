package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.ReadingEngine
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.json.JSONArray

internal data class RequestScope(val accountKey:String="peng",val datasetEpoch:String="synthetic-epoch",val deviceId:String="synthetic-device")
internal data class PageStamp(val scope:RequestScope=RequestScope(),val nonce:String="page-one")
internal enum class Screen{STORIES,HISTORY,DETAIL}
internal data class HostPage(
    val screen:Screen=Screen.STORIES,val phase:String="LOADING",val rows:List<JSONObject> = emptyList(),
    val entry:JSONObject?=null,val history:List<JSONObject> = emptyList(),val reading:StoryReading=StoryReading(calendar=true,timelineDay="2026-11-11"),
    val storyAnchor:String?=null,val refreshing:Boolean=false,val refreshFailed:Boolean=false
)
internal object ReferenceReadRuntimeProbe{ suspend fun reply(p:PageStamp,path:String,status:Int){} }
internal data class HostRequest(val path:String,val validator:String?)
internal class HostApi{
    val requests=mutableListOf<HostRequest>()
    val bodies=mutableMapOf<String,JSONObject>()
    val statuses=mutableMapOf<String,Int>()
    var before:(suspend(String)->Unit)?=null
    suspend fun call(method:String,path:String,token:String,ifNoneMatch:String?=null):ApiReply{
        requests+=HostRequest(path,ifNoneMatch);before?.invoke(path)
        val status=statuses[path]?:200
        if(status==0)throw java.io.IOException("OFFLINE")
        val body=bodies[path]?:JSONObject().put("code","NOT_FOUND")
        val tag=cacheDigest(body.toString())
        return if(status==200&&ifNoneMatch==tag)ApiReply(304,JSONObject(),tag)else ApiReply(status,body,if(status==200)tag else null)
    }
}
internal class DiaryRepository(val engine:ReadingEngine,val stamp:PageStamp=PageStamp()){
    // PRODUCTION_ENTRY_VALIDATION
    val state=MutableStateFlow(HostPage())
    val privateReads=PrivateReads(engine,engine,::current)
    val pageAccess=PageAccess(::current,{state.value},{state.value=it})
    var activeNonce=stamp.nonce
    fun current(p:PageStamp)=p.nonce==activeNonce&&p.scope==stamp.scope
    suspend fun request(p:PageStamp,path:String)=engine.api.call("GET",path,"synthetic-token")
}

internal class PageAccess(val current:(PageStamp)->Boolean,private val read:()->HostPage,private val write:(HostPage)->Unit){
    var value:HostPage
        get()=read()
        set(value)=write(value)
}
internal fun DiaryReadRepository(repo:DiaryRepository)=DiaryReadRepository(repo.pageAccess,repo.privateReads,repo::request)
