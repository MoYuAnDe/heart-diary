package cn.heartdiary.m1.lab.preview

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OfflinePreviewTransportTest {
    private fun backend() = OfflinePreviewBackend(ApplicationProvider.getApplicationContext())

    @Test fun expectedApiOriginIsAnsweredInProcess() {
        val connection = OfflinePreviewTransport.connection(URL("http://127.0.0.1:47831/api/v2/home"), backend())
        assertEquals(200, connection.responseCode)
        assertEquals("application/json", connection.contentType)
        assertTrue(JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).has("couple"))
        connection.disconnect()
    }

    @Test fun updateRequestsAreTlsTypedButNeverHaveAnAvailableApk() {
        val connection = OfflinePreviewTransport.connection(URL("https://127.0.0.1:47832/updates/android/stable/latest.json"), backend())
        assertTrue(connection is HttpsURLConnection)
        assertTrue(connection.responseCode >= 400)
        assertFalse(JSONObject(connection.errorStream.bufferedReader().use { it.readText() }).has("apkUrl"))
        connection.disconnect()
    }

    @Test fun arbitraryOriginsCannotFallThroughToTheNetwork() {
        for (origin in listOf("https://example.invalid", "https://127.0.0.1:443", "http://localhost:47831")) {
            try {
                OfflinePreviewTransport.connection(URL("$origin/api/v2/home"), backend())
                fail("External or unlisted origins must be refused before any I/O")
            } catch (_: java.io.IOException) { }
        }
    }
}
