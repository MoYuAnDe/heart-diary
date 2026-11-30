package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import cn.heartdiary.m1.lab.sync.ApiReply
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.*
import java.util.UUID

class HostEngine {
 val cache=linkedMapOf<String,String>();var writes=0
 suspend fun pageCommands(scope:RequestStamp)=cache.filter{(key,_)->key.startsWith("ui-command|")}.values.toList()
 suspend fun writePageCache(scope:RequestStamp,key:String,value:String,immutable:Boolean=false,current:()->Boolean={true}):Boolean {
  if(!current())return false
  if(immutable)check(cache[key]==null||cache[key]==value){"IMMUTABLE_UI_COMMAND_CHANGED"}
  cache[key]=value;writes++;return true
 }
 suspend fun remoteChanged(scope:RequestStamp,id:String,revision:Long){}
}
class HostReads(var target:JSONObject) {
 suspend fun historySnapshot(p:PageStamp,id:String,historyId:String,fresh:Boolean)=target
 suspend fun changed(p:PageStamp,id:String,previousDate:String?,removed:Boolean){}
}
class HostPrivateReads {suspend fun forget(p:PageStamp,vararg paths:String){}}
class HostDiary {var sends=0;suspend fun deliverChange(p:PageStamp,c:PageCommand,operationId:String):ApiReply {sends++;return ApiReply(200,JSONObject().put("status",200).put("result",JSONObject().put("id",c.id).put("revision",JSONObject(c.envelope).getLong("expectedRevision")+1).put("deleted",false).put("restoredFrom",JSONObject(c.envelope).getJSONObject("payload").optString("historyId"))))}}
class ModelHost(val engine:HostEngine,entry:JSONObject,target:JSONObject){
 val page=PageStamp();var active=true
 val state=MutableStateFlow(DiaryPage(stamp=page,entry=entry,history=listOf(target)))
 val diaryReads=HostReads(target);val diary=HostDiary();val privateReads=HostPrivateReads();val changes=Mutex()
 var read:suspend(String)->ApiReply={path->when{path.startsWith("/api/v2/entries/")->ApiReply(200,entry);else->error("unexpected read $path")}}
 fun current(p:PageStamp)=active&&p==page
 suspend fun request(p:PageStamp,path:String):ApiReply {check(current(p));return read(path)}
 fun list(array:JSONArray)=(0 until array.length()).map{array.getJSONObject(it)}
 private fun canonical(value:Any?):String=value.toString()
 // PRODUCTION_METHODS
}
