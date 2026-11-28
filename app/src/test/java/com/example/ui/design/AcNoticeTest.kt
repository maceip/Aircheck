package com.example.ui.design

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37])
class AcNoticeTest {

    @Test
    fun kindIndicators_followTheMapping() {
        assertEquals(AcTokens.OpRed, AcNoticeKind.ERROR.indicator)
        assertEquals(AcTokens.OpGreen, AcNoticeKind.SUCCESS.indicator)
        assertEquals(AcTokens.OpBlue, AcNoticeKind.INFO.indicator)
        assertEquals(AcTokens.OpOrange, AcNoticeKind.BUSY.indicator)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun notice_andHardwarePrimitives_renderAndToggle() = runComposeUiTest {
        var clicks = 0
        var padSelected = false
        var pillActive = false
        setContent {
            Column {
                AcNoticeKind.entries.forEach { kind ->
                    AcNotice(kind = kind, onClick = { clicks++ }, modifier = Modifier.testTag("notice_${kind.name}")) {
                        Text("text ${kind.name}")
                    }
                }
                AcKoPad(
                    indexTag = "A",
                    label = "direct",
                    selected = padSelected,
                    onClick = { padSelected = !padSelected },
                    modifier = Modifier.testTag("ko_pad_a")
                )
                AcTxTogglePill(
                    label = "HeyGen",
                    active = pillActive,
                    onClick = { pillActive = !pillActive },
                    modifier = Modifier.testTag("tx_pill_heygen")
                )
            }
        }
        AcNoticeKind.entries.forEach { kind ->
            onNodeWithTag("notice_${kind.name}")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, kind.name.lowercase()))
            onNodeWithText("text ${kind.name}").assertExists()
        }
        onNodeWithTag("notice_ERROR").performClick()
        assertEquals(1, clicks)

        onNodeWithTag("ko_pad_a").performClick()
        assertEquals(true, padSelected)

        onNodeWithTag("tx_pill_heygen").performClick()
        assertEquals(true, pillActive)
    }
}
