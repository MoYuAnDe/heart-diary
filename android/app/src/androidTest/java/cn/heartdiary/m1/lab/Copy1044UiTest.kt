package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.Screen
import cn.heartdiary.m1.lab.update.InstallButton
import cn.heartdiary.m1.lab.update.InstallStage
import cn.heartdiary.m1.lab.update.SuccessfulUpdateCheck
import cn.heartdiary.m1.lab.update.installButton
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class Copy1044UiTest {
    @Test fun updateResultHasOnlyACompatibleNextAction() {
        assertEquals(InstallButton.AUTHORIZE, installButton(InstallStage.IDLE, true, false, false, false))
        assertEquals(InstallButton.INSTALL, installButton(InstallStage.CANCELED, true, false, true, false))
        assertEquals(InstallButton.RETRY_INSTALL, installButton(InstallStage.FAILED, true, false, true, false))
        assertNull(installButton(InstallStage.FAILED, true, false, true, true)) // OS refused these exact bytes.
        assertNull(installButton(InstallStage.FAILED, false, false, true, false)) // Integrity failed: download only.
        assertNull(installButton(InstallStage.NEEDS_USER, true, true, true, false))
        assertNull(installButton(InstallStage.INSTALLED, true, false, true, false))
        val previous = SuccessfulUpdateCheck(100, 1043)
        assertEquals("版本 1043 上次成功检查时间", previous.label(1044))
        assertEquals("本版本上次成功检查时间", previous.label(1043))
    }

    @Test fun realAboutChecksAndDiaryButtons() = runBlocking {
        D14UiFixture.launch().use { scene ->
            D14UiFixture.waitUntil("bound app or app lock", 40) {
                D14UiFixture.find("app-lock-pin") != null || D14UiFixture.find("nav-home") != null
            }
            if (D14UiFixture.find("app-lock-pin") != null) D14UiFixture.text("app-lock-pin", "162738")
            val repo = D14UiFixture.navigator(scene)
            D14UiFixture.node("nav-home")
            if (repo.state.value.screen != Screen.HOME) Home1037Ui.nav(repo, "nav-home", Screen.HOME)
            Home1037Ui.nav(repo, "home-write", Screen.EDITOR)
            assertEquals("保存日记", D14UiFixture.visibleText("submit"))
            D14UiFixture.screenshot("1044-new-diary")
            Home1037Ui.nav(repo, "page-back", Screen.HOME)
            Home1037Ui.nav(repo, "nav-stories", Screen.STORIES)
            D14UiFixture.click("story-prev-day")
            D14UiFixture.node("story-today")
            assertTrue(D14UiFixture.visibleText("reading-empty").contains("这一天没有日记"))
            D14UiFixture.screenshot("1044-history-day")
            Home1037Ui.nav(repo, "nav-ours", Screen.OURS)
            Home1037Ui.nav(repo, "ours-about", Screen.ABOUT)
            assertTrue(D14UiFixture.visibleText("update-current-version").contains(BuildConfig.VERSION_CODE.toString()))
            D14UiFixture.click("update-check")
            D14UiFixture.waitUntil("actual older manifest, no available update", 30) {
                D14UiFixture.find("update-check-status")?.text?.toString() == "当前没有可用更新"
            }
            assertTrue(D14UiFixture.visibleText("update-last-success").startsWith("本版本上次成功检查时间"))
            D14UiFixture.screenshot("1044-about-checked")
        }
    }
}
