package cn.heartdiary.m1.lab

import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.heartdiary.m1.lab.media.*
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** The real pick pipeline has two steps: private copy, then Room association.
 * Hold the completed private copy in the test, without adding a production hook. */
@RunWith(AndroidJUnit4::class)
class PhotoAssociationFenceTest {
 @Test fun leavingSelectionAfterCopyRejectsFinalAssociation()=runBlocking { associationWindow(false) }
 @Test fun selectionABAAfterCopyRejectsOriginalStamp()=runBlocking { associationWindow(true) }

 private suspend fun associationWindow(aba:Boolean)=coroutineScope {
  OriginalPickerTest().grantAfterInstrumentationStarts()
  val engine=LabEngine.get(C01Fixture.context)
  assertEquals("peng",engine.state.value.accountKey)
  val a=engine.createDraft("synthetic association A")
  val media=engine.media
  assertTrue(media.pick(KnownImageProvider.uri("png"),checkNotNull(engine.state.value.stamp)))
  val b=engine.createDraft("synthetic association B")
  assertTrue(engine.selectDraftStamped(checkNotNull(engine.state.value.stamp),a))
  val stamp=checkNotNull(engine.state.value.stamp)
  val prior=checkNotNull(media.photo(stamp)).local
  val beforeA=checkNotNull(engine.db.drafts().get("peng",a))
  val beforeB=checkNotNull(engine.db.drafts().get("peng",b))
  val copied=CompletableDeferred<LocalOriginal>()
  val release=CompletableDeferred<Unit>()
  val pending=async(Dispatchers.IO) {
   val session=engine.mediaSession(stamp)
   val local=engine.originals.copyPickedOriginal(KnownImageProvider.uri("jpg"),session.account,stamp,
    "ead56cd776c3ed940840cab13e42a6a83359de6ebf1d2b817104571952413f6d")
   copied.complete(local)
   release.await()
   engine.acceptPhoto(stamp,local)
  }
  val local=withTimeout(30000){copied.await()}
  assertEquals(2477260L,local.bytes)
  assertTrue(local.cipherFile.exists())
  assertTrue(engine.selectDraftStamped(checkNotNull(engine.state.value.stamp),b))
  if(aba)assertTrue(engine.selectDraftStamped(checkNotNull(engine.state.value.stamp),a))
  assertEquals(stamp.scopeNonce,engine.state.value.stamp!!.scopeNonce)
  assertNotEquals(stamp.mediaGeneration,engine.state.value.stamp!!.mediaGeneration)
  release.complete(Unit)
  val accepted=withTimeout(30000){pending.await()}
  val afterA=engine.db.drafts().get("peng",a)
  val afterB=engine.db.drafts().get("peng",b)
  C01Fixture.safe("photo-final-association-${if(aba)"aba" else "ab"}.json",JSONObject()
   .put("actualPrivateCopyComplete",true).put("candidateContentHash",local.sha256).put("candidateBytes",local.bytes)
   .put("heldOriginalStamp",true).put("sameAccount",true).put("aba",aba).put("accepted",accepted)
   .put("draftAUnchanged",beforeA==afterA).put("draftBUnchanged",beforeB==afterB)
   .put("uniquePriorOriginalIntact",engine.originals.hash(prior.cipherFile)==prior.cipherSha256)
   .put("candidateRetainedPrivatelyUnassociated",!accepted&&local.cipherFile.exists())
   .put("successMessageNotEmitted",engine.state.value.localRevision==if(aba)beforeA.localRevision else beforeB.localRevision))
  assertFalse("selection invalidated after real copy must reject the final Room association",accepted)
  assertEquals(beforeA,afterA)
  assertEquals(beforeB,afterB)
  assertEquals(prior.cipherSha256,engine.originals.hash(prior.cipherFile))
  assertTrue("do not delete the prior or candidate unique encrypted original",local.cipherFile.exists())
 }
}
