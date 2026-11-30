package cn.heartdiary.m1.lab.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import cn.heartdiary.m1.lab.ui.DiaryScreenModel
import cn.heartdiary.m1.lab.data.PageStamp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.os.SystemClock

@Composable internal fun HomeReconnect(repo:DiaryScreenModel,p:PageStamp?,refresh:HomeRefresh,privateVisible:()->Boolean){
 val context=LocalContext.current
 val jobs=rememberCoroutineScope()
 val visible by rememberUpdatedState(privateVisible)
 val retryAt=refresh.retryAt.takeIf{p?.nonce==refresh.nonce}
 LaunchedEffect(repo,p?.nonce,retryAt){
  if(p!=null&&retryAt!=null){
   delay((retryAt-SystemClock.elapsedRealtime()).coerceAtLeast(0))
   if(visible()&&repo.current(p))repo.homeLoads.all(p,HomeTrigger.RECOVERY)
  }
 }
 DisposableEffect(repo,p?.nonce,context){
  if(p==null)return@DisposableEffect onDispose{}
  val cm=context.getSystemService(ConnectivityManager::class.java)?:return@DisposableEffect onDispose{}
  fun NetworkCapabilities?.online()=this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
  var connected=cm.getNetworkCapabilities(cm.activeNetwork).online()
  val callback=object:ConnectivityManager.NetworkCallback(){
   override fun onLost(network:Network){connected=false}
   override fun onCapabilitiesChanged(network:Network,capabilities:NetworkCapabilities){
    val now=capabilities.online()
    if(now&&!connected)jobs.launch{if(visible()&&repo.current(p))repo.homeLoads.all(p,HomeTrigger.NETWORK)}
    connected=now
   }
  }
  val registered=runCatching{cm.registerDefaultNetworkCallback(callback)}.isSuccess
  onDispose{if(registered)runCatching{cm.unregisterNetworkCallback(callback)}}
 }
}
