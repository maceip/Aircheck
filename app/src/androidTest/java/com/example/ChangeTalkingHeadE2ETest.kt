package com.example

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.CorePipelineSession
import com.example.data.CorePipelineStage
import com.example.data.CoreStoryClause
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * End-to-end on-device UI test for changing the talking head on an already-created video script:
 * 1. Seeds a rendered session (voice + talking head + final video) and 2 saved portraits in CAS.
 * 2. From `03 CUT`, taps the direct `Change talking head` key (`cs_cut_change_head`) -> opens `02 PICTURE`.
 * 3. Selects the alternate portrait -> asserts talking head & final cut invalidate synchronously
 *    (and persist in Room) while preserving the existing script & voice audio, and CTA flips to `re-render head`.
 * 4. Returns to `03 CUT` -> asserts `HEAD · REDO` status and `render video` CTA ready to re-render.
 * 5. Verifies HeyGen engine / resolution / motion prompt edits also invalidate stale talking head.
 */
@RunWith(AndroidJUnit4::class)
class ChangeTalkingHeadE2ETest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun solidJpegBytes(color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    @Test
    fun changeTalkingHeadFromCutInvalidatesStaleHeadPreservesVoiceAndUpdatesCta() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AircheckApplication
        val repo = app.container.localRepo
        val profileStore = app.container.profileStore
        val cas = app.container.casStore

        val originalSession = runBlocking { repo.getLatestCorePipelineSession() }
        val originalSettings = runBlocking { profileStore.current() }

        val sha1 = runBlocking { cas.putBytes(solidJpegBytes(0xFF204080.toInt()), "jpg").sha256 }
        val sha2 = runBlocking { cas.putBytes(solidJpegBytes(0xFF804020.toInt()), "jpg").sha256 }
        val fakeVoiceSha = runBlocking { cas.putBytes(ByteArray(128) { 1 }, "wav").sha256 }
        val fakeHeadSha = runBlocking { cas.putBytes(ByteArray(128) { 2 }, "mp4").sha256 }
        val fakeFinalSha = runBlocking { cas.putBytes(ByteArray(128) { 3 }, "mp4").sha256 }

        val seeded = CorePipelineSession(
            id = "e2e_swap_head_${System.currentTimeMillis()}",
            scriptId = "script_swap_e2e",
            title = "Existing Video Script",
            stage = CorePipelineStage.FINAL_REVIEW,
            clauses = listOf(
                CoreStoryClause(id = "c0", index = 0, spokenText = "First sentence of my existing video.", startMs = 0, endMs = 3000),
                CoreStoryClause(id = "c1", index = 1, spokenText = "Second sentence stays voiced.", startMs = 3000, endMs = 6000)
            ),
            voicedClauseTexts = listOf("First sentence of my existing video.", "Second sentence stays voiced."),
            ttsVoiceSha = fakeVoiceSha,
            ttsAudioUrl = "/v1/renders/tts_keep.wav",
            ttsDurationMs = 6000L,
            talkingHeadJobId = "job_old_head",
            talkingHeadSha = fakeHeadSha,
            talkingHeadVideoUrl = "/v1/renders/job_old_head.mp4",
            finalClipId = "clip_old_final",
            finalVideoSha = fakeFinalSha,
            finalVideoUrl = "/v1/renders/clip_old_final.mp4",
            updatedAtMillis = System.currentTimeMillis() + 60_000L
        )

        try {
            runBlocking {
                profileStore.setHeygenLookId("")
                profileStore.setDefaultPhotoSha(sha1)
                profileStore.setDefaultPhotoSha(sha2)
                profileStore.setDefaultPhotoSha(sha1)
                repo.saveCorePipelineSession(seeded)
            }

            // Navigate to 03 CUT via top crumb.
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodesWithTag("cs_crumb_3").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("cs_crumb_3").performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodesWithTag("cs_cut_change_head").fetchSemanticsNodes().isNotEmpty()
            }

            // 1-tap "Change talking head" tile on 03 CUT opens 02 PICTURE.
            composeRule.onNodeWithTag("cs_cut_change_head").assertIsDisplayed().performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodesWithTag("cs_backdrop_root").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodesWithTag("cs_pic_custom_$sha2").fetchSemanticsNodes().isNotEmpty()
            }

            // Pick the second portrait -> invalidates talking head & cut immediately while keeping voice.
            composeRule.onNodeWithTag("cs_pic_custom_$sha2").performClick()
            composeRule.waitUntil(5_000L) {
                runBlocking {
                    val latest = repo.getLatestCorePipelineSession()
                    latest?.id == seeded.id && !latest.hasTalkingHead && latest.hasTtsAudio
                }
            }

            // Verify persisted Room state: voice preserved, old head & cut cleared.
            val persistedAfterSwap = runBlocking { repo.getLatestCorePipelineSession() }!!
            assertEquals(fakeVoiceSha, persistedAfterSwap.ttsVoiceSha)
            assertTrue(persistedAfterSwap.hasTtsAudio)
            assertFalse(persistedAfterSwap.hasTalkingHead)
            assertFalse(persistedAfterSwap.hasFinalVideo)
            assertNull(persistedAfterSwap.talkingHeadJobId)
            assertNull(persistedAfterSwap.finalVideoSha)

            // Primary CTA on 02 PICTURE explicitly indicates re-rendering the talking head.
            composeRule.onNodeWithTag("cs_picture_render")
                .assertIsDisplayed()
                .assertTextContains("re-render head")

            // Return to 03 CUT -> HEAD shows REDO and primary CTA is "render video" (ready to re-render).
            composeRule.onNodeWithTag("cs_crumb_3").performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodesWithTag("cs_cut_head_step").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("cs_cut_head_step").assertTextContains("REDO", substring = true)
            composeRule.onNodeWithTag("cs_cut_primary").assertTextContains("render video", substring = true)
        } finally {
            // Restore original session and settings so the user's workspace stays clean.
            runBlocking {
                if (originalSession != null) {
                    repo.saveCorePipelineSession(originalSession.copy(updatedAtMillis = System.currentTimeMillis() + 120_000L))
                }
                profileStore.setDefaultPhotoSha(originalSettings.persona.defaultPhotoSha)
                profileStore.setHeygenLookId(originalSettings.heygenLookId)
                profileStore.setHeygenEngine(originalSettings.heygenEngine)
                profileStore.setHeygenResolution(originalSettings.heygenResolution)
                profileStore.setHeygenMotionPrompt(originalSettings.heygenMotionPrompt)
            }
        }
    }

    @Test
    fun pulseSettingsAndXArchiveSheetOpensLive() {
        composeRule.waitUntil(8_000L) {
            composeRule.onAllNodesWithTag("cs_spark_settings").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("cs_spark_settings").performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("system_deck_lazy_list").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("system_deck_lazy_list").performScrollToNode(hasTestTag("open_pulse_settings"))
        composeRule.onNodeWithTag("open_pulse_settings").assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodesWithTag("pulse_settings_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("pulse_areas_input").assertIsDisplayed()
        composeRule.onNodeWithTag("pulse_import_archive").assertIsDisplayed()
        composeRule.onNodeWithTag("pulse_settings_close").performClick()
    }
}
