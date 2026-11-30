package cn.heartdiary.m1.lab.auth

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import kotlin.math.abs

enum class AppLockPhase { LOADING,FIRST_SETUP,SKIPPED,LOCKED,UNLOCKED,RECOVERY_REQUIRED }
enum class AppLockMethod { PIN,PATTERN }
enum class AppLockDelay(val millis:Long) {
 IMMEDIATE(0),ONE_MINUTE(60_000),FIVE_MINUTES(300_000),FIFTEEN_MINUTES(900_000);

 companion object {
  internal fun read(policy:JSONObject)=if(policy.has("autoLockDelay"))valueOf(policy.getString("autoLockDelay"))else FIVE_MINUTES
 }
}

internal class AppLockGrace {
 private var leftAt:Long?=null
 fun leave(now:Long) { if(leftAt==null)leftAt=now }
 fun clear() { leftAt=null }
 fun returnWithin(now:Long,delay:AppLockDelay):Boolean {
  val left=leftAt
  clear()
  return left!=null&&now>=left&&now-left<delay.millis
 }
}

data class AppLockState(
 val phase:AppLockPhase=AppLockPhase.LOADING,val method:AppLockMethod?=null,
 val failures:Int=0,val retryAfterMillis:Long=0,val generation:Long=0,
 val working:Boolean=false,val message:String="",val autoLockDelay:AppLockDelay=AppLockDelay.FIVE_MINUTES
){val allowsContent get()=phase==AppLockPhase.SKIPPED||phase==AppLockPhase.UNLOCKED}

/** Android-style 3x3 paths add an unvisited midpoint when crossing a whole row/column/diagonal. */
internal fun appLockPatternAppend(nodes:List<Int>,next:Int):List<Int> {
 require(next in 0..8&&nodes.all{it in 0..8}&&nodes.distinct().size==nodes.size)
 if(next in nodes)return nodes
 val result=nodes.toMutableList();val previous=nodes.lastOrNull()
 if(previous!=null){
  val dr=next/3-previous/3;val dc=next%3-previous%3
  if((abs(dr)==2||abs(dc)==2)&&dr%2==0&&dc%2==0){
   val middle=(previous/3+dr/2)*3+previous%3+dc/2
   if(middle !in result)result.add(middle)
  }
 }
 result.add(next);return result
}

/**
 * Installation-local privacy gate, independent of account/session/content keys.
 * The retained Keystore key is also a marker: deleting just the encrypted policy fails closed.
 * This protects the app UI, not a rooted process or an offline copy of the entire app database.
 */
class AppLockStore(context:Context) {
 companion object {
  private val policyMutexes=ConcurrentHashMap<String,Mutex>()
  @Volatile private var instance:AppLockStore?=null
  internal fun get(context:Context)=instance?:synchronized(this){
   instance?:AppLockStore(context.applicationContext).also{instance=it}
  }
 }
 private val context=context.applicationContext
 private val file=AtomicFile(File(this.context.noBackupFilesDir,"app-lock/policy-v1.bin"))
 private val alias="m1-app-lock-v1-"+MessageDigest.getInstance("SHA-256").digest(this.context.noBackupFilesDir.canonicalPath.toByteArray()).take(12).joinToString(""){"%02x".format(it.toInt() and 255)}
 private val aad="${this.context.packageName}|$alias|policy-v1".toByteArray(Charsets.UTF_8)
 private val mutex=policyMutexes.getOrPut(file.baseFile.canonicalPath){Mutex()};private val epoch=AtomicLong(0);private val stateGuard=Any()
 private var recoveryInFlight=false
 private val grace=AppLockGrace()
 @Volatile private var openEpoch:Long?=null
 private val mutable=MutableStateFlow(AppLockState())
 val state:StateFlow<AppLockState> = mutable.asStateFlow()
 private val rounds=600_000

