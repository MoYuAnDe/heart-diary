package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import java.net.InetAddress
import org.junit.Assert.*
/** A dedicated AVD may need a synthetic TLS relay. Pin only its test-process DNS cache
 * to its ADB reverse into an opaque TLS relay; HTTPS still verifies the original hostname/cert.
 * No proxy, hosts file, API setting, or production code is changed. */
internal object Clarity1036Network {
 fun evictTestConnections(){
  val t=Class.forName("com.android.okhttp.ConfigAwareConnectionPool");val owner=t.getDeclaredMethod("getInstance").invoke(null);val pool=t.getDeclaredMethod("get").invoke(owner)
  pool.javaClass.getMethod("evictAll").invoke(pool)
 }
 fun afterActivity(s:androidx.test.core.app.ActivityScenario<MainActivity>){
  D14UiFixture.waitUntil("real Activity route created",60){var has=false;s.onActivity{has=it.navigator!=null};has}
  // Activity network initialization invalidates the Java address cache. Re-pin only
  // after that event, then use the ordinary visible retry when initial reading failed.
  Thread.sleep(1800);prepare()
  var r:cn.heartdiary.m1.lab.ui.DiaryScreenModel?=null
  D14UiFixture.waitUntil("real Activity initial reading resolved",180){s.onActivity{r=it.navigator};r?.state?.value?.let{v->v.phase!="LOADING"&&v.stamp?.let{r!!.current(it)}==true}==true}
  if(r!!.state.value.phase!="READY"){
   prepare();FunctionalUi.textButton("重试读取")
   D14UiFixture.waitUntil("ordinary retry content ready",180){r!!.state.value.phase=="READY"&&r!!.state.value.stamp?.let{r!!.current(it)}==true}
  }
 }
 fun prepare(unreachable:Boolean=false){
  val origin=java.net.URI(BuildConfig.API_BASE)
  require(origin.scheme=="https"){"This fixture requires an explicitly configured HTTPS test server"}
  val host=requireNotNull(origin.host)
  val type=Class.forName("java.net.Inet6AddressImpl")
  val field=type.getDeclaredField("addressCache").apply{isAccessible=true}
  val cache=field.get(null)!!
  val address=InetAddress.getByAddress(host,if(unreachable)byteArrayOf(192.toByte(),0,2,1)else byteArrayOf(127,0,0,1))
  cache.javaClass.getDeclaredMethod("put",String::class.java,Int::class.javaPrimitiveType,Array<InetAddress>::class.java).apply{isAccessible=true}.invoke(cache,host,0,arrayOf(address))
  // A normal cache entry expires quickly; extend this single test-only host entry.
  val map=cache.javaClass.getDeclaredField("cache").apply{isAccessible=true}.get(cache)!!
  val snapshot=map.javaClass.getMethod("snapshot").invoke(map) as Map<*,*>
  val entry=snapshot.entries.single{val k=it.key!!;k.javaClass.getDeclaredField("mHostname").apply{isAccessible=true}.get(k)==host}.value!!
  entry.javaClass.getDeclaredField("expiryNanos").apply{isAccessible=true}.setLong(entry,Long.MAX_VALUE)
  assertEquals(if(unreachable)"192.0.2.1"else"127.0.0.1",InetAddress.getByName(host).hostAddress)
  println("1036_AVD_TEST_PROCESS_DNS_PIN: original HTTPS hostname, certificate validation unchanged")
 }
}
