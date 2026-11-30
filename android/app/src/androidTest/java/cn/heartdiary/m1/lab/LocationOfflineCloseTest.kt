package cn.heartdiary.m1.lab

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.heartdiary.m1.lab.location.LocalLocationChoice
import cn.heartdiary.m1.lab.location.LocationSharingCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocationOfflineCloseTest {
    @Test
    fun offlineCloseSurvivesNewSessionWithoutCrossingBindingOrDataset() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val device = "location-test-${UUID.randomUUID()}"
        val epoch = "isolated-location"
        val first = RequestStamp("peng", device, 1, "first", epoch)
        val reopened = first.copy(sessionGeneration = 2, scopeNonce = "second")
        val prefs = context.getSharedPreferences("location_sharing", 0)
        val closeKey = "close|peng|$device|$epoch"
        val choiceKey = "choice|peng|$device"
        instrumentation.runOnMainSync {
            val coordinator = LocationSharingCoordinator.get(context)
            fun bind(stamp: RequestStamp) = coordinator.bind(stamp, token = { throw IOException() }, current = { true })
            try {
                bind(first)
                coordinator.setForeground(true)
                coordinator.disable { true }
                assertEquals(LocalLocationChoice.OFF, coordinator.state.value.choice)
                assertTrue(coordinator.state.value.closePending)
                assertFalse(coordinator.state.value.running)
                val operationId = prefs.getString(closeKey, null)
                assertNotNull(operationId)
                UUID.fromString(operationId)

                bind(first.copy(accountKey = "ping", scopeNonce = "peer"))
                assertEquals(LocalLocationChoice.UNSET, coordinator.state.value.choice)
                assertFalse(coordinator.state.value.closePending)

                bind(reopened.copy(datasetEpoch = "new-dataset"))
                assertEquals(LocalLocationChoice.OFF, coordinator.state.value.choice)
                assertFalse(coordinator.state.value.closePending)

                bind(reopened)
                assertEquals(LocalLocationChoice.OFF, coordinator.state.value.choice)
                assertTrue(coordinator.state.value.closePending)
                assertEquals(operationId, prefs.getString(closeKey, null))
            } finally {
                coordinator.setForeground(false)
                coordinator.unbind()
                prefs.edit().remove(closeKey).remove(choiceKey).commit()
            }
        }
    }
}
