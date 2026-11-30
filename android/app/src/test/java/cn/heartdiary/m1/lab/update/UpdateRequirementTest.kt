package cn.heartdiary.m1.lab.update

import cn.heartdiary.m1.lab.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRequirementTest {
    private val installed = BuildConfig.VERSION_CODE.toLong()
    private val nextVersion = installed + 2
    private fun offer(minimum: Long?) = UpdateManifest(
        schemaVersion = 1, packageName = UPDATE_PACKAGE, channel = "stable", versionCode = nextVersion,
        versionName = "next", releaseTitle = "Next", releaseNotes = "",
        apkUrl = "https://example.invalid/updates/android/stable/heart-diary-$nextVersion.apk",
        apkSizeBytes = 123, sha256 = "a".repeat(64), signerCertSha256 = RELEASE_CERT_SHA256,
        publishedAt = "2026-11-21T00:00:00.000Z", minSupportedVersionCode = minimum,
    )

    @Test fun updaterUsesTheInstalledBuildsApplicationId() {
        assertEquals(BuildConfig.APPLICATION_ID, UPDATE_PACKAGE)
        assertEquals(BuildConfig.UPDATE_SIGNER_SHA256, RELEASE_CERT_SHA256)
        assertTrue(RELEASE_CERT_SHA256.isEmpty() || RELEASE_CERT_SHA256.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun requiredUpdateSurvivesAnEarlierDeferralAndManualCheck() {
        assertTrue(UpdateViewState(offer = offer(installed + 1), deferredVersion = nextVersion).showStartupOffer)
    }

    @Test fun supportedVersionKeepsOptionalUpdateDismissal() {
        assertFalse(UpdateViewState(offer = offer(installed), deferredVersion = nextVersion,
            automaticOfferVersion = nextVersion).showStartupOffer)
        assertTrue(UpdateViewState(offer = offer(null), automaticOfferVersion = nextVersion).showStartupOffer)
        assertFalse(UpdateViewState().showStartupOffer)
    }
}
