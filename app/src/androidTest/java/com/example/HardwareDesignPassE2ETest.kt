package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.HardwareTheme
import com.example.ui.design.AcTokens
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end on-device UI test for Hardware Design System v3.2:
 * 1. Spark K.O. II 3x2 tone pads, OP-1 4-key Recorder row (Alt B keyboard tile), and recessed OLED toast.
 * 2. Identity-first Settings: enshrined top-level Talking Head Photo bank + relocated bottom Chassis Finish.
 * 3. Cut maximized monitor + knurled grip + white OP-1 5-key transport row + Backdrop 3D square fader & TX-6 switches.
 */
@RunWith(AndroidJUnit4::class)
class HardwareDesignPassE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun hardwareDesignPassControlsAndPersistenceWorkEndToEnd() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AircheckApplication
        val profileStore = app.container.profileStore

        runBlocking {
            profileStore.setHardwareTheme(HardwareTheme.LIGHT)
            profileStore.setVoicePace(1.0f)
            profileStore.setVoiceExpressiveness(0.35f)
        }
        composeRule.waitForIdle()

        // 1. Spark: K.O. II tone pad + OP-1 4-key Recorder row (HOLD | Play | Stop | Type Alt B).
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("cs_spark_root").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cs_tone_hot_take").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cs_tone_hot_take").assertIsSelected()

        composeRule.onNodeWithTag("cs_recorder_grille").assertIsDisplayed()
        composeRule.onNodeWithTag("cs_recorder_waveform").assertIsDisplayed()
        composeRule.onNodeWithTag("cs_seed_hold_record").assertIsDisplayed()
        composeRule.onNodeWithTag("cs_type_instead").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("cs_typed_note_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cs_typed_note_close").performClick()
        composeRule.waitForIdle()

        // 2. Open Settings -> verify enshrined Talking Head Photo bank at top + relocated Chassis Finish at bottom.
        composeRule.onNodeWithTag("cs_spark_settings").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("system_deck_lazy_list").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("settings_photo_bank").assertIsDisplayed()

        // Verify Voice Model Tuning (Pace + Expressiveness faders persist end-to-end).
        composeRule.onNodeWithTag("system_deck_lazy_list")
            .performScrollToNode(hasTestTag("voice_tuning_panel"))
        composeRule.onNodeWithTag("voice_scrub_pace_inc").performClick()
        composeRule.onNodeWithTag("voice_scrub_expr_inc").performClick()
        composeRule.waitUntil(5_000L) {
            val cur = runBlocking { profileStore.current() }
            kotlin.math.abs(cur.voicePace - 1.05f) < 0.01f &&
                kotlin.math.abs(cur.voiceExpressiveness - 0.40f) < 0.01f
        }
        composeRule.onNodeWithTag("voice_scrub_pace_dec").performClick()
        composeRule.onNodeWithTag("voice_scrub_expr_dec").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("system_deck_lazy_list")
            .performScrollToNode(hasTestTag("hardware_theme_card"))
        composeRule.onNodeWithTag("hardware_theme_dark").performClick()
        composeRule.waitForIdle()

        assertTrue("AcTokens should switch to dark Stealth Black palette", AcTokens.isDark)
        composeRule.onNodeWithTag("system_deck_lazy_list")
            .performScrollToNode(hasTestTag("hardware_theme_card"))
        composeRule.onNodeWithTag("hardware_theme_dark").assertIsSelected()
        composeRule.waitUntil(5_000L) {
            runBlocking { profileStore.current().hardwareTheme == HardwareTheme.DARK }
        }
        assertEquals(HardwareTheme.DARK, runBlocking { profileStore.current().hardwareTheme })

        composeRule.onNodeWithTag("system_deck_lazy_list")
            .performScrollToNode(hasTestTag("rig_connection_status_label"))
        composeRule.onNodeWithTag("rig_connection_status_label").assertIsDisplayed()

        // Restore Light Aluminum finish and verify persistence.
        composeRule.onNodeWithTag("system_deck_lazy_list")
            .performScrollToNode(hasTestTag("hardware_theme_card"))
        composeRule.onNodeWithTag("hardware_theme_light").performClick()
        composeRule.waitForIdle()
        assertFalse("AcTokens should return to Light palette", AcTokens.isDark)
        composeRule.waitUntil(5_000L) {
            runBlocking { profileStore.current().hardwareTheme == HardwareTheme.LIGHT }
        }

        // 3. Close Settings -> 02 PICTURE -> verify live portrait frame, perturb field, & faders -> 03 CUT -> Overlays.
        composeRule.onNodeWithTag("close_system_deck_button").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("cs_crumb_2").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cs_crumb_2").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("cs_backdrop_root").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cs_backdrop_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("cs_picture_photo_bank").assertIsDisplayed()
        composeRule.onNodeWithTag("cs_perturb_prompt").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cs_scrub_ev").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cs_scrub_ev_inc").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cs_scrub_ev_dec").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cs_look_grain").performScrollTo().assertIsDisplayed()

        // 4. Advance to 03 CUT -> verify maximized monitor, knurled grip & white OP-1 transport keys -> Overlays.
        composeRule.onNodeWithTag("cs_crumb_3").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("cs_cut_monitor").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cs_cut_monitor").assertIsDisplayed()
        composeRule.onNodeWithTag("cs_cut_player_grip", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("cs_cut_captions").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cs_cut_captions").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("cs_cut_look").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("cs_newsroom_root").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
