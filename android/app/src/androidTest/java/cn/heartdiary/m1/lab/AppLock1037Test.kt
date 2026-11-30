package cn.heartdiary.m1.lab

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import cn.heartdiary.m1.lab.auth.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

/** Only new, uniquely scoped local fixture policies are changed; no account, service or existing key. */
class AppLock1037Test {
 private class Fixture {
  private val base=ApplicationProvider.getApplicationContext<Context>()
  val folder=File(base.cacheDir,"app-lock-1037-${UUID.randomUUID()}").apply{check(mkdirs())}
  val context=object:ContextWrapper(base){override fun getApplicationContext():Context=this;override fun getNoBackupFilesDir():File=folder}
  val file get()=File(folder,"app-lock/policy-v1.bin")
  fun store()=AppLockStore(context)
 }

 @Test fun firstSetupCanBeSkippedAndLaterEnabledWithoutChangingAnyIdentity():Unit=runBlocking {
  val f=Fixture();val store=f.store();store.refresh()
  assertEquals(AppLockPhase.FIRST_SETUP,store.state.value.phase)
  assertTrue(store.skipInitialSetup());assertTrue(store.state.value.allowsContent)
  val restored=f.store();restored.refresh();assertEquals(AppLockPhase.SKIPPED,restored.state.value.phase)
  assertTrue(restored.configure(AppLockMethod.PIN,"582941".toCharArray()))
  assertEquals(AppLockPhase.UNLOCKED,restored.state.value.phase)
  restored.lock();assertEquals(AppLockPhase.LOCKED,restored.state.value.phase)
  assertFalse(restored.skipInitialSetup());assertFalse(restored.disable())
 }

 @Test fun pinVerifierAndThrottlePersistWhilePlaintextNeverDoes():Unit=runBlocking {
  val f=Fixture();val store=f.store();store.refresh();val secret="637291".toCharArray()
  assertTrue(store.configure(AppLockMethod.PIN,secret));assertTrue(secret.all{it=='\u0000'})
  assertFalse(f.file.readBytes().toString(Charsets.ISO_8859_1).contains("637291"))
  val restored=f.store();restored.refresh();assertEquals(AppLockPhase.LOCKED,restored.state.value.phase)
  repeat(5){assertFalse(restored.unlock("000000".toCharArray()))}
  assertEquals(5,restored.state.value.failures);assertTrue(restored.state.value.retryAfterMillis>0)
  val again=f.store();again.refresh();assertEquals(5,again.state.value.failures)
  assertTrue(again.state.value.retryAfterMillis>0)
  assertFalse("even the correct PIN must respect the persisted cooldown",again.unlock("637291".toCharArray()))
  assertEquals(5,again.state.value.failures)
 }

 @Test fun recreatedStoreInstancesCannotOverwriteConcurrentFailedAttemptCounts():Unit=runBlocking {
  val f=Fixture();val setup=f.store();setup.refresh();assertTrue(setup.configure(AppLockMethod.PIN,"637291".toCharArray()));setup.lock()
  val attempts=(1..5).map{async(Dispatchers.Default){val next=f.store();next.refresh();next.unlock("000000".toCharArray())}}
  assertTrue(attempts.awaitAll().none{it})
  val restored=f.store();restored.refresh();assertEquals(5,restored.state.value.failures)
  assertTrue(restored.state.value.retryAfterMillis>0)
 }

 @Test fun correctCredentialUnlocksAndBackgroundLockDoesNotPersistAnOpenGate():Unit=runBlocking {
  val f=Fixture();val store=f.store();store.refresh();assertTrue(store.configure(AppLockMethod.PIN,"982547".toCharArray()))
  store.lock();assertFalse(store.unlock("000000".toCharArray()))
  assertTrue(store.unlock("982547".toCharArray()));assertEquals(0,store.state.value.failures)
  val generation=store.state.value.generation;store.lock()
  assertTrue(store.state.value.generation>generation);assertFalse(store.state.value.allowsContent)
  val cold=f.store();cold.refresh();assertEquals(AppLockPhase.LOCKED,cold.state.value.phase)
  assertFalse(cold.configure(AppLockMethod.PIN,"234987".toCharArray()))
  assertFalse(cold.disable())
  assertTrue(cold.unlock("982547".toCharArray()));assertTrue(cold.disable())
  val disabled=f.store();disabled.refresh();assertEquals(AppLockPhase.SKIPPED,disabled.state.value.phase)
 }

