package cn.heartdiary.m1.lab

import android.content.pm.ApplicationInfo
import android.security.NetworkSecurityPolicy
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.net.DatagramSocket
import java.net.DatagramPacket
import java.net.InetAddress

@RunWith(AndroidJUnit4::class)
class CModeProbeTest {
    @Test fun cloudBackupAndDebugCleartextAreRestricted() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationInfo
        assertEquals(0, app.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        assertTrue(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted("127.0.0.1"))
        assertFalse(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted("controlled-decoy.invalid"))
    }

    @Test fun reverseLoopbackReachesRealAuthenticationBoundary() {
        val connection = URL("http://127.0.0.1:47831/api/v1/entries").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 3000
            connection.readTimeout = 3000
            assertEquals(401, connection.responseCode)
            assertTrue(connection.errorStream.bufferedReader().use { it.readText() }.contains("code"))
        } finally { connection.disconnect() }
    }

    @Test fun externalNetworkPathIsUnavailable() {
        var connected = false
        try { Socket().use { it.connect(InetSocketAddress("10.0.2.2", 47832), 1500); connected = true } }
        catch (_: java.io.IOException) { }
        assertFalse("Emulator must not reach host decoy through its virtual NIC", connected)
    }
    @Test fun udpAndIpv6CannotReachControlledDecoy() {
        var udpReply = false
        DatagramSocket().use { socket ->
            socket.soTimeout = 1000
            try {
                socket.send(DatagramPacket(byteArrayOf(1), 1, InetAddress.getByName("10.0.2.2"), 47832))
                socket.receive(DatagramPacket(ByteArray(16), 16)); udpReply = true
            } catch (_: java.io.IOException) { }
        }
        assertFalse("UDP must remain isolated", udpReply)
        var ipv6Connected = false
        try { Socket().use { it.connect(InetSocketAddress("fd00::2", 47832), 1000); ipv6Connected = true } }
        catch (_: java.io.IOException) { }
        assertFalse("IPv6 must remain isolated", ipv6Connected)
    }
}
