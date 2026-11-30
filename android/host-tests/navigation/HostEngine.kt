package cn.heartdiary.m1.lab

import kotlinx.coroutines.flow.MutableStateFlow

/** Synthetic navigation port only: no network, encryption, Room, or private data. */
internal object BuildConfig { const val DEBUG = true }
data class RequestStamp(
    val accountKey: String = "peng", val deviceId: String = "host-device",
    val sessionGeneration: Long = 1, val scopeNonce: String = "host-scope",
    val datasetEpoch: String = "host-epoch", val entityId: String? = null,
    val draftRevision: Long? = null, val mediaGeneration: String? = "host-media",
)
data class HostDraftRow(val remoteRevision: Long?)
data class DraftPresentation(val row: HostDraftRow)
class DraftReview
class OutboxView
data class HostEngineState(val stamp: RequestStamp?)

class LabEngine {
    val state = MutableStateFlow(HostEngineState(RequestStamp()))
    val cache = linkedMapOf<String, String>()
    val drafts = linkedMapOf<String, Long?>()
    var boundaries = 0
    var closed = false
    var presentations = 0
    fun isCurrentOperation(stamp: RequestStamp): Boolean = !closed && state.value.stamp?.let {
        stamp.accountKey == it.accountKey && stamp.deviceId == it.deviceId &&
            stamp.scopeNonce == it.scopeNonce && stamp.sessionGeneration == it.sessionGeneration &&
            stamp.datasetEpoch == it.datasetEpoch
    } == true
    fun pageBoundary(stamp: RequestStamp, renew: Boolean = false): RequestStamp {
        check(isCurrentOperation(stamp))
        return stamp.copy(mediaGeneration = if (renew) "media-${++boundaries}" else stamp.mediaGeneration)
            .also { state.value = HostEngineState(it) }
    }
    suspend fun readPageCache(stamp: RequestStamp, key: String): String? {
        check(isCurrentOperation(stamp)); return cache[key]
    }
    suspend fun writePageCache(stamp: RequestStamp, key: String, value: String, current: () -> Boolean): Boolean {
        if (!isCurrentOperation(stamp) || !current()) return false
        cache[key] = value; return true
    }
    suspend fun selectDraftStamped(stamp: RequestStamp, id: String): Boolean {
        if (!isCurrentOperation(stamp) || !drafts.containsKey(id)) return false
        state.value = HostEngineState(stamp.copy(entityId = id, draftRevision = 1)); return true
    }
    suspend fun restorableDiaryDraft(stamp: RequestStamp, id: String): Boolean =
        isCurrentOperation(stamp) && drafts.containsKey(id)
    suspend fun draftPresentation(stamp: RequestStamp, id: String): DraftPresentation {
        check(isCurrentOperation(stamp) && state.value.stamp?.entityId == id && drafts.containsKey(id))
        presentations++; return DraftPresentation(HostDraftRow(drafts[id]))
    }
}
