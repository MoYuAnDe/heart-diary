package cn.heartdiary.m1.lab

import androidx.lifecycle.Lifecycle
import cn.heartdiary.m1.lab.data.Screen
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Runs only on the owned loopback fixture with the earlier installation and session intact. */
class Arch05NavigationFlowTest {
    @Test fun questionReturnsHomeAndConfirmedDiarySavesBackToHome() = runBlocking {
        assertEquals("http://127.0.0.1:47831", BuildConfig.API_BASE)
        val engine=LabEngine.get(C01Fixture.context,false)
        val identity=checkNotNull(engine.state.value.stamp)
        assertEquals("peng",identity.accountKey)
        assertSame(engine,LabEngine.get(C01Fixture.context,false))
        D14UiFixture.launch().use { scene ->
            D14UiFixture.waitUntil("restored navigation or lock setup",30) {
                D14UiFixture.find("nav-home")!=null || D14UiFixture.find("page-back")!=null ||
                    D14UiFixture.find("app-lock-settings")!=null
            }
            if(D14UiFixture.find("app-lock-settings")!=null) D14UiFixture.click("app-lock-skip")
            val page=D14UiFixture.navigator(scene)
            D14UiFixture.waitUntil("restored page ready",30){page.state.value.phase=="READY"&&!page.state.value.busy}
            Home1037Ui.returnToTabs(page)
            if(page.state.value.screen!=Screen.HOME) Home1037Ui.nav(page,"nav-home",Screen.HOME)

            Home1037Ui.nav(page,"nav-stories",Screen.STORIES)
            Home1037Ui.nav(page,"nav-home",Screen.HOME)
            Home1037Ui.nav(page,"home-questions-open",Screen.QUESTIONS)
            Home1037Ui.tap("question-history")
            D14UiFixture.waitUntil("question history selected",25){page.questions.view.value.history}
            Home1037Ui.tap("question-today")
            D14UiFixture.waitUntil("today question restored",25){!page.questions.view.value.history&&page.questions.view.value.day!=null}
            Home1037Ui.nav(page,"page-back",Screen.HOME)

            Home1037Ui.nav(page,"home-write",Screen.EDITOR)
            val id=checkNotNull(page.state.value.id)
            val marker="ARCH-05 synthetic diary confirmation and return"
            D14UiFixture.text("editor-text",marker)
            D14UiFixture.waitUntil("new diary persisted locally",30){
                !page.state.value.formPending&&page.state.value.editor?.fields?.optString("text")==marker
            }
            FunctionalUi.hideIme(scene)
            Home1037Ui.tap("submit")
            D14UiFixture.waitUntil("confirmed save returned to home",40){
                page.state.value.screen==Screen.HOME&&page.state.value.savedHomeEntryId==id
            }
            val reply=engine.fetchEntry(id)
            assertEquals(200,reply.status)
            assertEquals(marker,reply.body.getString("text"))

            scene.moveToState(Lifecycle.State.CREATED)
            scene.moveToState(Lifecycle.State.RESUMED)
            Home1037Ui.ready(D14UiFixture.navigator(scene),Screen.HOME)
            val resumed=checkNotNull(engine.state.value.stamp)
            assertEquals(identity.deviceId,resumed.deviceId)
            assertEquals(identity.datasetEpoch,resumed.datasetEpoch)
            assertEquals(identity.sessionGeneration,resumed.sessionGeneration)
            C01Fixture.safe("arch05-navigation-flow.json",JSONObject()
                .put("storiesReturn",true).put("questionTabAndOrigin",true).put("confirmedSaveReturnedHome",true)
                .put("foregroundIdentityPreserved",true))
        }
    }
}
