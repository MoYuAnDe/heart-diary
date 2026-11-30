package cn.heartdiary.m1.lab.ui

import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.createComposeRule
import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.data.PageStamp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class SitesPickedDocumentsTest {
    @get:Rule val compose=createComposeRule()
    private val page=PageStamp(RequestStamp("peng","picker-test",1,"scope","epoch"))
    private val selection=SitesPickedDocuments(page,listOf(Uri.parse("content://picker-test/user-selected-photo")))

    @Test fun selectedFilesWaitThroughTheGateAndAreConsumedOnlyOnceAfterAcceptance() {
        val visible=mutableStateOf(false)
        val pending=mutableStateOf<SitesPickedDocuments?>(selection)
        val queued=mutableListOf<suspend ()->Unit>()
        val accepted=mutableListOf<SitesPickedDocuments>()
        compose.setContent {
            CompositionLocalProvider(LocalPrivateUiVisible provides visible.value,
                LocalPrivateUiVisibleNow provides {visible.value}) {
                AcceptSitesPickedDocuments(pending.value,{it==page},
                    {result->if(pending.value==result){pending.value=null;true}else false},
                    {queued+=it}) {accepted+=it}
            }
        }
        compose.runOnIdle {assertEquals(selection,pending.value);assertTrue(queued.isEmpty());visible.value=true}
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(1,queued.size)
            // The gate may close again after dispatch and before the actual coroutine runs.
            visible.value=false
            runBlocking {queued.removeAt(0).invoke()}
            assertEquals(selection,pending.value)
            assertTrue(accepted.isEmpty())
        }
        compose.waitForIdle()
        compose.runOnIdle {visible.value=true}
        compose.waitForIdle()
        compose.runOnIdle {runBlocking {queued.removeAt(0).invoke()}}
        compose.waitForIdle()
        compose.runOnIdle {assertNull(pending.value);assertEquals(listOf(selection),accepted);assertTrue(queued.isEmpty())}
    }

    @Test fun rejectedNavigatorDispatchKeepsTheResultForTheNextVisiblePass() {
        val visible=mutableStateOf(true)
        val pending=mutableStateOf<SitesPickedDocuments?>(selection)
        var allowDispatch=false
        val queued=mutableListOf<suspend ()->Unit>()
        var accepted=0
        compose.setContent {
            CompositionLocalProvider(LocalPrivateUiVisible provides visible.value,
                LocalPrivateUiVisibleNow provides {visible.value}) {
                AcceptSitesPickedDocuments(pending.value,{it==page},
                    {result->if(pending.value==result){pending.value=null;true}else false},
                    {if(allowDispatch)queued+=it}) {accepted++}
            }
        }
        compose.runOnIdle {assertEquals(selection,pending.value);assertEquals(0,accepted);visible.value=false;allowDispatch=true}
        compose.waitForIdle()
        compose.runOnIdle {visible.value=true}
        compose.waitForIdle()
        compose.runOnIdle {assertEquals(1,queued.size);runBlocking {queued.single().invoke()};assertEquals(1,accepted);assertNull(pending.value)}
    }

    @Test fun changingTheCapturedPageDropsTheOldSelectionWithoutImportingIt() {
        var current=page
        val pending=mutableStateOf<SitesPickedDocuments?>(selection)
        val queued=mutableListOf<suspend ()->Unit>()
        var accepted=0
        compose.setContent {
            AcceptSitesPickedDocuments(pending.value,{it==current},
                {result->if(pending.value==result){pending.value=null;true}else false},
                {queued+=it}) {accepted++}
        }
        compose.runOnIdle {
            current=PageStamp(page.scope.copy(accountKey="ping",scopeNonce="other-account"))
            runBlocking {queued.single().invoke()}
            assertNull(pending.value)
            assertEquals(0,accepted)
        }
    }
}
