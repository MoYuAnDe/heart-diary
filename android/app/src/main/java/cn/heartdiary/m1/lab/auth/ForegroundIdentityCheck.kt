package cn.heartdiary.m1.lab.auth

import cn.heartdiary.m1.lab.RequestStamp
import cn.heartdiary.m1.lab.sync.ApiReply
import java.io.IOException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException

internal enum class ForegroundIdentityResult { CONFIRMED, OFFLINE, REJECTED, STALE }

internal class ForegroundIdentityCheck {
    @Volatile private var lastVerified: Pair<String, Long>? = null

    fun confirm(stamp: RequestStamp, now: Long) {
        lastVerified = stamp.scopeNonce to now
    }

    fun recent(stamp: RequestStamp, now: Long): Boolean {
        val (scope, verifiedAt) = lastVerified ?: return false
        return scope == stamp.scopeNonce && now >= verifiedAt && now - verifiedAt < 300_000L
    }

    suspend fun recheck(
        expected: RequestStamp,
        read: suspend () -> ApiReply,
        current: () -> Boolean,
        reject: suspend () -> Unit,
    ): ForegroundIdentityResult {
        suspend fun rejectIfCurrent():ForegroundIdentityResult {
            if (!current()) return ForegroundIdentityResult.STALE
            reject()
            return ForegroundIdentityResult.REJECTED
        }
        val response = try {
            read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (unavailable: IOException) {
            if (unavailable is SSLException) return rejectIfCurrent()
            null
        } catch (_: Exception) {
            return rejectIfCurrent()
        }
        if (!current()) return ForegroundIdentityResult.STALE
        if (response == null || response.status == 429 || response.status >= 500) return ForegroundIdentityResult.OFFLINE
        if (response.status == 200 && response.body.optString("role") == expected.accountKey &&
            response.body.optString("deviceId") == expected.deviceId &&
            response.body.optLong("sessionGeneration") == expected.sessionGeneration) return ForegroundIdentityResult.CONFIRMED
        return rejectIfCurrent()
    }
}
