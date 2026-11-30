package cn.heartdiary.m1.lab.update

internal enum class InstallStage {
    IDLE, WRITING, SUBMITTED, NEEDS_USER, CONFIRMING, ACKNOWLEDGED,
    CANCELED, FAILED, RESTART_REQUIRED, VERIFY_ON_REOPEN, INSTALLED
}

internal data class UpdateInstallRecord(
    val sessionId: Int,
    val nonce: String,
    val versionCode: Long,
    val stage: InstallStage,
    val failureStatus: Int? = null
)

internal object UpdateInstallPolicy {
    fun forOffer(record: UpdateInstallRecord?, current: InstallStage, offeredVersion: Long?): InstallStage =
        if (record != null && offeredVersion != null && offeredVersion > record.versionCode &&
            current in setOf(InstallStage.INSTALLED, InstallStage.CANCELED, InstallStage.FAILED)) InstallStage.IDLE else current

    fun accept(
        record: UpdateInstallRecord,
        sessionId: Int,
        nonce: String?,
        status: InstallStage,
        failureStatus: Int? = null
    ): UpdateInstallRecord? {
        if (record.sessionId != sessionId || record.nonce != nonce) return null
        if (record.stage !in setOf(InstallStage.SUBMITTED, InstallStage.NEEDS_USER, InstallStage.CONFIRMING)) return null
        if (status == InstallStage.NEEDS_USER && record.stage != InstallStage.SUBMITTED) return null
        if (status !in setOf(InstallStage.NEEDS_USER, InstallStage.ACKNOWLEDGED, InstallStage.CANCELED, InstallStage.FAILED)) return null
        return record.copy(stage = status, failureStatus = failureStatus)
    }

    fun visibleStage(record: UpdateInstallRecord, installedVersion: Long, activeSession: Boolean, hasAction: Boolean): InstallStage {
        if (installedVersion >= record.versionCode) return InstallStage.INSTALLED
        return when (record.stage) {
            InstallStage.WRITING -> InstallStage.RESTART_REQUIRED
            InstallStage.SUBMITTED, InstallStage.CONFIRMING -> if (activeSession) record.stage else InstallStage.RESTART_REQUIRED
            InstallStage.NEEDS_USER -> if (activeSession && hasAction) record.stage else InstallStage.RESTART_REQUIRED
            InstallStage.ACKNOWLEDGED -> InstallStage.VERIFY_ON_REOPEN
            else -> record.stage
        }
    }
}
