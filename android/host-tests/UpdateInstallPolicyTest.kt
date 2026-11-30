package cn.heartdiary.m1.lab.update

fun main() {
    val writing = UpdateInstallRecord(41, "request-a", 1042, InstallStage.WRITING)
    val committed = writing.copy(stage = InstallStage.SUBMITTED)
    fun delivered(record: UpdateInstallRecord, status: InstallStage, id: Int = 41, token: String = "request-a") =
        UpdateInstallPolicy.accept(record, id, token, status)

    check(delivered(writing, InstallStage.ACKNOWLEDGED) == null) // Never accept a callback before commit.
    check(delivered(committed, InstallStage.NEEDS_USER, id = 42) == null)
    check(delivered(committed, InstallStage.NEEDS_USER, token = "stale-request") == null)
    val pending = checkNotNull(delivered(committed, InstallStage.NEEDS_USER))
    val shown = pending.copy(stage = InstallStage.CONFIRMING)
    check(delivered(shown, InstallStage.NEEDS_USER) == null) // No duplicate confirmation.
    val canceled = checkNotNull(delivered(shown, InstallStage.CANCELED))
    check(delivered(canceled, InstallStage.ACKNOWLEDGED) == null)
    check(UpdateInstallPolicy.visibleStage(canceled, 1041, false, false) == InstallStage.CANCELED)

    // A broadcast saying success is not proof the installed APK changed.
    val acknowledged = checkNotNull(delivered(shown, InstallStage.ACKNOWLEDGED))
    check(UpdateInstallPolicy.visibleStage(acknowledged, 1041, false, false) == InstallStage.VERIFY_ON_REOPEN)
    check(UpdateInstallPolicy.visibleStage(acknowledged, 1042, false, false) == InstallStage.INSTALLED)
    check(UpdateInstallPolicy.visibleStage(shown, 1043, false, false) == InstallStage.INSTALLED)
    check(UpdateInstallPolicy.forOffer(acknowledged, InstallStage.INSTALLED, 1043) == InstallStage.IDLE)
    check(UpdateInstallPolicy.forOffer(canceled, InstallStage.CANCELED, 1042) == InstallStage.CANCELED)
    check(UpdateInstallPolicy.forOffer(shown, InstallStage.CONFIRMING, 1043) == InstallStage.CONFIRMING)

    // The OS callback Intent is not persisted or silently launched after process death.
    check(UpdateInstallPolicy.visibleStage(pending, 1041, true, true) == InstallStage.NEEDS_USER)
    check(UpdateInstallPolicy.visibleStage(pending, 1041, true, false) == InstallStage.RESTART_REQUIRED)
    check(UpdateInstallPolicy.visibleStage(committed, 1041, false, false) == InstallStage.RESTART_REQUIRED)
    check(UpdateInstallPolicy.visibleStage(shown, 1041, true, false) == InstallStage.CONFIRMING)
    check(UpdateInstallPolicy.visibleStage(shown, 1041, false, false) == InstallStage.RESTART_REQUIRED)
    check(UpdateInstallPolicy.visibleStage(writing, 1041, true, false) == InstallStage.RESTART_REQUIRED)
    println("UpdateInstallPolicyTest: callback ownership, cancel, restart, and installed-version proof passed")
}
