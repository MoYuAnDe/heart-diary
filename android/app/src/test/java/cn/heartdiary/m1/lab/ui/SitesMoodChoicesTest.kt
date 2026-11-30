package cn.heartdiary.m1.lab.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SitesMoodChoicesTest {
    @get:Rule val compose = createComposeRule()
    private val options = listOf("a" to "平静", "b" to "很开心", "c" to "今天很想你", "d" to "有一点点疲惫")

    @Test fun flowingChipsPreserveSelectionAndLongLabelsAtLargeFont() {
        var selected = ""
        compose.setContent { DiaryTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                Column(Modifier.width(320.dp)) {
                    SitesMoodChoices(options, "b", true, "mood") { selected = it }
                }
            }
        } }
        val boxes = options.map { compose.onNodeWithTag("mood-${it.first}").assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        val container=compose.onRoot().fetchSemanticsNode().boundsInRoot
        boxes.forEach{assertTrue(it.left>=container.left&&it.right<=container.right)}
        assertEquals(boxes[0].top,boxes[1].top)
        assertTrue(boxes[0].left<boxes[1].left)
        assertTrue(boxes[3].top>boxes[0].top)
        compose.onNodeWithTag("mood-b").assertIsSelected()
        compose.onNodeWithTag("mood-d").performClick()
        compose.runOnIdle { assertEquals("d", selected) }
    }

    @Test fun disabledChoicesAndClearCannotChangeTheReference() {
        var calls = 0
        compose.setContent { DiaryTheme {
            Column(Modifier.width(320.dp)) { SitesMoodChoices(options, "b", false, "mood") { calls++ } }
        } }
        compose.onNodeWithTag("mood-a").assertIsNotEnabled().performTouchInput { click() }
        compose.onNodeWithTag("mood-b").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, calls) }
    }

    @Test fun clearingSelectionEmitsOnlyTheExistingEmptyReference() {
        var selected: String? = null
        compose.setContent { DiaryTheme {
            Column(Modifier.width(320.dp)) { SitesMoodChoices(options, "b", true, "mood") { selected = it } }
        } }
        compose.onNodeWithTag("mood-b").performClick()
        compose.runOnIdle { assertEquals("", selected) }
    }
}
