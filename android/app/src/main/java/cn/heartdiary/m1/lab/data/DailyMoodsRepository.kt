package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.json.JSONArray
import java.time.LocalDate
import java.util.UUID

fun checkedMoodDate(date:String)=date.also{require(it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))&&LocalDate.parse(it).toString()==it)}
data class MoodForm(val date:String="",val role:String="",val moodKey:String="",val id:String?=null,val revision:Long?=null,val frozen:String?=null,val method:String="PUT",val phase:String="EDIT",val message:String="",val remote:JSONObject?=null,val pending:Boolean=false,val leaving:Boolean=false)
data class MoodView(val phase:String="LOADING",val date:String="",val today:String="",val rows:List<JSONObject> = emptyList(),val slots:List<JSONObject> = emptyList(),val options:List<JSONObject> = emptyList())
internal object MoodFormRuntimeProbe {
 @Volatile var beforePersist:(suspend (PageStamp)->Unit)?=null
 suspend fun persist(p:PageStamp){if(BuildConfig.DEBUG)beforePersist?.invoke(p)}
}
/** Separate module forms and dated read cache, encrypted by the existing account protection. */
class DailyMoodsRepository internal constructor(
 private val data:PageData,
 private val pageAccess:PageAccess,
 private val privateReads:PrivateReads,
 private val dateSelected:suspend (PageStamp,String)->Unit,
 private val bundledOptions:suspend ()->String,
 private val today:()->String={StoryReadingPolicy.today().toString()},
) {
 val state=MutableStateFlow(MoodForm())
 val view=MutableStateFlow(MoodView())
 val home=MutableStateFlow(MoodView())
 val homeSelector=MutableStateFlow(false)
 val selectorOptions=MutableStateFlow<List<JSONObject>>(emptyList())
 val localDrafts=MutableStateFlow<List<JSONObject>>(emptyList())
 private val mutex=Mutex();private val reads=Mutex();private var sequence=0L
 private var homeSelectorRequest=0L
 private var bundle:List<JSONObject>?=null
 private var serverOptions:List<JSONObject>?=null
 private var persistedOptions:String?=null
 private var owner:String?=null
 private fun identity(p:PageStamp)="${p.scope.accountKey}|${p.scope.datasetEpoch}|${p.scope.deviceId}|${p.scope.sessionGeneration}|${p.scope.scopeNonce}"
 fun owns(p:PageStamp)=owner==null||owner==identity(p)
 fun clear(){sequence++;homeSelectorRequest++;owner=null;state.value=MoodForm();view.value=MoodView();home.value=MoodView();homeSelector.value=false;serverOptions=null;persistedOptions=null;selectorOptions.value=emptyList();localDrafts.value=emptyList()}
 private fun enter(p:PageStamp){checkPage(p);if(owner!=null&&owner!=identity(p))clear();owner=identity(p)}
 private fun activeView()=if(pageAccess.value.screen==Screen.HOME)home.value else view.value
 private fun stale(){if(pageAccess.value.screen==Screen.HOME)home.value=home.value.copy(phase="STALE")else view.value=view.value.copy(phase="STALE")}
 private fun key(p:PageStamp)="moods-forms|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun cacheKey(p:PageStamp)="moods-home|${p.scope.datasetEpoch}|${p.scope.deviceId}"
 private fun optionsKey(p:PageStamp)=cacheKey(p)+"|options"
 private fun checkPage(p:PageStamp){check(pageAccess.current(p)){"STALE_MOOD_PAGE"}}
 private fun formKey(f:MoodForm)="${checkedMoodDate(f.date)}_${f.role.also{require(it in listOf("peng","ping"))}}"
 private fun encode(f:MoodForm)=JSONObject().put("date",f.date).put("role",f.role).put("moodKey",f.moodKey).put("id",f.id?:JSONObject.NULL).put("revision",f.revision?:JSONObject.NULL).put("frozen",f.frozen?:JSONObject.NULL).put("method",f.method).put("phase",f.phase).put("message",f.message).put("remote",f.remote?:JSONObject.NULL)
 private fun decode(j:JSONObject)=MoodForm(date=checkedMoodDate(j.getString("date")),role=j.getString("role").also{require(it in listOf("peng","ping"))},moodKey=j.optString("moodKey"),id=if(j.isNull("id"))null else j.getString("id"),revision=if(j.isNull("revision"))null else j.getLong("revision"),frozen=if(j.isNull("frozen"))null else j.getString("frozen"),method=j.optString("method","PUT"),phase=j.optString("phase","EDIT"),message=j.optString("message"),remote=j.optJSONObject("remote"))
 private fun restored(f:MoodForm)=f.copy(phase=when(f.phase){"SENDING","AUTH_REQUIRED"->if(f.frozen!=null)"PENDING"else"EDIT";else->f.phase},message=if(f.frozen!=null)"原日期和原请求仍保留；请核对保存结果"else"本机选择仍保留，尚未同步")
 private fun list(j:JSONArray)=(0 until j.length()).map{j.getJSONObject(it)}
 private fun options(j:JSONObject)=list(j.getJSONArray("options")).also{options->
  val keys=options.map{it.get("moodKey")}
  check(keys.isNotEmpty()&&keys.toSet().size==keys.size&&keys.all{it is String&&it.isNotBlank()})
  check(options.all{it.get("label").let{v->v is String&&v.isNotBlank()}&&it.get("emoji").let{v->v is String&&v.isNotBlank()}})
 }
 private fun readView(j:JSONObject)=MoodView("READY",checkedMoodDate(j.getString("date")),checkedMoodDate(j.getString("today")),list(j.getJSONArray("dailyMoods")),list(j.getJSONArray("slots")),options(j)).also{v->
  check(v.slots.size==2&&v.slots.map{it.getString("role")}.toSet()==setOf("peng","ping"))
  check(v.slots.all{slot->
   slot.getString("date")==v.date&&slot.has("deletedAt")&&slot.has("id")&&slot.has("revision")&&
    if(slot.isNull("id"))slot.isNull("revision")&&slot.isNull("deletedAt")
    else slot.getString("id").isNotBlank()&&(slot.get("revision") is Int||slot.get("revision") is Long)&&slot.getLong("revision")>0
  })
  check(v.rows.map{it.getString("role")}.toSet().size==v.rows.size&&v.rows.all{row->
   row.getString("date")==v.date&&v.slots.any{slot->slot.getString("role")==row.getString("role")&&!slot.isNull("revision")&&slot.isNull("deletedAt")&&slot.getString("id")==row.getString("id")&&slot.getLong("revision")==row.getLong("revision")}
  })
  check(v.slots.all{slot->slot.isNull("id")||!slot.isNull("deletedAt")||v.rows.any{it.getString("role")==slot.getString("role")}})
 }
 private suspend fun <T> optionCache(action:suspend ()->T):T?=try{action()}catch(e:CancellationException){throw e}catch(_:Exception){null}
 private suspend fun localOptions(p:PageStamp,current:()->Boolean){
  if(serverOptions!=null)return
  val fallback=bundle?:optionCache{options(JSONObject(bundledOptions()))}.also{bundle=it}
  if(!current()||!owns(p)||serverOptions!=null)return
  if(fallback!=null)selectorOptions.value=fallback
  val saved=optionCache{data.readPageCache(p.scope,optionsKey(p))}
  val cached=saved?.let{runCatching{options(JSONObject(it))}.getOrNull()}
  if(current()&&owns(p)&&serverOptions==null&&cached!=null){
   persistedOptions=saved;serverOptions=cached;selectorOptions.value=cached
  }
 }
 private suspend fun confirmedOptions(p:PageStamp,v:MoodView){
  val wire=JSONObject().put("options",JSONArray(v.options)).toString()
  val homeRead=homeReadContext()
  fun current()=pageAccess.current(p)&&owns(p)&&homeRead?.current?.invoke()!=false
  if(!current())return
  serverOptions=v.options
  selectorOptions.value=v.options
  if(wire!=persistedOptions&&optionCache{data.writePageCache(p.scope,optionsKey(p),wire,current=::current)}==true&&current())
   persistedOptions=wire
 }
 private suspend fun all(p:PageStamp)=data.readPageCache(p.scope,key(p))?.let(::JSONObject)?:JSONObject()
 suspend fun localDraftDeletion(p:PageStamp,id:String):LocalDraftDeletion {checkPage(p);return data.pageDraftDeletion(p.scope,key(p),id){pageAccess.current(p)}}
 suspend fun deleteLocalDraft(p:PageStamp,id:String):Boolean=mutex.withLock {
  checkPage(p)
  removeLocalForm(data,pageAccess,p,key(p),id){sequence++;localDrafts.value=localDrafts.value.filter{it.optString("date")+"_"+it.optString("role")!=id};if(state.value.date.isNotBlank()&&formKey(state.value)==id)state.value=MoodForm()}
 }
 private suspend fun save(p:PageStamp,f:MoodForm,publish:Boolean=true){
  checkPage(p);val forms=all(p);checkPage(p);val k=formKey(f)
  if(f.phase in listOf("SAVED","DELETED"))forms.remove(k)else forms.put(k,encode(f))
  check(data.writePageCache(p.scope,key(p),forms.toString(),current={pageAccess.current(p)}));checkPage(p)
  localDrafts.value=forms.keys().asSequence().map{forms.getJSONObject(it)}.toList()
  if(publish)state.value=f
 }
 private suspend fun read(p:PageStamp,date:String?):Pair<Int,JSONObject>{checkPage(p);val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v2/daily-moods"+(date?.let{"?date=${checkedMoodDate(it)}"}?:""),a.token);checkPage(p);return r.status to r.body}
 private suspend fun unauthorized(p:PageStamp,status:Int,j:JSONObject){if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,j),current={pageAccess.current(p)})}
 /** Entry/resume reads retain an open form's exact input, revision and original request. */
 internal suspend fun acceptRead(p:PageStamp,j:JSONObject,homeRead:Boolean,preserveForm:Boolean){
  checkPage(p);enter(p);val v=readView(j)
  check(if(homeRead)pageAccess.value.screen==Screen.HOME&&v.date==v.today else pageAccess.value.screen==Screen.MOODS)
  if(homeRead){
   check(v.date==today())
   home.value=v
   confirmedOptions(p,v)
   return
  }
  view.value=v
  confirmedOptions(p,v)
  checkPage(p)
  val f=state.value
  if(preserveForm&&f.date.isNotBlank()){
   if(p.scope.accountKey!="admin"&&f.date!=v.today&&f.frozen==null&&f.phase=="EDIT")state.value=f.copy(phase="DAY_CHANGED",message="已跨日：${f.date} 的本机选择保留，请打开今天记录")
  }else{
   dateSelected(p,v.date)
   openLocked(p,if(p.scope.accountKey=="admin")f.role.takeIf{it in listOf("peng","ping") }?:"peng" else p.scope.accountKey)
  }
 }
 suspend fun enterHome(p:PageStamp){refreshHome(p)}
 suspend fun refreshHome(p:PageStamp)=refreshHome(p,waitForTurn=true)
 private suspend fun refreshHome(p:PageStamp,waitForTurn:Boolean){
  val homeRead=homeReadContext()
  fun current()=pageAccess.current(p)&&homeRead?.current?.invoke()!=false
  if(waitForTurn)reads.lock() else if(!reads.tryLock())return
  try {
   homeRead?.check()
   enter(p);check(pageAccess.value.screen==Screen.HOME)
   val expected=homeRead?.date?:today()
   if(home.value.date.isNotBlank()&&home.value.date!=expected)home.value=MoodView()
   try {
    localOptions(p,::current)
    homeRead?.check();checkPage(p)
    if(home.value.date.isBlank()){
     val cached=data.readPageCache(p.scope,cacheKey(p))?.let{runCatching{readView(JSONObject(it))}.getOrNull()}
     homeRead?.check();checkPage(p)
     if(cached!=null&&serverOptions==null){serverOptions=cached.options;selectorOptions.value=cached.options}
     if(cached?.date==expected&&expected==today())home.value=cached.copy(phase="STALE")
    }
    if(home.value.date.isBlank())home.value=home.value.copy(phase="LOADING")
    val (status,j)=privateReads.get(p,"/api/v2/daily-moods").let{it.status to it.body}
    homeRead?.check();if(!current())return
    if(status==200){
     check(readView(j).let{it.date==expected&&it.today==expected&&expected==today()})
     check(data.writePageCache(p.scope,cacheKey(p),j.toString(),current={current()&&expected==today()}))
     homeRead?.check();checkPage(p);acceptRead(p,j,true,true)
    }else if(status in missingPrivateRead){
     data.writePageCache(p.scope,cacheKey(p),"{}",current=::current)
     if(current())home.value=MoodView(phase="FAILED")
    }else home.value=home.value.copy(phase=if(home.value.date.isBlank())"FAILED"else"STALE")
   }catch(e:CancellationException){throw e}catch(e:Exception){
    if(homeRead?.failure==null)homeRead?.failure=readFailureKind(e)
    if(current())home.value=home.value.copy(phase=if(home.value.date.isBlank())"FAILED"else"STALE")
   }
  }finally{reads.unlock()}
  // A save may own the form mutex and request a new read, so do not nest the two locks here.
  if(current()&&homeSelector.value)prepareHomeSelector(p,homeSelectorRequest,::current)
 }
 suspend fun openHomeSelector(p:PageStamp){
  enter(p);check(pageAccess.value.screen==Screen.HOME&&p.scope.accountKey in listOf("peng","ping"))
  val request=++homeSelectorRequest
  if(!homeSelector.value&&state.value.phase in listOf("SAVED","DELETED"))state.value=MoodForm()
  if(home.value.date.isNotBlank()&&home.value.date!=today())home.value=MoodView()
  homeSelector.value=true
  localOptions(p){pageAccess.current(p)}
  prepareHomeSelector(p,request){pageAccess.current(p)}
  if(!pageAccess.current(p)||!homeSelector.value||request!=homeSelectorRequest)return
  if(home.value.phase!="READY"||home.value.date!=today())refreshHome(p,waitForTurn=false)
 }
 private suspend fun prepareHomeSelector(p:PageStamp,request:Long,current:()->Boolean)=mutex.withLock {
  fun visible()=current()&&homeSelector.value&&request==homeSelectorRequest
  if(!visible())return@withLock
  val forms=all(p)
  if(!visible())return@withLock
  localDrafts.value=forms.keys().asSequence().map{forms.getJSONObject(it)}.toList()
  val f=state.value
  val v=home.value
  if(f.date.isNotBlank()){
   if(f.date!=today()&&f.frozen==null&&f.phase=="EDIT")
    state.value=f.copy(phase="DAY_CHANGED",message="已跨日：${f.date} 的本机选择保留，请打开今天记录")
  }else if(v.phase=="READY"&&v.date==v.today&&v.date==today()){
   openLocked(p,p.scope.accountKey,forms)
  }
 }
 suspend fun openTodayHomeSelector(p:PageStamp){
  closeHomeSelector(p);checkPage(p)
  if(!homeSelector.value){state.value=MoodForm();openHomeSelector(p)}
 }
 suspend fun closeHomeSelector(p:PageStamp){
  checkPage(p)
  val request=++homeSelectorRequest
  flushPending(p);checkPage(p)
  if(request==homeSelectorRequest){
   homeSelector.value=false
   if(state.value.phase=="EDIT"&&state.value.message.isBlank())state.value=MoodForm()
  }
  cancelLeaving(p)
 }
 suspend fun resume(p:PageStamp){
  if(pageAccess.value.screen==Screen.HOME){refreshHome(p);return}
  mutex.withLock{enter(p);check(pageAccess.value.screen==Screen.MOODS);val date=view.value.date.takeIf{it.isNotBlank()}
   try{val(status,j)=read(p,date);if(status==200){check(date==null||j.getString("date")==date);acceptRead(p,j,false,true)}else{view.value=view.value.copy(phase=if(view.value.date.isBlank())"FAILED"else"STALE");unauthorized(p,status,j)}}catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))view.value=view.value.copy(phase=if(view.value.date.isBlank())"FAILED"else"STALE")}
  }
 }
 suspend fun load(p:PageStamp,date:String?=null)=mutex.withLock {
  enter(p);check(pageAccess.value.screen==Screen.MOODS)
  val requested=date?.let(::checkedMoodDate)
  val role=if(p.scope.accountKey=="admin")state.value.role.takeIf{it in listOf("peng","ping") }?:"peng" else p.scope.accountKey
  state.value=MoodForm()
  view.value=view.value.copy(phase=if(view.value.date==requested)"STALE"else"LOADING")
  val forms=all(p);checkPage(p);localDrafts.value=forms.keys().asSequence().map{forms.getJSONObject(it)}.toList()
  if(requested!=null&&pageAccess.value.filter!="history")forms.optJSONObject("${requested}_$role")?.let{state.value=restored(decode(it))}
  try{val(status,j)=read(p,requested);if(status!=200){view.value=view.value.copy(phase=if(view.value.date.isBlank())"FAILED"else"STALE");unauthorized(p,status,j)}else{check(requested==null||j.getString("date")==requested);acceptRead(p,j,false,false)}}catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))view.value=view.value.copy(phase=if(view.value.date.isBlank())"FAILED"else"STALE")}
  if(pageAccess.current(p))pageAccess.value=pageAccess.value.copy(phase="READY")
 }
 private suspend fun openLocked(p:PageStamp,role:String,forms:JSONObject?=null){
  checkPage(p);val v=activeView();check(v.phase=="READY"&&role in listOf("peng","ping")&&(p.scope.accountKey=="admin"||role==p.scope.accountKey))
  val cached=(forms?:all(p)).optJSONObject("${v.date}_$role")?.let(::decode);checkPage(p)
  val row=v.rows.singleOrNull{it.getString("role")==role};val slot=v.slots.single{it.getString("role")==role}
  var f=cached?.let(::restored)?:MoodForm(date=v.date,role=role,moodKey=row?.optString("moodKey").orEmpty(),id=if(slot.isNull("id"))null else slot.getString("id"),revision=if(slot.isNull("revision"))null else slot.getLong("revision"),remote=row?:JSONObject(slot.toString()))
  if(pageAccess.value.filter=="history")f=f.copy(phase="READ_ONLY",message="")
  else if(p.scope.accountKey!="admin"&&f.date!=v.today&&f.frozen==null&&f.phase in listOf("EDIT","DAY_CHANGED","READ_ONLY")){
   f=if(cached?.moodKey?.isNotBlank()==true)f.copy(phase="DAY_CHANGED",message="${f.date} 的本机选择仍保留；只能记录今天，不会自动改存今天")else f.copy(phase="READ_ONLY",message="")
  }
  state.value=f
 }
 suspend fun selectRole(p:PageStamp,role:String){flushPending(p);mutex.withLock{openLocked(p,role)}}
 suspend fun selectDate(p:PageStamp,date:String){flushPending(p);load(p,date)}
 suspend fun openDraft(p:PageStamp,date:String,role:String,openPage:suspend (String)->PageStamp){
  checkPage(p);check(p.scope.accountKey=="admin"||role==p.scope.accountKey)
  if(pageAccess.value.screen==Screen.HOME||pageAccess.value.filter=="history"){val next=openPage(checkedMoodDate(date));mutex.withLock{openDraftLocked(next,date,role)}}
  else{flushPending(p);load(p,date);mutex.withLock{openDraftLocked(p,date,role)}}
 }
 private suspend fun openDraftLocked(p:PageStamp,date:String,role:String){checkPage(p);if(view.value.phase=="READY")openLocked(p,role)else{val cached=all(p).optJSONObject("${checkedMoodDate(date)}_$role")?.let(::decode);checkPage(p);if(cached!=null)state.value=restored(cached)}}
 fun canEdit(p:PageStamp,f:MoodForm):Boolean {
  val v=activeView()
  return pageAccess.current(p)&&owns(p)&&pageAccess.value.screen in listOf(Screen.HOME,Screen.MOODS)&&pageAccess.value.filter!="history"&&v.phase=="READY"&&v.date==f.date&&f.phase=="EDIT"&&f.frozen==null&&!f.leaving&&
   (pageAccess.value.screen!=Screen.HOME||homeSelector.value&&v.date==today())&&
   if(p.scope.accountKey=="admin")pageAccess.value.screen==Screen.MOODS&&f.role in listOf("peng","ping")&&f.date<=v.today else f.role==p.scope.accountKey&&f.date==v.today&&(f.revision==null||f.remote?.isNull("deletedAt")!=false)
 }
 fun editVisible(p:PageStamp,moodKey:String):Long? {
  val f=state.value;if(!canEdit(p,f)||activeView().options.none{it.getString("moodKey")==moodKey})return null
  state.value=f.copy(moodKey=moodKey,pending=true,message="正在暂存本机…");return ++sequence
 }
 suspend fun persistEdit(p:PageStamp,ticket:Long)=mutex.withLock {
  checkPage(p);if(sequence!=ticket)return@withLock;val shown=state.value;MoodFormRuntimeProbe.persist(p);checkPage(p);save(p,shown.copy(pending=false),false)
  if(sequence==ticket)state.value=state.value.copy(pending=false,message="已暂存本机，尚未同步")
 }
 suspend fun flushPending(p:PageStamp){checkPage(p);state.value=state.value.copy(leaving=true);try{mutex.withLock{checkPage(p);if(state.value.pending){val f=state.value;save(p,f.copy(pending=false),false);state.value=state.value.copy(pending=false)}}}catch(e:Exception){cancelLeaving(p);throw e}}
 fun cancelLeaving(p:PageStamp){if(pageAccess.current(p))state.value=state.value.copy(leaving=false)}
 private fun original(p:PageStamp,f:MoodForm,shown:String):String {
  check(f.phase=="REVIEW_REQUIRED"&&f.frozen==shown){"ORIGINAL_OPERATION_CHANGED"};return boundOriginal(p,f,shown)
 }
 private fun boundOriginal(p:PageStamp,f:MoodForm,shown:String):String {
  val op=originalOperation(p,shown,f.revision);val payload=JSONObject(shown).getJSONObject("payload")
  check(f.method in listOf("PUT","DELETE")&&(p.scope.accountKey=="admin"||f.role==p.scope.accountKey&&f.method=="PUT")){"MOOD_ORIGINAL_ACTOR_CHANGED"}
  check(payload.getString("date")==f.date&&(if(payload.has("role"))payload.getString("role")==f.role else p.scope.accountKey==f.role)){"MOOD_ORIGINAL_BINDING_CHANGED"};return op
 }
 suspend fun reopenRefused(p:PageStamp,displayedFrozen:String){
  val op=mutex.withLock{checkPage(p);check(pageAccess.value.filter!="history");original(p,state.value,displayedFrozen)}
  try{val a=data.pageSession(p.scope);val r=data.api.call("GET","/api/v1/operations/$op",a.token);applyOriginalReceipt(p,displayedFrozen,r.status,r.body)}
  catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p))applyOriginalReceipt(p,displayedFrozen,0,JSONObject())}
 }
 private suspend fun acknowledge(p:PageStamp,f:MoodForm,result:JSONObject,message:String){
  val acknowledged=f.copy(id=result.getString("id"),revision=result.getLong("revision"),frozen=null,
   phase=if(f.method=="DELETE")"DELETED"else"SAVED",message=message)
  save(p,acknowledged,publish=false)
  if(pageAccess.value.screen==Screen.HOME&&f.role==p.scope.accountKey){
   homeSelectorRequest++
   homeSelector.value=false
  }
  state.value=acknowledged
  stale()
 }
 internal suspend fun applyOriginalReceipt(p:PageStamp,shown:String,status:Int,body:JSONObject):Unit=mutex.withLock {
  checkPage(p);val f=state.value;original(p,f,shown)
  when(originalReceiptDecision(status,body,"daily_mood",f.id,(f.revision?:0)+1)){
   "ACK"->acknowledge(p,f,body.getJSONObject("result"),"已核对原操作保存成功；请刷新查看共享记录")
   "ABSENT"->save(p,f.copy(frozen=null,method="PUT",phase="EDIT",message="已核对原操作没有回执；原日期与选择保留，可以继续修改或删除本机暂存"))
   else->{save(p,f.copy(message="暂时无法确认原操作结果；原日期、选择和原请求保留，请再次核对"));if(status==401)data.applyUnauthorized(CapturedResponse(p.scope,401,body))}
  };Unit
 }
 suspend fun refresh(p:PageStamp){flushPending(p);load(p,view.value.date.takeIf{it.isNotBlank()})}
 suspend fun today(p:PageStamp){flushPending(p);load(p,null)}
 suspend fun submit(p:PageStamp,delete:Boolean=false)=mutex.withLock {
  checkPage(p);check(owns(p)&&pageAccess.value.filter!="history"&&pageAccess.value.screen in listOf(Screen.HOME,Screen.MOODS));var f=state.value;check(!f.pending&&!f.leaving)
  if(f.frozen==null){
   check(if(delete)p.scope.accountKey=="admin"&&pageAccess.value.screen==Screen.MOODS&&f.remote?.optBoolean("canDelete")==true&&f.phase=="EDIT" else canEdit(p,f)&&activeView().options.any{it.getString("moodKey")==f.moodKey})
   val payload=JSONObject().put("date",f.date)
   if(delete)payload.put("role",f.role).put("confirm","这个操作无法撤销。")else{payload.put("moodKey",f.moodKey);if(p.scope.accountKey=="admin")payload.put("role",f.role)}
   val envelope=JSONObject().put("operationId",UUID.randomUUID().toString()).put("deviceId",p.scope.deviceId).put("datasetEpoch",p.scope.datasetEpoch).put("expectedRevision",f.revision?:JSONObject.NULL).put("payload",payload).toString()
   // Option clicks do not take this mutex. Freeze visible input before the durable write suspends.
   state.value=f.copy(leaving=true)
   f=f.copy(frozen=envelope,method=if(delete)"DELETE"else"PUT",phase="PENDING")
   try{save(p,f,publish=false)}catch(e:Exception){cancelLeaving(p);throw e}
  }
  check(f.phase=="PENDING"){"MOOD_ORIGINAL_REQUIRES_REVIEW"};boundOriginal(p,f,checkNotNull(f.frozen));state.value=f.copy(phase="SENDING",message="正在同步原操作…")
  try{val a=data.pageSession(p.scope);val r=data.api.call(f.method,"/api/v2/daily-moods",a.token,f.frozen,draftSubmission=data.preparePrivateFormSubmission(p.scope,key(p),formKey(f)));checkPage(p)
   when(r.status){
    200->{
     check(originalReceiptDecision(r.status,r.body,"daily_mood",f.id,(f.revision?:0)+1)=="ACK"){"MOOD_RECEIPT_MISMATCH"}
     acknowledge(p,f,r.body.getJSONObject("result"),if(f.method=="DELETE")"已删除这一天的心情"else"已同步到双方这一天的心情")
     val homeRead=pageAccess.value.screen==Screen.HOME
     suspend fun reload(){val(status,j)=read(p,if(homeRead)null else f.date)
      if(status==200){check(homeRead||j.getString("date")==f.date);acceptRead(p,j,homeRead,true)
       if(homeRead)check(data.writePageCache(p.scope,cacheKey(p),j.toString(),current={pageAccess.current(p)}))
      }else{stale();unauthorized(p,status,j)}
     }
     if(homeRead)reads.withLock{reload()}else reload()
    }
    401->{save(p,f.copy(phase="AUTH_REQUIRED",message="请重新登录；原日期、选择和原请求保留"));unauthorized(p,r.status,r.body)}
    409->{val code=r.body.optString("code");save(p,f.copy(phase=when(code){"DAY_CHANGED"->"DAY_CHANGED";"REVISION_CONFLICT","DAILY_MOOD_DELETED"->"CONFLICT";else->"IDENTITY_CHANGED"},remote=null,message=when(code){"DAY_CHANGED"->"已跨日：原日期、选择和原请求保留，不会改投今天";"REVISION_CONFLICT","DAILY_MOOD_DELETED"->"远端版本已变化，请核对这一天双方记录后明确处理";else->"账号或资料空间变化；原请求保留，不会改投"}))}
    403,412->save(p,f.copy(phase=if(r.status==403)"FORBIDDEN"else"IDENTITY_CHANGED",message="身份或资料空间已变化；原日期、选择和原请求保留"))
    400,404->save(p,f.copy(phase="REVIEW_REQUIRED",message="服务未接受原操作；原请求保留，请核对日期与权限"))
    else->save(p,f.copy(phase="PENDING",message="同步未确认，保留原请求；请明确重试"))
   }
  }catch(e:CancellationException){throw e}catch(_:Exception){if(pageAccess.current(p)&&state.value.phase=="SENDING")save(p,f.copy(phase="PENDING",message="同步未确认，保留原日期和原请求；请明确重试"))}
 }
 suspend fun fetchConflict(p:PageStamp):JSONObject?=mutex.withLock {
  checkPage(p);val f=state.value;check(f.phase=="CONFLICT");val(status,j)=read(p,f.date)
  if(status!=200){unauthorized(p,status,j);return@withLock null}
  val v=readView(j);val row=v.rows.singleOrNull{it.getString("role")==f.role};val slot=v.slots.single{it.getString("role")==f.role}
  val captured=JSONObject().put("row",row?:JSONObject.NULL).put("slot",slot).put("today",v.today);save(p,f.copy(remote=captured));captured
 }
 suspend fun review(p:PageStamp,displayed:JSONObject)=mutex.withLock {
  checkPage(p);check(pageAccess.value.filter!="history");val f=state.value;check(f.phase=="CONFLICT"&&f.remote?.toString()==displayed.toString());val(status,j)=read(p,f.date);if(status!=200){unauthorized(p,status,j);return@withLock}
  val v=readView(j);val row=v.rows.singleOrNull{it.getString("role")==f.role};val slot=v.slots.single{it.getString("role")==f.role};val captured=JSONObject().put("row",row?:JSONObject.NULL).put("slot",slot).put("today",v.today)
  if(captured.toString()!=displayed.toString()){save(p,f.copy(remote=captured,message="远端再次变化，请重新打开核对"));return@withLock}
  check(if(p.scope.accountKey=="admin")f.date<=v.today||(f.method=="DELETE"&&row?.optBoolean("canDelete")==true) else f.date==v.today&&f.role==p.scope.accountKey&&slot.isNull("deletedAt"))
  view.value=v;save(p,f.copy(id=if(slot.isNull("id"))null else slot.getString("id"),revision=if(slot.isNull("revision"))null else slot.getLong("revision"),frozen=null,method="PUT",phase="EDIT",remote=row?:slot,message="已核对所见版本；请再次明确保存或删除"))
 }
}