 private data class Clock(val wall:Long,val elapsed:Long,val boot:Int)
 private data class Policy(val mode:String="UNDECIDED",val salt:ByteArray=byteArrayOf(),val verifier:ByteArray=byteArrayOf(),val failures:Int=0,val delay:Long=0,val wall:Long=0,val elapsed:Long=0,val boot:Int=-1,val autoLockDelay:AppLockDelay=AppLockDelay.FIVE_MINUTES){
  val method get()=when(mode){"PIN"->AppLockMethod.PIN;"PATTERN"->AppLockMethod.PATTERN;else->null}
 }
 private fun clock()=Clock(System.currentTimeMillis(),SystemClock.elapsedRealtime(),try{Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT,-1)}catch(_:Exception){-1})
 private fun keyStore()=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
 private fun key(create:Boolean):SecretKey {
  val store=keyStore()
  if(!store.containsAlias(alias)){
   check(create){"APP_LOCK_KEY_UNAVAILABLE"}
   KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
    init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());generateKey()
   }
  }
  return checkNotNull(store.getKey(alias,null) as? SecretKey){"APP_LOCK_KEY_UNAVAILABLE"}
 }
 private fun encode(p:Policy)=JSONObject().put("version",1).put("mode",p.mode).put("iterations",rounds)
  .put("salt",Base64.encodeToString(p.salt,Base64.NO_WRAP)).put("verifier",Base64.encodeToString(p.verifier,Base64.NO_WRAP))
  .put("failures",p.failures).put("delay",p.delay).put("wall",p.wall).put("elapsed",p.elapsed).put("boot",p.boot)
  .put("autoLockDelay",p.autoLockDelay.name).toString().toByteArray(Charsets.UTF_8)
 private fun decode(bytes:ByteArray):Policy {
  val j=JSONObject(bytes.toString(Charsets.UTF_8));check(j.getInt("version")==1&&j.getInt("iterations")==rounds)
  val p=Policy(j.getString("mode"),Base64.decode(j.getString("salt"),Base64.NO_WRAP),Base64.decode(j.getString("verifier"),Base64.NO_WRAP),j.getInt("failures"),j.getLong("delay"),j.getLong("wall"),j.getLong("elapsed"),j.getInt("boot"),AppLockDelay.read(j))
  check(p.mode in listOf("UNDECIDED","SKIPPED","PIN","PATTERN")&&p.failures in 0..1_000_000&&p.delay in 0..1_800_000&&p.wall>=0&&p.elapsed>=0)
  check(if(p.method!=null)p.salt.size==32&&p.verifier.size==32 else p.salt.isEmpty()&&p.verifier.isEmpty()&&p.failures==0&&p.delay==0L)
  return p
 }
 private fun read():Policy? {
  val exists=file.baseFile.exists()||File(file.baseFile.path+".bak").exists()
  if(!exists){check(!keyStore().containsAlias(alias)){"APP_LOCK_POLICY_MISSING"};return null}
  val bytes=file.openRead().use{input->
   val output=java.io.ByteArrayOutputStream();val buffer=ByteArray(1024)
   while(true){val count=input.read(buffer);if(count<0)break;check(output.size()+count<=8192);output.write(buffer,0,count)}
   output.toByteArray().also{check(it.size>=30)}
  }
  check(bytes[0]==1.toByte())
  val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(false),GCMParameterSpec(128,bytes.copyOfRange(1,13)));cipher.updateAAD(aad)
  val plain=cipher.doFinal(bytes.copyOfRange(13,bytes.size))
  return try{decode(plain)}finally{plain.fill(0)}
 }
 private fun write(p:Policy){
  check(file.baseFile.parentFile!!.let{it.isDirectory||it.mkdirs()})
  val plain=encode(p)
  val bytes=try{val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key(true));cipher.updateAAD(aad);byteArrayOf(1)+cipher.iv+cipher.doFinal(plain)}finally{plain.fill(0)}
  val output=file.startWrite()
  try{output.write(bytes);file.finishWrite(output)}catch(e:Exception){file.failWrite(output);throw e}
 }
 private fun remaining(p:Policy,now:Clock)=(p.delay-(now.elapsed-p.elapsed).coerceAtLeast(0)).coerceAtLeast(0)
 private fun normalized(p:Policy,now:Clock):Policy {
  if(p.delay==0L)return p
  val sameBoot=if(now.boot>=0&&p.boot>=0)now.boot==p.boot else now.elapsed>=p.elapsed&&abs((now.wall-p.wall)-(now.elapsed-p.elapsed))<300_000
  // With no trusted time while powered off, conservatively restart an outstanding cooldown.
  if(!sameBoot)return p.copy(wall=now.wall,elapsed=now.elapsed,boot=now.boot).also(::write)
  if(remaining(p,now)==0L)return p.copy(delay=0).also(::write)
  return p
 }
 private fun publish(p:Policy?,message:String=""){synchronized(stateGuard){
  val current=epoch.get();val phase=when(p?.mode){null,"UNDECIDED"->AppLockPhase.FIRST_SETUP;"SKIPPED"->AppLockPhase.SKIPPED;else->if(openEpoch==current)AppLockPhase.UNLOCKED else AppLockPhase.LOCKED}
  mutable.value=AppLockState(phase,p?.method,p?.failures?:0,if(p==null)0 else remaining(p,clock()),current,working=recoveryInFlight,message=message,autoLockDelay=p?.autoLockDelay?:AppLockDelay.FIVE_MINUTES)
 }}
 private fun status(working:Boolean,message:String){synchronized(stateGuard){mutable.value=mutable.value.copy(working=working,message=message)}}
 private fun failedClosed(){synchronized(stateGuard){grace.clear();openEpoch=null;mutable.value=AppLockState(AppLockPhase.RECOVERY_REQUIRED,generation=epoch.get(),message="无法读取应用锁。请让管理员授权重置，再验证授权。")}}
 private suspend fun operation(body:()->Boolean):Boolean=withContext(Dispatchers.IO){mutex.withLock{try{body()}catch(e:CancellationException){throw e}catch(_:Exception){failedClosed();false}}}
 fun hasPolicy():Boolean=try{file.baseFile.exists()||File(file.baseFile.path+".bak").exists()||keyStore().containsAlias(alias)}catch(_:Exception){true}
 suspend fun refresh(){operation{val now=clock();publish(read()?.let{normalized(it,now)});true}}

 internal fun leaveForeground(now:Long=SystemClock.elapsedRealtime())=synchronized(stateGuard){
  val policy=mutable.value
  if(policy.allowsContent&&policy.autoLockDelay!=AppLockDelay.IMMEDIATE&&!policy.working)grace.leave(now)
  else lock()
 }

 internal fun enterForeground(now:Long=SystemClock.elapsedRealtime()):Boolean=synchronized(stateGuard){
  val warm=grace.returnWithin(now,mutable.value.autoLockDelay)
  if(!warm&&mutable.value.phase==AppLockPhase.UNLOCKED)lock()
  warm&&mutable.value.allowsContent
 }

 /** Invalidate the open gate and any in-flight credential work. */
 fun lock(){synchronized(stateGuard){grace.clear();val current=epoch.incrementAndGet();openEpoch=null;mutable.value=mutable.value.let{it.copy(phase=if(it.phase==AppLockPhase.UNLOCKED)AppLockPhase.LOCKED else it.phase,generation=current,working=false)}}}

 private fun valid(method:AppLockMethod,secret:CharArray):Boolean=when(method){
  AppLockMethod.PIN->secret.size==6&&secret.all{it in '0'..'9'}
  AppLockMethod.PATTERN->{
   if(secret.size !in 4..9||secret.any{it !in '0'..'8'}||secret.distinct().size!=secret.size)false
   else{var nodes=emptyList<Int>();for(c in secret)nodes=appLockPatternAppend(nodes,c-'0');nodes==secret.map{it-'0'}}
  }
 }
 private fun derive(secret:CharArray,salt:ByteArray):ByteArray {
  val spec=PBEKeySpec(secret,salt,rounds,256)
  return try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
 }
 private fun delayFor(failures:Int):Long=when{failures<5->0;failures==5->30_000;failures==6->60_000;failures==7->120_000;failures==8->300_000;failures==9->600_000;else->1_800_000}

 /** The supplied secret is consumed and wiped, including cancellation and failure paths. */
 suspend fun configure(method:AppLockMethod,secret:CharArray,autoLockDelay:AppLockDelay?=null):Boolean {
  val started=epoch.get()
  return try{operation{
   val old=read();if(old?.method!=null&&openEpoch!=epoch.get()){publish(old,"请先解锁，再修改应用锁");return@operation false}
   if(!valid(method,secret)){publish(old,if(method==AppLockMethod.PIN)"请输入六位数字密码"else"请连接至少四个不同的点");return@operation false}
   status(true,"正在保存应用锁…")
   val salt=ByteArray(32).also{SecureRandom().nextBytes(it)};val policy=Policy(method.name,salt,derive(secret,salt),autoLockDelay=autoLockDelay?:old?.autoLockDelay?:AppLockDelay.FIVE_MINUTES)
   write(policy);synchronized(stateGuard){if(epoch.get()==started)openEpoch=started}
   publish(policy,if(epoch.get()==started)"应用锁已启用"else"应用锁已启用，请解锁后继续")
   mutable.value.phase==AppLockPhase.UNLOCKED
  }}finally{secret.fill('\u0000')}
 }

 internal suspend fun setAutoLockDelay(delay:AppLockDelay):Boolean=operation {
  val old=read()?:return@operation false
  synchronized(stateGuard){
   if(old.method==null||openEpoch!=epoch.get())return@operation false
   val next=old.copy(autoLockDelay=delay)
   write(next);publish(next);true
  }
 }

 suspend fun skipInitialSetup():Boolean=operation{
  val p=read();if(p!=null&&p.mode!="UNDECIDED"){publish(p);return@operation false}
  write(Policy("SKIPPED"));publish(Policy("SKIPPED"));true
 }
 suspend fun disable():Boolean=operation{
  val p=read();if(p?.method==null||openEpoch!=epoch.get()){publish(p,"请先解锁，再关闭应用锁");return@operation false}
  synchronized(stateGuard){
   if(openEpoch!=epoch.get())return@operation false
   write(Policy("SKIPPED"));openEpoch=null;publish(Policy("SKIPPED"),"应用锁已关闭");true
  }
 }

  /** Verify the current secret for an already-unlocked foreground session without locking the whole app. */
  suspend fun verifyCurrent(secret:CharArray):Boolean {
   val started=epoch.get()
   return try{operation{
    val now=clock();val p=read()?.let{normalized(it,now)}
    if(p?.method==null){publish(p);return@operation false}
    if(openEpoch!=epoch.get()){publish(p,"请先解锁应用");return@operation false}
    if(remaining(p,now)>0){publish(p);return@operation false}
    status(true,"正在验证…")
    val attempts=(p.failures+1).coerceAtMost(1_000_000)
    val attempted=p.copy(failures=attempts,delay=delayFor(attempts),wall=now.wall,elapsed=now.elapsed,boot=now.boot)
    write(attempted)
    val candidate=derive(if(secret.size in 1..9)secret else charArrayOf('\u0000'),p.salt)
    val correct=try{MessageDigest.isEqual(candidate,p.verifier)&&valid(checkNotNull(p.method),secret)}finally{candidate.fill(0)}
    if(correct){
     val cleared=p.copy(failures=0,delay=0,wall=0,elapsed=0,boot=-1);write(cleared)
     publish(cleared,"")
     epoch.get()==started&&openEpoch==started
    }else{publish(attempted,if(attempted.delay>0)""else if(p.method==AppLockMethod.PIN)"密码不正确，请重试"else"图案不正确，请重试");false}
   }}finally{secret.fill('\u0000')}
  }

  suspend fun unlock(secret:CharArray):Boolean {
  val started=epoch.get()
  return try{operation{
   val now=clock();val p=read()?.let{normalized(it,now)}
   if(p?.method==null){publish(p);return@operation false}
   if(remaining(p,now)>0){publish(p);return@operation false}
   status(true,"正在验证…")
   val attempts=(p.failures+1).coerceAtMost(1_000_000)
   val attempted=p.copy(failures=attempts,delay=delayFor(attempts),wall=now.wall,elapsed=now.elapsed,boot=now.boot)
   // Commit the attempt before deriving/verifying, so killing the process cannot restore an attempt.
   write(attempted)
   val candidate=derive(if(secret.size in 1..9)secret else charArrayOf('\u0000'),p.salt)
   val correct=try{MessageDigest.isEqual(candidate,p.verifier)&&valid(checkNotNull(p.method),secret)}finally{candidate.fill(0)}
   if(correct){
    val cleared=p.copy(failures=0,delay=0,wall=0,elapsed=0,boot=-1);write(cleared)
    if(epoch.get()==started)openEpoch=started
    publish(cleared,if(epoch.get()==started)""else"应用已锁定，请重新解锁")
    mutable.value.phase==AppLockPhase.UNLOCKED
   }else{publish(attempted,if(attempted.delay>0)""else if(p.method==AppLockMethod.PIN)"数字密码不正确，请重试。"else"图案不正确，请重试。");false}
  }}finally{secret.fill('\u0000')}
 }

 /** authorize must verify the server-signed lock-reset purpose for this installation. No local flag resets it. */
 suspend fun recover(authorize:suspend()->Boolean):Boolean {
  val started=epoch.get()
  val ready=operation{if(recoveryInFlight)return@operation false;recoveryInFlight=true;status(true,"正在验证重置授权…");true}
  if(!ready)return false
  return try{
   val authorized=try{authorize()}catch(e:CancellationException){throw e}catch(_:Exception){false}
   operation{
    if(!authorized||epoch.get()!=started){status(false,if(authorized)"应用已重新锁定，请再次验证重置授权。"else"暂时无法验证重置授权。请联系管理员核对授权后再试。");return@operation false}
    write(Policy());openEpoch=null;publish(Policy(),"应用锁已重置，请重新设置。");true
   }
  }finally{withContext(NonCancellable){operation{recoveryInFlight=false;status(false,mutable.value.message);true}}}
 }
}
