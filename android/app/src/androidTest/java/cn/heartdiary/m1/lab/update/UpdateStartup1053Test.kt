package cn.heartdiary.m1.lab.update

import androidx.lifecycle.Lifecycle
import cn.heartdiary.m1.lab.BuildConfig
import cn.heartdiary.m1.lab.C01Fixture
import cn.heartdiary.m1.lab.D14UiFixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Run on the isolated startup fixture with a fresh install and no bound device. */
class UpdateStartup1053Test {
    @Test fun unboundStartupKeepsPairingUsableWithoutFetchingUpdates() {
        assumeTrue(BuildConfig.UPDATE_BASE == "https://127.0.0.1:47832")
        val controller = UpdateController.get(C01Fixture.context)
        D14UiFixture.launch().use { scene ->
            D14UiFixture.node("device-access-screen")
            scene.moveToState(Lifecycle.State.STARTED)
            scene.moveToState(Lifecycle.State.RESUMED)
            D14UiFixture.node("device-access-screen")
            assertEquals(CheckPhase.IDLE, controller.state.value.checkPhase)
            assertNull(controller.state.value.offer)
            assertNull(D14UiFixture.find("startup-update-dialog"))
        }
    }
}
