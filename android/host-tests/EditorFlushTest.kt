package cn.heartdiary.m1.lab.ui

import cn.heartdiary.m1.lab.*
import cn.heartdiary.m1.lab.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** The runner inserts the actual DiaryScreenModel navigation/identity dispatch methods. */
internal class FlushProbe {
 var calls=0
 val comments get()=this
 suspend fun flushPending(p:PageStamp){calls++}
 fun cancelLeaving(p:PageStamp){}
 fun ownsHome(p:PageStamp)=true
}
internal class EditorFlushHost(screen:Screen) {
 val state=MutableStateFlow(DiaryPage(PageStamp(RequestStamp("peng","device",1,"scope","epoch")),screen,phase="READY"))
 private var editorInputFlusher:Pair<String,suspend ()->Unit>?=null
 private var editorLeaving=false
 val catalogs=FlushProbe();val album=FlushProbe();val events=FlushProbe();val wishes=FlushProbe();val suggestions=FlushProbe();val notes=FlushProbe();val comments=FlushProbe();val moods=FlushProbe();val questions=FlushProbe();val couple=FlushProbe()
 fun current(p:PageStamp)=state.value.stamp==p
 // PRODUCTION_MEMBERS
 suspend fun navigate(){val p=checkNotNull(state.value.stamp);flushPending(p);state.value=state.value.copy(screen=Screen.HOME)}
}

fun main()=runBlocking {
 var passed=0
 suspend fun test(name:String,body:suspend ()->Unit){body();passed++;println("PASS $name")}
 test("normal diary departure stops when final visible input cannot be persisted"){
  val f=EditorFlushHost(Screen.EDITOR);val p=checkNotNull(f.state.value.stamp)
  var saves=0;f.registerEditorInput(p){saves++;throw java.io.IOException("synthetic disk failure")}
  check(runCatching{f.navigate()}.isFailure){"Navigation must call the editor input saver and propagate its failure"}
  check(saves==1&&f.state.value.screen==Screen.EDITOR)
 }
 test("rapid final diary input completes before navigation invalidates its page"){
  val f=EditorFlushHost(Screen.EDITOR);val p=checkNotNull(f.state.value.stamp);val released=CompletableDeferred<Unit>();var durable=false
  f.registerEditorInput(p){released.await();check(f.current(p));durable=true}
  val leaving=async(start=CoroutineStart.UNDISPATCHED){f.navigate()}
  check(!leaving.isCompleted&&!durable&&f.state.value.screen==Screen.EDITOR)
  released.complete(Unit);leaving.await();check(durable&&f.state.value.screen==Screen.HOME)
 }
 test("profile navigation dispatches the final form save"){
  val f=EditorFlushHost(Screen.PROFILE);f.navigate();check(f.couple.calls==1){"Profile final persistence must run before departure"}
 }
 test("device verification uses the same diary and profile final persistence gates"){
  val diary=EditorFlushHost(Screen.EDITOR);val p=checkNotNull(diary.state.value.stamp);var writes=0
  diary.registerEditorInput(p){writes++};diary.flushBeforeDeviceCheck();check(writes==1&&diary.state.value.screen==Screen.EDITOR)
  val profile=EditorFlushHost(Screen.PROFILE);profile.flushBeforeDeviceCheck();check(profile.couple.calls==1&&profile.state.value.screen==Screen.PROFILE)
 }
 test("a lost or stale input callback never lets pending diary input disappear"){
  val f=EditorFlushHost(Screen.EDITOR);val p=checkNotNull(f.state.value.stamp)
  f.state.value=f.state.value.copy(formPending=true)
  f.registerEditorInput(PageStamp(p.scope)){error("Must not invoke another page's callback")}
  check(runCatching{f.navigate()}.exceptionOrNull()?.message=="EDITOR_INPUT_NOT_DURABLE")
  check(f.state.value.screen==Screen.EDITOR&&f.state.value.formPending)
 }
 println("$passed editor navigation checks passed")
}
