package cn.heartdiary.m1.lab.update

/** Presentation-only history. An attempted or failed check is not a successful check. */
internal data class SuccessfulUpdateCheck(val at: Long, val versionCode: Long) {
    fun label(currentVersion: Long): String = "上次检查"
}

internal enum class InstallButton { AUTHORIZE, INSTALL, RETRY_INSTALL }

internal fun installButton(
    stage: InstallStage,
    ready: Boolean,
    busy: Boolean,
    allowed: Boolean,
    checkAgain: Boolean
): InstallButton? {
    if (!ready || busy || checkAgain ||
        stage in setOf(InstallStage.INSTALLED, InstallStage.RESTART_REQUIRED, InstallStage.VERIFY_ON_REOPEN)
    ) return null
    if (!allowed) return InstallButton.AUTHORIZE
    return if (stage == InstallStage.FAILED) InstallButton.RETRY_INSTALL else InstallButton.INSTALL
}
