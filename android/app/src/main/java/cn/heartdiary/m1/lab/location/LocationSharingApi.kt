package cn.heartdiary.m1.lab.location

import android.os.SystemClock
import cn.heartdiary.m1.lab.sync.ApiReply
import cn.heartdiary.m1.lab.sync.LabApi
import org.json.JSONObject

internal enum class SharedPointState { DISABLED, WAITING, FRESH, STALE }

internal class SharedPoint(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Double,
    val capturedAt: Long,
    val intervalSeconds: Int,
)

internal data class LocationSource(val generation: Long, val sessionId: String)

internal data class LocationServerState(
    val primary: Boolean,
    val primaryDeviceName: String?,
    val enabled: Boolean,
    val consented: Boolean,
    val adminViewAllowed: Boolean?,
    val revision: Long,
    val source: LocationSource?,
    val lastSequence: Long,
    val viewerActive: Boolean,
    val ownPointState: SharedPointState,
    val ownPoint: SharedPoint?,
    val peerPointState: SharedPointState,
    val peerPoint: SharedPoint?,
    val serverTime: Long,
    val receivedElapsed: Long,
    val retentionMillis: Long,
    val persistentLastPoint: Boolean = false,
    val canClaimPrimary: Boolean = false,
) {
    fun age(point: SharedPoint, elapsed: Long) = maxOf(0L, serverTime - point.capturedAt + elapsed - receivedElapsed)

    fun withoutPoints() = if (ownPoint == null && peerPoint == null) this else copy(ownPoint = null, peerPoint = null)
}

internal data class LocationAdminViewConsentChange(val enabled: Boolean, val revision: Long, val source: LocationSource)

internal data class LocationAdminViewConsentRequest(val enabled: Boolean, val expectedRevision: Long, val operationId: String) {
    fun encode(): String = JSONObject()
        .put("enabled", enabled)
        .put("expectedRevision", expectedRevision)
        .put("operationId", operationId)
        .toString()

    companion object {
        fun decode(raw: String?): LocationAdminViewConsentRequest? = raw?.let {
            runCatching {
                val json = JSONObject(it)
                LocationAdminViewConsentRequest(json.getBoolean("enabled"), json.getLong("expectedRevision"), json.getString("operationId"))
            }.getOrNull()
        }
    }
}

internal class CapturedLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracy: Double,
    val capturedAt: Long,
    val elapsed: Long,
    val speed: Double?,
)

internal class LocationSharingApi {
    private val http = LabApi()

    suspend fun state(token: String, current: () -> Boolean): ApiReply = http.call("GET", PATH, token, current = current)

    suspend fun consent(token: String, enabled: Boolean, revision: Long? = null, operationId: String? = null,
        claimPrimary: Boolean = false, current: () -> Boolean): ApiReply =
        http.call("POST", "$PATH/consent", token, JSONObject().put("enabled", enabled).apply {
            if (claimPrimary) put("claimPrimary", true)
            revision?.let { put("expectedRevision", it) }
            operationId?.let { put("operationId", it) }
        }.toString(), current = current)

    suspend fun adminViewConsent(token: String, request: LocationAdminViewConsentRequest, current: () -> Boolean): ApiReply =
        http.call("POST", "$PATH/admin-view-consent", token, request.encode(), current = current)

    suspend fun view(token: String, active: Boolean, current: () -> Boolean): ApiReply =
        http.call("POST", "$PATH/view", token, JSONObject().put("active", active).toString(), current = current)

    suspend fun point(token: String, source: LocationSource, sequence: Long, point: CapturedLocation, interval: Int, current: () -> Boolean): ApiReply =
        http.call("POST", "$PATH/point", token, JSONObject()
            .put("generation", source.generation)
            .put("sessionId", source.sessionId)
            .put("sequence", sequence)
            .put("capturedAt", point.capturedAt)
            .put("latitude", point.latitude)
            .put("longitude", point.longitude)
            .put("accuracy", point.accuracy)
            .put("intervalSeconds", interval)
            .toString(), current = current)

    fun parse(body: JSONObject): LocationServerState {
        val own = body.getJSONObject("own")
        val peer = body.getJSONObject("peer")
        return LocationServerState(
            primary = own.getBoolean("primary"),
            primaryDeviceName = own.optionalString("primaryDeviceName"),
            enabled = own.getBoolean("enabled"),
            consented = own.getBoolean("consented"),
            adminViewAllowed = own.opt("adminViewAllowed") as? Boolean,
            revision = own.getLong("revision"),
            source = own.optionalString("sessionId")?.let { LocationSource(own.getLong("generation"), it) },
            lastSequence = own.getLong("lastSequence"),
            viewerActive = own.getBoolean("viewerActive"),
            ownPointState = pointState(own.getString("pointState")),
            ownPoint = own.optJSONObject("point")?.let(::point),
            peerPointState = pointState(peer.getString("state")),
            peerPoint = peer.optJSONObject("point")?.let(::point),
            serverTime = body.getLong("serverTime"),
            receivedElapsed = SystemClock.elapsedRealtime(),
            retentionMillis = body.getLong("pointRetentionSeconds") * 1_000,
            persistentLastPoint = body.optBoolean("persistentLastPoint", false),
            canClaimPrimary = own.optBoolean("canClaimPrimary", false),
        )
    }

    private fun JSONObject.optionalString(name: String) = if (isNull(name)) null else optString(name).takeIf(String::isNotBlank)

    private fun pointState(state: String) = when (state) {
        "disabled" -> SharedPointState.DISABLED
        "fresh" -> SharedPointState.FRESH
        "stale" -> SharedPointState.STALE
        else -> SharedPointState.WAITING
    }

    private fun point(json: JSONObject): SharedPoint? {
        val latitude = json.getDouble("latitude")
        val longitude = json.getDouble("longitude")
        val accuracy = json.getDouble("accuracy")
        val capturedAt = json.getLong("capturedAt")
        val interval = json.getInt("intervalSeconds")
        if (json.getString("coordinateSystem") != "WGS84" || latitude !in -90.0..90.0 || longitude !in -180.0..180.0 ||
            accuracy !in 0.0..100_000.0 || capturedAt <= 0 || interval !in 15..900
        ) return null
        return SharedPoint(latitude, longitude, accuracy, capturedAt, interval)
    }

    private companion object {
        const val PATH = "/api/v2/location"
    }
}
