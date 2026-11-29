package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.CorePipelineSession
import com.example.data.CorePipelineStage
import com.example.data.CoreStoryClause
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end on-device UI test verifying:
 * 1. Pressing Back from 02 CUT -> 01 SPARK and pressing Back again on 01 SPARK never wipes an active storyline.
 * 2. 02 CUT never renders an audio-only still-photo + waveform/spindle player when only TTS exists,
 *    and collapses the primary action to a single "render video" button.
 */
@RunWith(AndroidJUnit4::class)
class StorylineBackAndUnifiedRenderE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun backPreservesStorylineAndCutUsesUnifiedRenderFlow() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AircheckApplication
        val repo = app.container.localRepo

        // Wait for 01 SPARK to load.
        composeRule.waitUntil(8_000L) {
            composeRule.onAllNodesWithTag("cs_spark_root").fetchSemanticsNodes().isNotEmpty()
        }

        // Ensure we have an active storyline on 01 SPARK (if currently empty, type an idea via the real UI).
        if (composeRule.onAllNodesWithTag("cs_type_instead").fetchSemanticsNodes().isNotEmpty()) {
            composeRule.onNodeWithTag("cs_type_instead").performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodesWithTag("cs_voice_note_editor").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("cs_voice_note_editor")
                .performTextReplacement("Apple just doubled memory bandwidth on M5 chips.")
            Espresso.closeSoftKeyboard()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("cs_typed_note_submit").assertIsEnabled().performClick()
            composeRule.waitUntil(8_000L) {
                composeRule.onAllNodesWithTag("cs_spark_new_idea").fetchSemanticsNodes().isNotEmpty()
            }
        }
        composeRule.onNodeWithTag("cs_spark_new_idea").assertIsDisplayed()

        // Seed a TTS-only CorePipelineSession (audio done, no talking-head/final video yet).
        val ttsOnlySession = CorePipelineSession(
            id = "e2e-tts-only",
            scriptId = "e2e-storyline-guard",
            title = "M5 bandwidth",
            stage = CorePipelineStage.TTS,
            clauses = listOf(
                CoreStoryClause(
                    id = "c1",
                    spokenText = "Apple quietly doubled memory bandwidth on M5.",
                    startMs = 0L,
                    endMs = 3_000L
                )
            ),
            ttsVoiceSha = "deadbeef0123456789",
            ttsAudioUrl = "https://example.invalid/tts.wav",
            ttsDurationMs = 3_000L,
            waveformPeaks = listOf(0.2f, 0.8f, 0.5f, 0.9f, 0.3f),
            voicedClauseTexts = listOf("Apple quietly doubled memory bandwidth on M5."),
            updatedAtMillis = System.currentTimeMillis() + 5_000L
        )
        runBlocking { repo.saveCorePipelineSession(ttsOnlySession) }

        // Navigate to 03 CUT via step header (`01 SPARK · 02 PICTURE · 03 CUT`).
        composeRule.onNodeWithTag("cs_crumb_3").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("cs_cut_monitor").fetchSemanticsNodes().isNotEmpty()
        }

        // Verify CutScreen does NOT show audio-only still-photo visualizer or play button,
        // and uses the single unified "render video" primary button.
        assertTrue(
            "Audio-only TP-7 spindle visualizer must not be rendered",
            composeRule.onAllNodesWithTag("cs_cut_tp7_spindle").fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            "Overlay play button must not appear when no video exists yet",
            composeRule.onAllNodesWithTag("cs_cut_play").fetchSemanticsNodes().isEmpty()
        )
        composeRule.onNodeWithTag("cs_cut_well_play").assertIsNotEnabled()
        composeRule.onNodeWithTag("cs_cut_monitor_placeholder", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("cs_cut_monitor_mode", useUnmergedTree = true).assertTextContains("9:16")
        composeRule.onNodeWithTag("cs_cut_primary").assertIsDisplayed().assertTextContains("render video")

        // Press Back from 02 CUT -> returns to 01 SPARK with storyline intact.
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("cs_spark_root").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cs_spark_new_idea").assertIsDisplayed()

        // Press Back AGAIN on 01 SPARK -> must NOT wipe the storyline (no return to empty recorder).
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("cs_spark_new_idea").assertIsDisplayed()
        assertTrue(
            "Accidental Back must not wipe storyline back to empty recorder",
            composeRule.onAllNodesWithTag("cs_recorder_grille").fetchSemanticsNodes().isEmpty()
        )
    }
}