 @Test fun aBackgroundTransitionDuringCredentialWorkCannotReopenTheGate():Unit=runBlocking {
  val store=Fixture().store();store.refresh()
  val pending=async(Dispatchers.Default){store.configure(AppLockMethod.PIN,"982547".toCharArray())}
  store.state.first{it.working||it.phase==AppLockPhase.UNLOCKED}
  store.lock();val generation=store.state.value.generation
  pending.await()
  assertEquals(generation,store.state.value.generation)
  assertEquals(AppLockPhase.LOCKED,store.state.value.phase)
  assertFalse(store.state.value.allowsContent)
  store.refresh();assertEquals(AppLockPhase.LOCKED,store.state.value.phase)
 }

 @Test fun removingOnlyNewFixturePolicyFailsClosedAndRequiresAuthorizedRecovery():Unit=runBlocking {
  val f=Fixture();val store=f.store();store.refresh();assertTrue(store.configure(AppLockMethod.PIN,"739162".toCharArray()))
  assertTrue("delete only this newly created test policy",f.file.delete())
  val restored=f.store();restored.refresh();assertEquals(AppLockPhase.RECOVERY_REQUIRED,restored.state.value.phase)
  assertFalse(restored.state.value.allowsContent);assertFalse(restored.skipInitialSetup())
  assertFalse(restored.configure(AppLockMethod.PIN,"827361".toCharArray()))
  assertFalse(restored.recover{false});assertEquals(AppLockPhase.RECOVERY_REQUIRED,restored.state.value.phase)
  var authorizationCalls=0
  assertTrue(restored.recover{authorizationCalls++;true});assertEquals(1,authorizationCalls)
  assertEquals(AppLockPhase.FIRST_SETUP,restored.state.value.phase)
  assertTrue(restored.skipInitialSetup())
 }

 @Test fun authenticatedCiphertextCorruptionCannotTurnLockOff():Unit=runBlocking {
  val f=Fixture();val store=f.store();store.refresh();assertTrue(store.configure(AppLockMethod.PIN,"739162".toCharArray()))
  val bytes=f.file.readBytes();bytes[bytes.lastIndex]=(bytes.last().toInt() xor 1).toByte();f.file.writeBytes(bytes)
  val restored=f.store();restored.refresh();assertEquals(AppLockPhase.RECOVERY_REQUIRED,restored.state.value.phase)
  assertFalse(restored.skipInitialSetup());assertFalse(restored.disable())
 }

 @Test fun patternInsertsUnvisitedMidpointsWithoutRepeatingVisitedNodes(){
  assertEquals(listOf(0,1,2),appLockPatternAppend(listOf(0),2))
  assertEquals(listOf(0,4,8),appLockPatternAppend(listOf(0),8))
  assertEquals(listOf(1,4,7),appLockPatternAppend(listOf(1),7))
  assertEquals(listOf(0,1,2),appLockPatternAppend(listOf(0,1,2),0))
  assertEquals(listOf(1,0,2),appLockPatternAppend(listOf(1,0),2))
  assertEquals(listOf(0,5),appLockPatternAppend(listOf(0),5))
 }

 @Test fun patternRequiresFourCanonicalDistinctNodesAndBothMethodsUseSameGate():Unit=runBlocking {
  val store=Fixture().store();store.refresh()
  assertFalse(store.configure(AppLockMethod.PIN,"12345".toCharArray()))
  assertFalse(store.configure(AppLockMethod.PATTERN,"012".toCharArray()))
  assertFalse(store.configure(AppLockMethod.PATTERN,"0236".toCharArray()))
  assertFalse(store.configure(AppLockMethod.PATTERN,"0121".toCharArray()))
  assertTrue(store.configure(AppLockMethod.PATTERN,"0125".toCharArray()))
  store.lock();assertFalse(store.unlock("0124".toCharArray()))
  assertTrue(store.unlock("0125".toCharArray()))
 }
}
