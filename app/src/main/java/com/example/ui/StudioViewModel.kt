package com.example.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AircheckApplication
import com.example.appfunctions.AppFunctionAvailabilitySync
import com.example.data.BrandChannel
import com.example.data.BreakingNewsStyle
import com.example.data.BrollSegmentMode
import com.example.data.ClipCardRow
import com.example.data.ClipRecord
import com.example.data.ClipTransitionType
import com.example.data.CorePipelineSession
import com.example.data.CoreRenderOptions
import com.example.data.NewsroomLook
import com.example.engine.CoreStageWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.CorePipelineStage
import com.example.data.CoreStoryClause
import com.example.data.ExportState
import com.example.data.LastVideoSummary
import com.example.data.OverlayObjectKind
import com.example.data.RenderJobStatus
import com.example.data.SavedNewsroomOverlay
import com.example.data.ScriptBeat
import com.example.data.ScriptProject
import com.example.data.VoiceSource
import com.example.data.estimateDurationSeconds
import com.example.data.gateway.MacRigRenderGateway
import com.example.data.gateway.RemoteRenderSummary
import com.example.data.gateway.StudioRigOptions
import com.example.data.local.AircheckLocalRepository
import com.example.data.local.AircheckProfileStore
import com.example.data.local.CasMediaStore
import com.example.data.local.DEFAULT_MAC_RIG_LAN_URL
import com.example.data.local.StudioSettings
import com.example.draft.ShotSpec
import com.example.draft.ShotType
import com.example.engine.AircheckPlayerController
import com.example.engine.CoreStoryPipelineCoordinator
import com.example.engine.VoiceModelCareManager
import com.example.engine.VoiceQualityReport
import com.example.engine.VoiceStorageSnapshot
import com.example.graph.LocalGraphDatabase
import com.example.ui.a2ui.AircheckA2uiController
import com.example.ui.a2ui.NewsroomA2uiAction
import com.voicestudio.edl.OtaBundleState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

enum class RigConnectionStatus {
    IDLE,
    CHECKING,
    ONLINE,
    ERROR
}

data class RigHealthUiState(
    val status: RigConnectionStatus = RigConnectionStatus.IDLE,
    val resolvedUrl: String = DEFAULT_MAC_RIG_LAN_URL,
    val loraVersion: Int = 0,
    val bundleVersion: String? = null,
    val pendingPreferences: Int = 0,
    val renderBridgeAvailable: Boolean = false,
    val errorMessage: String? = null
)

data class StudioUiState(
    val projects: List<ScriptProject> = emptyList(),
    val activeProject: ScriptProject = ScriptProject(voiceSource = VoiceSource.ENROLLED_VOICE_CLONE),
    val clipCards: List<ClipCardRow> = emptyList(),
    val remoteThumbUrls: Map<String, String> = emptyMap(),
    val settings: StudioSettings = StudioSettings(),
    val casTotalBytes: Long = 0L,
    val isEnqueuingRender: Boolean = false,
    val exportState: ExportState = ExportState.IDLE,
    val pendingShareIntent: Intent? = null,
    val liveNavToClipId: String? = null,
    val openCorePipelineEvent: Boolean = false,
    val corePipelineSession: CorePipelineSession = CorePipelineSession(),
    val savedOverlays: List<SavedNewsroomOverlay> = emptyList(),
    val isCoreStageBusy: Boolean = false,
    val coreStageProgress: Float = 0f,
    val coreStageStatusLabel: String? = null,
    val coreStageOp: String? = null,
    val isRecordingCoreVoiceover: Boolean = false,
    val coreVoiceoverRmsLevel: Float = 0f,
    val newsroomLooks: List<NewsroomLook> = emptyList(),
    val isGeneratingBackdrop: Boolean = false,
    val isPerturbingPortrait: Boolean = false,
    val perturbStatusLabel: String? = null,
    val isAuditioningVoice: Boolean = false,
    val isRecordingCustomVoiceRef: Boolean = false,
    val isGeneratingOverlaySet: Boolean = false,
    val isDetectingSilence: Boolean = false,
    val generatingBrollClauseIndices: Set<Int> = emptySet(),
    val uploadingBrollClauseIndices: Set<Int> = emptySet(),
    /** Timeline B-roll segments (not linked to a sentence) with a still generating / media uploading. */
    val generatingBrollSegmentIds: Set<String> = emptySet(),
    val uploadingBrollSegmentIds: Set<String> = emptySet(),
    val coreUndoDepth: Int = 0,
    val lastUndoLabel: String? = null,
    val errorMessage: String? = null,
    val statusNotice: String? = null,
    val toastMessage: String? = null,
    val lastCompletedVideo: LastVideoSummary? = null,
    val isRefreshingHeadline: Boolean = false,
    val otaBundleState: OtaBundleState = OtaBundleState(),
    val rigHealth: RigHealthUiState = RigHealthUiState(),
    val studioRigOptions: StudioRigOptions? = null,
    val isLoadingStudioOptions: Boolean = false,
    val studioOptionsError: String? = null,
    val voiceStorageSnapshot: VoiceStorageSnapshot? = null,
    val voiceQualityReport: VoiceQualityReport? = null,
    val isCheckingVoiceQuality: Boolean = false,
    val isVerifyingVoiceFiles: Boolean = false,
    val isRecordingVoiceCareSample: Boolean = false,
    val isInstallingRemotion: Boolean = false,
    val remotionStatusMessage: String = "Remotion has not been used yet."
) {
    val isRemotionUnused: Boolean
        get() = settings.remotionUsedCount <= 0 &&
            settings.providers.packageProviderId != "mac_rig_remotion"
}

/** An X post chosen with "show post" in 02 SCRIPT, burned into the cut as a quote card. */
data class PostCardSource(val handle: String, val tweetId: String, val snippet: String)

/** Derives the tiny 4-LED status cluster (RIG · VOX · HEAD · CUT) from live pipeline state. */
fun pipelineLedStateFor(state: StudioUiState): com.example.ui.clipstudio.PipelineLedState {
    val session = state.corePipelineSession
    val busy = state.isCoreStageBusy
    val op = state.coreStageOp
    val voiceDone = !session.ttsVoiceSha.isNullOrBlank() && session.unsyncedClauseIndices.isEmpty()
    val headDone = !session.talkingHeadSha.isNullOrBlank() && session.unsyncedClauseIndices.isEmpty()
    val cutDone = !session.finalVideoSha.isNullOrBlank()
    val voiceWorking = busy && (
        op == CoreStageWorker.OP_TTS ||
            op == CoreStageWorker.OP_RESYNC ||
            (op == CoreStageWorker.OP_RENDER_VIDEO && !voiceDone)
        )
    val headWorking = busy && (
        op == CoreStageWorker.OP_HEAD ||
            (op == CoreStageWorker.OP_RESYNC && voiceDone) ||
            (op == CoreStageWorker.OP_RENDER_VIDEO && voiceDone && !headDone)
        )
    val cutWorking = busy && (
        op == CoreStageWorker.OP_CUT ||
            (op == CoreStageWorker.OP_RENDER_VIDEO && voiceDone && headDone)
        )
    fun led(done: Boolean, working: Boolean): com.example.ui.clipstudio.LedState = when {
        working -> com.example.ui.clipstudio.LedState.WORKING
        done -> com.example.ui.clipstudio.LedState.READY
        else -> com.example.ui.clipstudio.LedState.IDLE
    }
    val rig = when (state.rigHealth.status) {
        RigConnectionStatus.ONLINE -> com.example.ui.clipstudio.LedState.READY
        RigConnectionStatus.CHECKING -> com.example.ui.clipstudio.LedState.WORKING
        RigConnectionStatus.ERROR -> com.example.ui.clipstudio.LedState.ERROR
        RigConnectionStatus.IDLE -> com.example.ui.clipstudio.LedState.IDLE
    }
    return com.example.ui.clipstudio.PipelineLedState(
        rig = rig,
        voice = led(voiceDone, voiceWorking),
        head = led(headDone, headWorking),
        cut = led(cutDone, cutWorking)
    )
}

class StudioViewModel internal constructor(
    application: Application,
    localRepoOverride: AircheckLocalRepository? = null,
    profileStoreOverride: AircheckProfileStore? = null,
    casStoreOverride: CasMediaStore? = null,
    macRigGatewayOverride: MacRigRenderGateway? = null,
    localGraphDatabaseOverride: LocalGraphDatabase? = null
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        localRepoOverride = null
    )

    private val container = (application as AircheckApplication).container
    private val localRepo: AircheckLocalRepository = localRepoOverride ?: container.localRepo
    private val profileStore: AircheckProfileStore = profileStoreOverride ?: container.profileStore
    val casStore: CasMediaStore = casStoreOverride ?: container.casStore
    val playerController: AircheckPlayerController = container.playerController
    private val clipExporter = container.clipExporter
    private val macRigGateway: MacRigRenderGateway = macRigGatewayOverride ?: container.macRigGateway
    private val localGraphDatabase: LocalGraphDatabase = localGraphDatabaseOverride ?: container.localGraphDatabase
    private val otaBundleSyncManager = container.otaBundleSyncManager
    val voiceModelCareManager: VoiceModelCareManager = container.voiceModelCareManager
    private val pipelineLogger = container.pipelineLogger
    private val corePipelineCoordinator: CoreStoryPipelineCoordinator =
        if (localRepoOverride != null || casStoreOverride != null || macRigGatewayOverride != null || profileStoreOverride != null) {
            CoreStoryPipelineCoordinator(
                localRepo = localRepo,
                casStore = casStore,
                macRigGateway = macRigGateway,
                profileStore = profileStore
            )
        } else {
            container.corePipelineCoordinator
        }
    private val onDevicePromptEngine = container.onDevicePromptEngine
    private val vadAudioEngine = container.vadAudioEngine

    private val _uiState = MutableStateFlow(StudioUiState())
    val uiState: StateFlow<StudioUiState> = _uiState.asStateFlow()

    /**
     * Serializes every Studio write to Room (session and looks). Callers join this FIFO mutex
     * before their first suspension, so writes run in call order.
     */
    private val studioSaveMutex = Mutex()

    val a2uiController: AircheckA2uiController = AircheckA2uiController(
        context = application,
        scope = viewModelScope,
        onAction = ::handleNewsroomA2uiAction
    )

    private var rigHealthCheckJob: Job? = null
    private val scriptSaveMutex = Mutex()
    private var initializedProject = false
    private var didInitialAutoHealthCheck = false

    init {
        a2uiController.syncNewsroomSurface(
            remotionUnused = true,
            statusMessage = _uiState.value.remotionStatusMessage
        )

        viewModelScope.launch {
            profileStore.settingsFlow.collect { settings ->
                val remotionUnused = settings.remotionUsedCount <= 0 &&
                    settings.providers.packageProviderId != "mac_rig_remotion"
                val nextRemotionMsg = when {
                    !remotionUnused -> "Remotion active (${settings.remotionUsedCount} uses). Save reusable overlays for News Briefs."
                    settings.remotionInstallRequested -> "Install requested (${settings.remotionInstallNote}); waiting on studio rig."
                    else -> "Remotion has not been used yet."
                }
                _uiState.update {
                    it.copy(
                        settings = settings,
                        remotionStatusMessage = nextRemotionMsg
                    )
                }
                val activeProj = _uiState.value.activeProject
                a2uiController.syncNewsroomSurface(
                    remotionUnused = remotionUnused,
                    statusMessage = nextRemotionMsg,
                    defaultHeadline = activeProj.stageConfig.chyronHeadline.ifBlank { activeProj.title },
                    defaultSubline = activeProj.stageConfig.chyronSubline.ifBlank { "AIRCHECK NEWS BRIEF" },
                    defaultBriefTopic = activeProj.ideaSpark
                )
                if (!didInitialAutoHealthCheck) {
                    didInitialAutoHealthCheck = true
                    testMacRigConnection(settings.tailscaleRigUrl)
                }
            }
        }

        viewModelScope.launch {
            casStore.totalBytesFlow.collect { bytes ->
                _uiState.update { it.copy(casTotalBytes = bytes) }
            }
        }

        viewModelScope.launch {
            var lastUiEmitMs = 0L
            vadAudioEngine.liveRmsLevel.collect { rms ->
                val nowMs = System.currentTimeMillis()
                if (rms != 0f && nowMs - lastUiEmitMs < 100L) return@collect
                lastUiEmitMs = nowMs
                _uiState.update { state ->
                    if (state.isRecordingCoreVoiceover || rms == 0f) {
                        state.copy(coreVoiceoverRmsLevel = rms)
                    } else {
                        state
                    }
                }
            }
        }

        viewModelScope.launch {
            localRepo.clipCards.collect { cards ->
                _uiState.update { it.copy(clipCards = cards) }
                recomputeLastCompletedVideo(cards)
            }
        }

        viewModelScope.launch {
            localRepo.savedNewsroomOverlays.collect { overlays ->
                _uiState.update { it.copy(savedOverlays = overlays) }
            }
        }

        viewModelScope.launch {
            localRepo.newsroomLooks.collect { looks ->
                _uiState.update { it.copy(newsroomLooks = looks) }
            }
        }

        viewModelScope.launch {
            localRepo.latestCorePipelineSession.collect { session ->
                if (session != null) {
                    _uiState.update { current ->
                        if (session.updatedAtMillis >= current.corePipelineSession.updatedAtMillis ||
                            current.corePipelineSession.clauses.isEmpty()
                        ) {
                            current.copy(corePipelineSession = session)
                        } else {
                            current
                        }
                    }
                }
            }
        }

        viewModelScope.launch {
            localRepo.scripts.collect { savedProjects ->
                if (!initializedProject) {
                    initializedProject = true
                    if (savedProjects.isEmpty()) {
                        val initial = ScriptProject(voiceSource = VoiceSource.ENROLLED_VOICE_CLONE)
                        localRepo.saveScript(initial)
                        _uiState.update { it.copy(projects = listOf(initial), activeProject = initial) }
                    } else {
                        val preferredId = _uiState.value.settings.activeScriptId
                        val chosen = savedProjects.firstOrNull { it.id == preferredId } ?: savedProjects.first()
                        _uiState.update { it.copy(projects = savedProjects, activeProject = chosen) }
                    }
                } else {
                    val currentActive = _uiState.value.activeProject
                    val fromRoom = savedProjects.firstOrNull { it.id == currentActive.id }
                    val updatedActive = when {
                        fromRoom != null && fromRoom.updatedAtMillis >= currentActive.updatedAtMillis -> fromRoom
                        fromRoom != null -> currentActive
                        else -> savedProjects.firstOrNull() ?: currentActive
                    }
                    _uiState.update { it.copy(projects = savedProjects, activeProject = updatedActive) }
                }
            }
        }

        viewModelScope.launch {
            otaBundleSyncManager.bundleState.collect { otaState ->
                _uiState.update { it.copy(otaBundleState = otaState) }
                AppFunctionAvailabilitySync.syncDynamicFunctionStates(
                    context = getApplication(),
                    isMacRigOnline = _uiState.value.rigHealth.status == RigConnectionStatus.ONLINE,
                    isLocalVoiceBundleReady = otaState.status == com.voicestudio.edl.OtaBundleStatus.READY
                )
            }
        }

        refreshVoiceModelCare(verifyChecksums = false)
        observeBackgroundStages()
    }

    private fun handleNewsroomA2uiAction(action: NewsroomA2uiAction) {
        when (action) {
            is NewsroomA2uiAction.AskInstallRemotion -> {
                requestRemotionInstall(
                    userRequest = action.userPrompt,
                    enableBrollPopups = action.enableBrollPopups
                )
            }

            is NewsroomA2uiAction.GenerateAiOverlayBrief -> {
                generateAiOverlayOnNewsroomPage(action.briefTopic)
            }

            is NewsroomA2uiAction.SaveOverlayObject -> {
                saveNewsroomOverlayObject(
                    kind = action.kind,
                    headline = action.headline,
                    subline = action.subline,
                    calloutStat = action.calloutStat,
                    durationSec = action.durationSec,
                    a2uiComponentsJson = action.a2uiComponentsJson
                )
            }
        }
    }

    fun requestRemotionInstall(
        userRequest: String,
        enableBrollPopups: Boolean = true
    ) {
        val cleanPrompt = userRequest.trim().ifBlank {
            AircheckA2uiController.DEFAULT_REMOTION_INSTALL_PROMPT
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isInstallingRemotion = true,
                    errorMessage = null,
                    remotionStatusMessage = "Requesting Remotion setup…"
                )
            }
            a2uiController.syncNewsroomSurface(
                remotionUnused = _uiState.value.isRemotionUnused,
                statusMessage = "Requesting Remotion setup…"
            )
            val persisted = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
            val rigUrl = persisted.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
            val result = runCatching {
                macRigGateway.requestRemotionInstall(
                    rigBaseUrl = rigUrl,
                    userRequest = cleanPrompt,
                    enableBrollPopups = enableBrollPopups
                )
            }
            result.onSuccess { res ->
                profileStore.recordRemotionInstallRequest(
                    userNote = cleanPrompt,
                    installedOnRig = res.installed
                )
                val updatedSettings = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
                val statusMsg = if (res.installed) {
                    "Remotion ${res.remotionVersion ?: "ready"} installed for speaking pop-ups & B-roll."
                } else {
                    "Remotion install request recorded; Remotion worker not yet installed on rig."
                }
                _uiState.update {
                    it.copy(
                        settings = updatedSettings,
                        isInstallingRemotion = false,
                        statusNotice = statusMsg,
                        remotionStatusMessage = statusMsg
                    )
                }
                val activeProj = _uiState.value.activeProject
                a2uiController.syncNewsroomSurface(
                    remotionUnused = !res.installed,
                    statusMessage = statusMsg,
                    defaultHeadline = activeProj.stageConfig.chyronHeadline.ifBlank { activeProj.title },
                    defaultSubline = activeProj.stageConfig.chyronSubline.ifBlank { "AIRCHECK NEWS BRIEF" },
                    defaultBriefTopic = activeProj.ideaSpark
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
                profileStore.recordRemotionInstallRequest(
                    userNote = cleanPrompt,
                    installedOnRig = false
                )
                val updatedSettings = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
                val honestMsg = "Install request saved on phone; studio server unreachable (${err.localizedMessage ?: "offline"})."
                _uiState.update {
                    it.copy(
                        settings = updatedSettings,
                        isInstallingRemotion = false,
                        errorMessage = honestMsg,
                        remotionStatusMessage = honestMsg
                    )
                }
                a2uiController.syncNewsroomSurface(
                    remotionUnused = true,
                    statusMessage = honestMsg
                )
            }
        }
    }

    /**
     * Generates AI-authored overlay fields on the optional Newsroom Overlay Studio page:
     * tries on-device Gemini Nano (`OnDevicePromptEngine`) first if installed, otherwise queries
     * Mac Studio `POST /v1/ai-assist` (`mode = "generate_overlay_brief"`). Reports honest status if offline.
     */
    fun generateAiOverlayOnNewsroomPage(briefTopic: String) {
        val cleanTopic = briefTopic.trim().ifBlank {
            _uiState.value.corePipelineSession.fullStoryText.ifBlank {
                _uiState.value.activeProject.ideaSpark.trim()
            }
        }
        if (cleanTopic.isEmpty()) {
            val msg = "Enter a news brief topic before generating an AI overlay."
            _uiState.update { it.copy(errorMessage = msg) }
            a2uiController.syncNewsroomSurface(remotionUnused = false, statusMessage = msg)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(errorMessage = null) }
            a2uiController.syncNewsroomSurface(
                remotionUnused = false,
                statusMessage = "Generating AI overlay draft…"
            )

            val onDeviceResult = onDevicePromptEngine.generateBroadcastPackaging(cleanTopic)
            if (onDeviceResult.isSuccess) {
                val pkg = onDeviceResult.getOrThrow()
                val msg = "Generated on-device AI overlay — review and click Save Overlay."
                a2uiController.updateOverlayDraftFields(
                    headline = pkg.chyronHeadline,
                    subline = pkg.chyronSubline,
                    calloutStat = pkg.primaryAngleLabel,
                    statusMessage = msg
                )
                _uiState.update { it.copy(statusNotice = msg) }
                return@launch
            }

            val persisted = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
            val rigUrl = persisted.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
            val remoteRes = runCatching {
                val health = macRigGateway.resolveAndCheckHealth(rigUrl)
                macRigGateway.generateAiOverlayBrief(health.resolvedUrl, cleanTopic)
            }
            remoteRes.onSuccess { brief ->
                val msg = "AI overlay draft generated — review and save for News Briefs."
                a2uiController.updateOverlayDraftFields(
                    headline = brief.headline,
                    subline = brief.subline,
                    calloutStat = brief.calloutStat,
                    statusMessage = msg
                )
                _uiState.update { it.copy(statusNotice = msg) }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val honestMsg = "AI overlay service offline (${err.localizedMessage ?: "unreachable"}) — edit overlay fields directly and save."
                _uiState.update { it.copy(errorMessage = honestMsg) }
                a2uiController.syncNewsroomSurface(remotionUnused = false, statusMessage = honestMsg)
            }
        }
    }

    fun saveNewsroomOverlayObject(
        kind: OverlayObjectKind,
        headline: String,
        subline: String,
        calloutStat: String,
        durationSec: Int = 4,
        a2uiComponentsJson: String = "",
        breakingStyle: BreakingNewsStyle = _uiState.value.corePipelineSession.renderOptions.breakingStyle
    ) {
        val cleanHeadline = headline.trim()
        if (cleanHeadline.isEmpty()) {
            val msg = "Enter an overlay headline before saving."
            _uiState.update { it.copy(errorMessage = msg) }
            a2uiController.syncNewsroomSurface(remotionUnused = false, statusMessage = msg)
            return
        }
        val cleanSubline = subline.trim()
        val cleanStat = calloutStat.trim()
        val jsonPayload = a2uiComponentsJson.ifBlank {
            AircheckA2uiController.serializeOverlayAsA2uiComponentsJson(
                headline = cleanHeadline,
                subline = cleanSubline,
                calloutStat = cleanStat
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val saved = SavedNewsroomOverlay(
                kind = kind,
                breakingStyle = breakingStyle,
                headline = cleanHeadline,
                subline = cleanSubline,
                calloutStat = cleanStat,
                durationSec = durationSec.coerceIn(2, 15),
                a2uiComponentsJson = jsonPayload
            )
            localRepo.saveNewsroomOverlay(saved)
            val msg = "Saved '${saved.headline}'."
            _uiState.update {
                it.copy(
                    errorMessage = null,
                    statusNotice = msg,
                    remotionStatusMessage = msg
                )
            }
            a2uiController.syncNewsroomSurface(remotionUnused = false, statusMessage = msg)
        }
    }

    /** Creates a new broadcast overlay directly from the Newsroom Overlays Editor and optionally attaches it. */
    fun createAndAttachOverlay(
        kind: OverlayObjectKind,
        headline: String,
        subline: String,
        calloutStat: String = "",
        durationSec: Int = 4,
        breakingStyle: BreakingNewsStyle = _uiState.value.corePipelineSession.renderOptions.breakingStyle,
        attachToCut: Boolean = true
    ): SavedNewsroomOverlay? {
        val cleanHeadline = headline.trim().take(64)
        if (cleanHeadline.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter a headline before creating an overlay.") }
            return null
        }
        val cleanSubline = subline.trim().take(80)
        val cleanStat = calloutStat.trim().take(28)
        val created = SavedNewsroomOverlay(
            kind = kind,
            breakingStyle = breakingStyle,
            headline = cleanHeadline,
            subline = cleanSubline,
            calloutStat = cleanStat,
            durationSec = durationSec.coerceIn(2, 20),
            a2uiComponentsJson = AircheckA2uiController.serializeOverlayAsA2uiComponentsJson(
                headline = cleanHeadline,
                subline = cleanSubline,
                calloutStat = cleanStat
            )
        )
        _uiState.update { st ->
            st.copy(
                savedOverlays = listOf(created) + st.savedOverlays.filterNot { it.id == created.id },
                errorMessage = null,
                toastMessage = if (attachToCut) "Overlay created & attached" else "Overlay created"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            localRepo.saveNewsroomOverlay(created)
        }
        if (attachToCut) {
            val current = _uiState.value.corePipelineSession
            commitCoreEdit(
                current.copy(selectedOverlayIds = (current.selectedOverlayIds + created.id).distinct()),
                label = "Add overlay"
            )
        }
        return created
    }

    /**
     * Generates a cohesive 3-piece broadcast overlay set (`LOWER_THIRD`, `STAT_CALLOUT`, `QUOTE_BRIEF`)
     * on the studio rig (`POST /v1/ai-assist`, `mode = "generate_overlay_set"`) styled with the active
     * [BreakingNewsStyle], persists all overlays in Room, and attaches them to the active studio cut.
     */
    fun generateNewsroomOverlaySet(briefTopicOverride: String = "") {
        if (_uiState.value.isGeneratingOverlaySet) return
        val cleanTopic = briefTopicOverride.trim().ifBlank {
            _uiState.value.corePipelineSession.fullStoryText.ifBlank {
                _uiState.value.activeProject.ideaSpark.trim()
            }
        }
        if (cleanTopic.isEmpty()) {
            _uiState.update {
                it.copy(errorMessage = "Enter a brief topic or load a story before generating overlays.")
            }
            return
        }
        val activeStyle = _uiState.value.corePipelineSession.renderOptions.breakingStyle
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isGeneratingOverlaySet = true,
                    errorMessage = null,
                    statusNotice = "Generating ${activeStyle.chipLabel} overlay set on rig…"
                )
            }
            val persisted = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
            val rigUrl = persisted.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
            val remoteRes = runCatching {
                val health = macRigGateway.resolveAndCheckHealth(rigUrl)
                macRigGateway.generateAiOverlaySet(
                    rigBaseUrl = health.resolvedUrl,
                    briefPrompt = cleanTopic,
                    breakingStyle = activeStyle
                )
            }
            remoteRes.onSuccess { generatedList ->
                val savedItems = generatedList.map { item ->
                    SavedNewsroomOverlay(
                        kind = item.kind,
                        breakingStyle = item.breakingStyle,
                        headline = item.headline.trim(),
                        subline = item.subline.trim(),
                        calloutStat = item.calloutStat.trim(),
                        durationSec = item.durationSec.coerceIn(2, 15),
                        a2uiComponentsJson = AircheckA2uiController.serializeOverlayAsA2uiComponentsJson(
                            headline = item.headline.trim(),
                            subline = item.subline.trim(),
                            calloutStat = item.calloutStat.trim()
                        )
                    )
                }
                savedItems.forEach { localRepo.saveNewsroomOverlay(it) }
                val currentSession = _uiState.value.corePipelineSession
                commitCoreEdit(
                    currentSession.copy(
                        selectedOverlayIds = savedItems.map { it.id }
                    ),
                    label = "Generate overlay set"
                )
                val primary = savedItems.firstOrNull()
                val msg = "Generated ${savedItems.size} ${activeStyle.chipLabel} overlays & attached to cut."
                if (primary != null) {
                    a2uiController.updateOverlayDraftFields(
                        headline = primary.headline,
                        subline = primary.subline,
                        calloutStat = primary.calloutStat,
                        statusMessage = msg
                    )
                }
                _uiState.update {
                    it.copy(
                        isGeneratingOverlaySet = false,
                        errorMessage = null,
                        statusNotice = msg,
                        remotionStatusMessage = msg
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                val honestMsg = "Overlay set generation failed: ${err.localizedMessage ?: "rig unreachable"}."
                _uiState.update {
                    it.copy(
                        isGeneratingOverlaySet = false,
                        errorMessage = honestMsg
                    )
                }
            }
        }
    }

    fun deleteSavedNewsroomOverlay(overlayId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            localRepo.deleteNewsroomOverlay(overlayId)
            val current = _uiState.value.corePipelineSession
            if (overlayId in current.selectedOverlayIds) {
                _uiState.update {
                    it.copy(
                        corePipelineSession = it.corePipelineSession.copy(
                            selectedOverlayIds = it.corePipelineSession.selectedOverlayIds - overlayId,
                            updatedAtMillis = System.currentTimeMillis()
                        )
                    )
                }
                persistLatestSession()
            }
        }
    }

    // =========================================================================
    // Single Canonical 5-Stage Core Pipeline Actions
    // (`TTS -> Iterate on Story -> Speech to Talking Head -> Chop into B-Roll -> Final Review`)
    // =========================================================================

    /**
     * Routes any drafted story into Stage 1 (`01 TTS`) of the single canonical Core Pipeline
     * instead of bypassing straight to a one-shot clip render, mapping any SPARK/SCRIPT
     * [shotPlan] (`PIP`/`BROLL` -> `BROLL_CUTAWAY`, `CARD` -> real Room `QUOTE_BRIEF` overlay).
     */
    fun openStoryInCorePipeline(
        plainText: String,
        headline: String = "",
        postCard: PostCardSource? = null,
        shotPlan: List<List<ShotSpec>> = emptyList(),
        autoStartTts: Boolean = false,
        autoStartRender: Boolean = false
    ) {
        val clean = plainText.trim()
        if (clean.isBlank()) {
            _uiState.update {
                it.copy(errorMessage = "Write or speak a story draft before entering the Core Pipeline.")
            }
            return
        }
        val effectiveHeadline = headline.trim().ifBlank {
            clean.split('.', '!', '?').firstOrNull().orEmpty().trim().take(40)
        }
        val project = _uiState.value.activeProject
        persistProject(
            project.copy(
                title = effectiveHeadline.ifBlank { "Story Draft" },
                ideaSpark = clean,
                stageConfig = project.stageConfig.copy(
                    chyronHeadline = effectiveHeadline.ifBlank { project.stageConfig.chyronHeadline }
                ),
                beats = listOf(
                    ScriptBeat(
                        index = 0,
                        spokenText = clean,
                        durationSec = estimateDurationSeconds(clean, 8).coerceIn(4, 30)
                    )
                )
            )
        )
        viewModelScope.launch(Dispatchers.IO) {
            val rawClauses = CoreStoryPipelineCoordinator.splitStoryIntoClauses(clean)
            val mappedClauses = applyShotPlanToClauses(rawClauses, shotPlan)
            var selectedOverlayIds = emptyList<String>()
            var newlyCreatedOverlay: SavedNewsroomOverlay? = null

            if (postCard != null) {
                // "show post" in 02 SCRIPT: burn the quoted X post as a QUOTE_BRIEF card in the cut.
                val overlay = SavedNewsroomOverlay(
                    id = "ovl_x_" + postCard.tweetId.filter { it.isLetterOrDigit() }.take(24),
                    kind = OverlayObjectKind.QUOTE_BRIEF,
                    headline = "@${postCard.handle}",
                    subline = postCard.snippet.take(64),
                    calloutStat = "POST",
                    durationSec = 5,
                    a2uiComponentsJson = AircheckA2uiController.serializeOverlayAsA2uiComponentsJson(
                        headline = "@${postCard.handle}",
                        subline = postCard.snippet.take(64),
                        calloutStat = "POST"
                    )
                )
                localRepo.saveNewsroomOverlay(overlay)
                newlyCreatedOverlay = overlay
                selectedOverlayIds = listOf(overlay.id)
            } else {
                val cardShot = shotPlan.flatten().firstOrNull { it.type == ShotType.CARD }
                if (cardShot != null) {
                    val fallbackQuote = mappedClauses.lastOrNull()?.spokenText ?: effectiveHeadline
                    val quoteHeadline = sanitizeCardQuoteHeadline(
                        rawPrompt = cardShot.prompt,
                        fallbackText = fallbackQuote,
                        maxChars = 56
                    )
                    val quoteSubline = truncateOnWordBoundary(effectiveHeadline, maxChars = 56)
                    val existingOverlays = localRepo.listSavedNewsroomOverlays()
                    val existingQuote = existingOverlays.firstOrNull {
                        it.kind == OverlayObjectKind.QUOTE_BRIEF &&
                            it.headline.equals(quoteHeadline, ignoreCase = true)
                    }
                    if (existingQuote != null) {
                        selectedOverlayIds = listOf(existingQuote.id)
                    } else if (quoteHeadline.isNotEmpty()) {
                        val cardOverlay = SavedNewsroomOverlay(
                            kind = OverlayObjectKind.QUOTE_BRIEF,
                            breakingStyle = BreakingNewsStyle.CLEAN,
                            headline = quoteHeadline,
                            subline = quoteSubline,
                            calloutStat = "QUOTE",
                            durationSec = 4,
                            a2uiComponentsJson = AircheckA2uiController.serializeOverlayAsA2uiComponentsJson(
                                headline = quoteHeadline,
                                subline = quoteSubline,
                                calloutStat = "QUOTE"
                            )
                        )
                        localRepo.saveNewsroomOverlay(cardOverlay)
                        newlyCreatedOverlay = cardOverlay
                        selectedOverlayIds = listOf(cardOverlay.id)
                    }
                }
            }

            val nextStamp = maxOf(
                System.currentTimeMillis(),
                _uiState.value.corePipelineSession.updatedAtMillis + 1L
            )
            val baseOptions = CoreRenderOptions(chyronHeadline = effectiveHeadline)
            val session = CorePipelineSession(
                scriptId = project.id,
                title = effectiveHeadline,
                stage = CorePipelineStage.TTS,
                clauses = mappedClauses,
                selectedOverlayIds = selectedOverlayIds,
                renderOptions = baseOptions,
                updatedAtMillis = nextStamp
            )
            localRepo.saveCorePipelineSession(session)

            _uiState.update { state ->
                val mergedOverlays = if (newlyCreatedOverlay != null && state.savedOverlays.none { it.id == newlyCreatedOverlay.id }) {
                    listOf(newlyCreatedOverlay) + state.savedOverlays
                } else {
                    state.savedOverlays
                }
                state.copy(
                    corePipelineSession = session,
                    savedOverlays = mergedOverlays,
                    openCorePipelineEvent = true,
                    errorMessage = null,
                    statusNotice = if (autoStartRender) null else "Story loaded in Core Pipeline."
                )
            }
            when {
                autoStartRender -> runFullVideoRender()
                autoStartTts -> runCoreStage1Tts()
            }
        }
    }

    /**
     * Retained as a forwarding alias so any existing caller routes strictly into [openStoryInCorePipeline].
     */
    fun renderDraftAsBroadcastClip(
        plainText: String,
        headline: String = ""
    ) {
        openStoryInCorePipeline(plainText = plainText, headline = headline)
    }

    fun consumeOpenCorePipelineEvent() {
        _uiState.update { it.copy(openCorePipelineEvent = false) }
    }

    fun updateCoreStoryRawText(rawText: String) {
        val current = _uiState.value.corePipelineSession
        val split = CoreStoryPipelineCoordinator.splitStoryIntoClauses(rawText, current.clauses)
        val optimistic = current.copy(
            clauses = split,
            title = current.title.ifBlank { split.firstOrNull()?.spokenText?.take(40).orEmpty() },
            updatedAtMillis = System.currentTimeMillis()
        )
        _uiState.update { it.copy(corePipelineSession = optimistic) }
        persistLatestSession()
    }

    fun updateCoreClauseText(index: Int, updatedText: String) {
        val current = _uiState.value.corePipelineSession
        if (index !in current.clauses.indices) return
        val nextClauses = current.clauses.mapIndexed { idx, clause ->
            if (idx == index) clause.copy(spokenText = updatedText) else clause
        }
        val optimistic = current.copy(
            clauses = nextClauses,
            updatedAtMillis = System.currentTimeMillis()
        )
        _uiState.update { it.copy(corePipelineSession = optimistic) }
        viewModelScope.launch(Dispatchers.IO) {
            corePipelineCoordinator.updateStoryClauses(optimistic, nextClauses)
        }
    }

    fun addCoreClause(initialText: String = "") {
        val current = _uiState.value.corePipelineSession
        val nextClauses = current.clauses + CoreStoryClause(
            index = current.clauses.size,
            spokenText = initialText,
            segmentMode = BrollSegmentMode.TALKING_HEAD
        )
        val optimistic = current.copy(
            clauses = nextClauses,
            updatedAtMillis = System.currentTimeMillis()
        )
        _uiState.update { it.copy(corePipelineSession = optimistic) }
        viewModelScope.launch(Dispatchers.IO) {
            corePipelineCoordinator.updateStoryClauses(optimistic, nextClauses)
        }
    }

    fun removeCoreClause(index: Int) {
        val current = _uiState.value.corePipelineSession
        if (current.clauses.size <= 1 || index !in current.clauses.indices) return
        val nextClauses = current.clauses.filterIndexed { idx, _ -> idx != index }
            .mapIndexed { idx, c -> c.copy(index = idx) }
        val optimistic = current.copy(
            clauses = nextClauses,
            updatedAtMillis = System.currentTimeMillis()
        )
        _uiState.update { it.copy(corePipelineSession = optimistic) }
        viewModelScope.launch(Dispatchers.IO) {
            corePipelineCoordinator.updateStoryClauses(optimistic, nextClauses)
        }
    }

    fun startCoreVoiceoverRecording() {
        if (_uiState.value.isRecordingCoreVoiceover) return
        _uiState.update { it.copy(isRecordingCoreVoiceover = true, coreVoiceoverRmsLevel = 0f, errorMessage = null) }
        vadAudioEngine.startMomentaryClutch(
            scope = viewModelScope,
            onError = { err ->
                _uiState.update {
                    it.copy(
                        isRecordingCoreVoiceover = false,
                        coreVoiceoverRmsLevel = 0f,
                        errorMessage = err
                    )
                }
            }
        )
    }

    fun stopCoreVoiceoverRecordingAndRunTts() {
        if (!_uiState.value.isRecordingCoreVoiceover) return
        viewModelScope.launch(Dispatchers.IO) {
            val scratchWav = casStore.createTempScratchFile("core_voiceover_", "wav")
            val saved = vadAudioEngine.stopMomentaryClutch(scratchWav)
            _uiState.update { it.copy(isRecordingCoreVoiceover = false, coreVoiceoverRmsLevel = 0f) }
            if (saved == null || !saved.exists()) {
                _uiState.update { it.copy(errorMessage = "No voiced speech captured from microphone.") }
                return@launch
            }
            runCoreStage1Tts(localMicWavFile = saved)
        }
    }

    /** Stage 1 TTS as a background job ([CoreStageWorker]); survives leaving the app. */
    fun runCoreStage1Tts(localMicWavFile: File? = null) {
        if (_uiState.value.isCoreStageBusy) return
        startCoreStage(CoreStageWorker.OP_TTS, mapOf(CoreStageWorker.KEY_MIC_WAV to localMicWavFile?.absolutePath))
    }

    fun playCoreTtsPreview() {
        val session = _uiState.value.corePipelineSession
        val localWav = casStore.fileForSha(session.ttsVoiceSha, "wav")
        val uri = when {
            localWav != null -> Uri.fromFile(localWav)
            !session.ttsAudioUrl.isNullOrBlank() -> Uri.parse(session.ttsAudioUrl)
            else -> null
        } ?: return
        playerController.prepareUri(uri, autoPlay = true)
    }

    fun selectCoreStage(targetStage: CorePipelineStage) {
        val current = _uiState.value.corePipelineSession
        viewModelScope.launch(Dispatchers.IO) {
            val res = corePipelineCoordinator.advanceToStage(current, targetStage)
            res.onSuccess { updated ->
                _uiState.update {
                    it.copy(
                        corePipelineSession = updated,
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(errorMessage = err.localizedMessage ?: "Complete the current stage first.")
                }
            }
        }
    }

    fun lockStoryAndAdvanceToHead() {
        selectCoreStage(CorePipelineStage.SPEECH_TO_TALKING_HEAD)
    }

    /** Stage 3 talking head as a background job; the rig render keeps going if the app is closed. */
    @Suppress("UNUSED_PARAMETER")
    fun runCoreStage3SpeechToHead(pollIntervalMs: Long = 300L) {
        if (_uiState.value.isCoreStageBusy) return
        startCoreStage(CoreStageWorker.OP_HEAD, mapOf(CoreStageWorker.KEY_PHOTO_SHA to activePhotoSha()))
    }

    fun toggleClauseBrollMode(index: Int) {
        val current = _uiState.value.corePipelineSession
        if (index !in current.clauses.indices) return
        val updatedClauses = current.clauses.mapIndexed { idx, clause ->
            if (idx != index) {
                clause
            } else {
                val nextMode = if (clause.segmentMode == BrollSegmentMode.TALKING_HEAD) {
                    BrollSegmentMode.BROLL_CUTAWAY
                } else {
                    BrollSegmentMode.TALKING_HEAD
                }
                clause.copy(
                    segmentMode = nextMode,
                    brollCaption = if (nextMode == BrollSegmentMode.BROLL_CUTAWAY && clause.brollCaption.isBlank()) {
                        clause.spokenText.take(48)
                    } else {
                        clause.brollCaption
                    }
                )
            }
        }
        val optimistic = current.copy(
            clauses = updatedClauses,
            updatedAtMillis = System.currentTimeMillis()
        )
        _uiState.update { it.copy(corePipelineSession = optimistic) }
        viewModelScope.launch(Dispatchers.IO) {
            corePipelineCoordinator.updateStoryClauses(optimistic, updatedClauses)
        }
    }

    fun updateClauseBrollCaption(index: Int, caption: String) {
        val current = _uiState.value.corePipelineSession
        if (index !in current.clauses.indices) return
        val updatedClauses = current.clauses.mapIndexed { idx, clause ->
            if (idx == index) clause.copy(brollCaption = caption) else clause
        }
        val optimistic = current.copy(
            clauses = updatedClauses,
            updatedAtMillis = System.currentTimeMillis()
        )
        _uiState.update { it.copy(corePipelineSession = optimistic) }
        viewModelScope.launch(Dispatchers.IO) {
            corePipelineCoordinator.updateStoryClauses(optimistic, updatedClauses)
        }
    }

    fun toggleSavedOverlayForPipeline(overlayId: String) {
        val current = _uiState.value.corePipelineSession
        val attaching = overlayId !in current.selectedOverlayIds
        val nextIds = if (attaching) {
            current.selectedOverlayIds + overlayId
        } else {
            current.selectedOverlayIds - overlayId
        }
        commitCoreEdit(
            current.copy(selectedOverlayIds = nextIds),
            label = if (attaching) "Attach overlay" else "Detach overlay"
        )
        showToast(if (attaching) "Overlay attached to clip" else "Overlay detached from clip")
    }

    /**
     * Runs the Stage 4 studio cut with the session's render options and a Newsroom look:
     * the saved default look, otherwise none.
     */
    fun runCoreStage4ChopBroll() {
        if (_uiState.value.isCoreStageBusy) return
        startCoreStage(
            CoreStageWorker.OP_CUT,
            mapOf(CoreStageWorker.KEY_LOOK_ID to null, CoreStageWorker.KEY_PHOTO_SHA to activePhotoSha())
        )
    }

    /**
     * Unified single-pass render (Voice -> Talking Head -> Final Cut), skipping any stages that
     * are already current. Survives backgrounding via [CoreStageWorker].
     */
    fun runFullVideoRender() {
        if (_uiState.value.isCoreStageBusy) return
        startCoreStage(
            CoreStageWorker.OP_RENDER_VIDEO,
            mapOf(CoreStageWorker.KEY_LOOK_ID to null, CoreStageWorker.KEY_PHOTO_SHA to activePhotoSha())
        )
    }

    /** Direct 50 Hz mic RMS flow for [com.example.ui.clipstudio.VoiceGlowDitherOverlay] (zero full-screen recomposition). */
    val liveRmsFlow: StateFlow<Float> get() = vadAudioEngine.liveRmsLevel

    private fun activePhotoSha(): String? = _uiState.value.activeProject.stageConfig.activePhotoSha
        ?: _uiState.value.settings.persona.defaultPhotoSha.ifBlank { null }

    /** Resolves the currently selected presenter portrait JPEG in CAS, or `null` if using the rig default. */
    fun resolveAnchorPhotoFile(): File? = casStore.fileForSha(activePhotoSha(), "jpg")

    /** Imports a user-picked portrait image from the device into CAS and sets it as the active presenter photo. */
    fun importAnchorPhoto(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val resolver = getApplication<Application>().contentResolver
                val source = ImageDecoder.createSource(resolver, uri)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val maxDim = maxOf(info.size.width, info.size.height)
                    if (maxDim > 1280) {
                        val ratio = 1280f / maxDim.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * ratio).toInt().coerceAtLeast(1),
                            (info.size.height * ratio).toInt().coerceAtLeast(1)
                        )
                    }
                }
                val jpegBytes = ByteArrayOutputStream().use { baos ->
                    decoded.compress(Bitmap.CompressFormat.JPEG, 92, baos)
                    decoded.recycle()
                    baos.toByteArray()
                }
                if (jpegBytes.isEmpty()) throw IllegalStateException("Selected photo could not be encoded.")
                val stored = casStore.putBytes(jpegBytes, "jpg")
                studioSaveMutex.withLock {
                    profileStore.setDefaultPhotoSha(stored.sha256)
                    profileStore.setHeygenLookId("")
                    val curProj = _uiState.value.activeProject
                    val updatedProj = curProj.copy(stageConfig = curProj.stageConfig.copy(photoSha = stored.sha256))
                    persistProject(updatedProj)
                    val invalidated = _uiState.value.corePipelineSession.withoutHeadAndCut()
                    if (invalidated !== _uiState.value.corePipelineSession) {
                        localRepo.saveCorePipelineSession(invalidated)
                    }
                    val nextSaved = (listOf(stored.sha256) + _uiState.value.settings.savedAvatarPhotoShas).distinct().take(12)
                    _uiState.update {
                        it.copy(
                            activeProject = updatedProj,
                            corePipelineSession = invalidated,
                            exportState = if (invalidated !== it.corePipelineSession) ExportState.IDLE else it.exportState,
                            settings = it.settings.copy(
                                heygenLookId = "",
                                savedAvatarPhotoShas = nextSaved,
                                persona = it.settings.persona.copy(defaultPhotoSha = stored.sha256)
                            ),
                            errorMessage = null,
                            toastMessage = "presenter photo updated"
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(errorMessage = "Could not load photo: ${e.localizedMessage ?: "unsupported image"}")
                }
            }
        }
    }

    /** Clears the custom device presenter photo so the rig uses its default avatar portrait. */
    fun clearAnchorPhoto() {
        val clearedProj = _uiState.value.activeProject.let { p ->
            p.copy(stageConfig = p.stageConfig.copy(photoSha = null))
        }
        val invalidated = _uiState.value.corePipelineSession.withoutHeadAndCut()
        val headCleared = invalidated !== _uiState.value.corePipelineSession
        _uiState.update { st ->
            st.copy(
                activeProject = clearedProj,
                corePipelineSession = invalidated,
                exportState = if (headCleared) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(persona = st.settings.persona.copy(defaultPhotoSha = "")),
                toastMessage = "using default presenter photo"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setDefaultPhotoSha("")
                persistProject(clearedProj)
                if (headCleared) localRepo.saveCorePipelineSession(invalidated)
            }
        }
    }

    private fun startCoreStage(op: String, extras: Map<String, String?> = emptyMap()) {
        CoreStageWorker.ensureChannel(getApplication())
        val snapshotSession = _uiState.value.corePipelineSession
        val snapshotDefaultLook = _uiState.value.newsroomLooks.firstOrNull { it.isDefault }
        _uiState.update {
            it.copy(
                isCoreStageBusy = true,
                coreStageProgress = 0f,
                coreStageStatusLabel = CoreStageWorker.labelFor(op) + "…",
                coreStageOp = op,
                errorMessage = null,
                // Clear sticky success/status lines so "Final video ready." cannot linger
                // over the next render, and clear a stale toast from a prior action.
                statusNotice = null,
                toastMessage = null
            )
        }
        pipelineLogger.info("stage", "start $op")
        // Flush any in-flight Room writes (clauses, renderOptions, overlays, default look)
        // before enqueuing WorkManager so CoreStageWorker never reads stale state.
        viewModelScope.launch {
            studioSaveMutex.withLock {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    localRepo.saveCorePipelineSession(snapshotSession)
                    if ((op == CoreStageWorker.OP_CUT || op == CoreStageWorker.OP_RENDER_VIDEO) && snapshotDefaultLook != null) {
                        localRepo.saveNewsroomLook(snapshotDefaultLook)
                        localRepo.setDefaultNewsroomLook(snapshotDefaultLook.id)
                    }
                }
            }
            CoreStageWorker.enqueue(getApplication(), op, extras)
        }
    }

    /** Tails the durable generation log for the Activity panel: rig log first, on-phone fallback. */
    suspend fun loadActivityLog(): List<String> {
        val rigUrl = _uiState.value.rigHealth.resolvedUrl
        val rigLines = macRigGateway.fetchRigLogs(rigUrl, 200)
        val raw = rigLines.ifEmpty { pipelineLogger.recentLocal(80) }
        // Strip raw HTTP paths / hostnames from the settings Activity card — users saw
        // full `GET /v1/...` lines and trycloudflare URLs and read them as errors.
        return raw.map { sanitizeActivityLine(it) }.filter { it.isNotBlank() }.takeLast(80)
    }

    private fun sanitizeActivityLine(line: String): String {
        var s = line
        s = s.replace(Regex("""https?://[^\s"']+"""), "rig")
        s = s.replace(Regex("""\b(?:GET|POST|PUT|DELETE|HEAD)\s+/\S+"""), "api")
        s = s.replace(Regex("""\b/v1/[A-Za-z0-9_\-./?=&%]+"""), "api")
        return s.trim()
    }

    /** Mirrors background pipeline jobs (WorkManager) into UI state; works across VM/process restarts. */
    private fun observeBackgroundStages() {
        val wm = runCatching { WorkManager.getInstance(getApplication()) }.getOrNull() ?: return
        val handled = mutableSetOf<java.util.UUID>()
        var primed = false
        fun consume(infos: List<WorkInfo>, onRunning: (WorkInfo?) -> Unit) {
            if (!primed) {
                infos.filter { it.state.isFinished }.forEach { handled += it.id }
                primed = true
            }
            onRunning(infos.firstOrNull { !it.state.isFinished })
            infos.filter { it.state.isFinished && it.id !in handled }.forEach { info ->
                handled += info.id
                val err = info.outputData.getString(CoreStageWorker.KEY_ERROR)
                val notice = info.outputData.getString(CoreStageWorker.KEY_NOTICE)
                if (info.state == WorkInfo.State.FAILED) {
                    pipelineLogger.error("stage", "failed: ${err ?: "unknown error"}")
                } else if (info.state == WorkInfo.State.SUCCEEDED) {
                    pipelineLogger.info("stage", "done: ${notice ?: "ok"}")
                }
                _uiState.update {
                    when {
                        info.state == WorkInfo.State.FAILED -> it.copy(errorMessage = err ?: "Pipeline stage failed.")
                        info.state == WorkInfo.State.SUCCEEDED && notice != null -> it.copy(statusNotice = notice)
                        else -> it
                    }
                }
                if (info.state == WorkInfo.State.SUCCEEDED && notice != null) {
                    showStatusNotice(notice)
                }
            }
        }
        viewModelScope.launch {
            wm.getWorkInfosForUniqueWorkFlow(CoreStageWorker.UNIQUE_CORE).collect { infos ->
                consume(infos) { running ->
                    val op = running?.progress?.getString(CoreStageWorker.KEY_OP)
                    _uiState.update {
                        it.copy(
                            isCoreStageBusy = running != null,
                            coreStageProgress = running?.progress?.getFloat(CoreStageWorker.KEY_PROGRESS, 0f) ?: 0f,
                            coreStageStatusLabel = running?.let { r ->
                                r.progress.getString(CoreStageWorker.KEY_LABEL) ?: "Working in background…"
                            },
                            coreStageOp = op,
                            isDetectingSilence = running != null && op == CoreStageWorker.OP_SILENCE
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            wm.getWorkInfosForUniqueWorkFlow(CoreStageWorker.UNIQUE_BACKDROP).collect { infos ->
                consume(infos) { running -> _uiState.update { it.copy(isGeneratingBackdrop = running != null) } }
            }
        }
    }

    // =========================================================================
    // Clip Studio v5+: 03 CUT, Newsroom Overlays, B-Roll Studio & Rich Undo
    // =========================================================================

    private data class CoreUndoEntry(
        val label: String,
        val session: CorePipelineSession,
        val looks: List<NewsroomLook>
    )

    private val coreUndoStack = ArrayDeque<CoreUndoEntry>()

    /** Persists [next] as the new session and remembers the previous session + looks for [undoCoreEdit]. */
    private fun commitCoreEdit(
        next: CorePipelineSession,
        label: String = "Edit",
        looksOverride: List<NewsroomLook>? = null
    ) {
        val curState = _uiState.value
        val previous = curState.corePipelineSession
        val prevLooks = curState.newsroomLooks
        synchronized(coreUndoStack) {
            coreUndoStack.addLast(CoreUndoEntry(label = label, session = previous, looks = prevLooks))
            while (coreUndoStack.size > MAX_CORE_UNDO) coreUndoStack.removeFirst()
        }
        val stamped = com.example.data.CutTimeline.normalize(next).copy(updatedAtMillis = System.currentTimeMillis())
        _uiState.update {
            it.copy(
                corePipelineSession = stamped,
                newsroomLooks = looksOverride ?: it.newsroomLooks,
                coreUndoDepth = coreUndoStack.size,
                lastUndoLabel = label
            )
        }
        persistLatestSession()
    }

    // ----------------------------------------------------------------- Cut editor edits
    // Trim/split clips and timed B-roll segments (CutTimeline). Positions from the Cut timeline are in
    // edited-timeline ms; segments are stored in talking-head source ms. Every edit has undo and
    // changes cutSignature, so the dock asks for a re-render.

    /** Splits the clip under the playhead ([timelineMs]) into two clips. */
    fun splitCutAtPlayhead(timelineMs: Long) {
        val current = _uiState.value.corePipelineSession
        val clips = com.example.data.CutTimeline.effectiveClips(current)
        val next = com.example.data.CutTimeline.split(clips, timelineMs)
        if (next == clips) {
            showToast("Move the playhead inside a clip to split it")
            return
        }
        commitCoreEdit(current.copy(cutClips = next), label = "Split clip")
    }

    /** Sets clip [clipId]'s trim in/out points (talking-head source ms). */
    fun trimCutClip(clipId: String, sourceStartMs: Long, sourceEndMs: Long) {
        val current = _uiState.value.corePipelineSession
        val total = com.example.data.CutTimeline.sourceDurationMs(current)
        val clips = com.example.data.CutTimeline.effectiveClips(current)
        val next = com.example.data.CutTimeline.trim(clips, clipId, sourceStartMs, sourceEndMs, total)
        if (next == clips) return
        commitCoreEdit(current.copy(cutClips = next), label = "Trim clip")
    }

    /** Drops clip [clipId] from the edit (the last clip can't be removed). */
    fun removeCutClip(clipId: String) {
        val current = _uiState.value.corePipelineSession
        val clips = com.example.data.CutTimeline.effectiveClips(current)
        val next = com.example.data.CutTimeline.remove(clips, clipId)
        if (next == clips) return
        commitCoreEdit(current.copy(cutClips = next), label = "Remove clip")
    }

    /** Restores the untrimmed talking head. */
    fun resetCutClips() {
        val current = _uiState.value.corePipelineSession
        if (current.cutClips.isEmpty()) return
        commitCoreEdit(current.copy(cutClips = emptyList()), label = "Reset trims")
    }

    /** Adds a B-roll cutaway at the playhead ([timelineMs]); its source is set afterwards. */
    fun addBrollSegmentAtPlayhead(timelineMs: Long, prompt: String = "") {
        val current = _uiState.value.corePipelineSession
        val clips = com.example.data.CutTimeline.effectiveClips(current)
        val sourceMs = com.example.data.CutTimeline.timelineToSource(clips, timelineMs) ?: return
        val total = com.example.data.CutTimeline.sourceDurationMs(current)
        val next = com.example.data.CutTimeline.addSegment(current.brollSegments, sourceMs, total, prompt = prompt.trim())
        if (next == current.brollSegments) return
        commitCoreEdit(current.copy(brollSegments = next), label = "Add B-roll")
    }

    /** Drags B-roll segment [segmentId] so it starts at [timelineStartMs] on the edited timeline. */
    fun moveBrollSegment(segmentId: String, timelineStartMs: Long) {
        val current = _uiState.value.corePipelineSession
        val clips = com.example.data.CutTimeline.effectiveClips(current)
        val sourceMs = com.example.data.CutTimeline.timelineToSource(clips, timelineStartMs.coerceAtLeast(0L)) ?: return
        val total = com.example.data.CutTimeline.sourceDurationMs(current)
        val next = com.example.data.CutTimeline.moveSegment(current.brollSegments, segmentId, sourceMs, total)
        if (next == current.brollSegments) return
        commitCoreEdit(current.copy(brollSegments = next), label = "Move B-roll")
    }

    /** Sets B-roll segment [segmentId] to [durationMs]. */
    fun resizeBrollSegment(segmentId: String, durationMs: Long) {
        val current = _uiState.value.corePipelineSession
        val total = com.example.data.CutTimeline.sourceDurationMs(current)
        val next = com.example.data.CutTimeline.resizeSegment(current.brollSegments, segmentId, durationMs, total)
        if (next == current.brollSegments) return
        commitCoreEdit(current.copy(brollSegments = next), label = "Resize B-roll")
    }

    /** Removes B-roll segment [segmentId] (and the sentence tag it came from, if any). */
    fun removeBrollSegment(segmentId: String) {
        val current = _uiState.value.corePipelineSession
        val next = com.example.data.CutTimeline.removeSegment(current, segmentId)
        if (next == current) return
        commitCoreEdit(next, label = "Remove B-roll")
    }

    /** Restores and persists the session & newsroom looks as they were before the last edit. */
    fun undoCoreEdit() {
        val entry = synchronized(coreUndoStack) { coreUndoStack.removeLastOrNull() } ?: return
        val stamped = entry.session.copy(updatedAtMillis = System.currentTimeMillis())
        val nextTopLabel = synchronized(coreUndoStack) { coreUndoStack.lastOrNull()?.label }
        _uiState.update {
            it.copy(
                corePipelineSession = stamped,
                newsroomLooks = entry.looks,
                coreUndoDepth = coreUndoStack.size,
                lastUndoLabel = nextTopLabel,
                toastMessage = "Undid: ${entry.label}"
            )
        }
        persistLatestSession {
            entry.looks.forEach { look -> localRepo.saveNewsroomLook(look) }
            entry.looks.firstOrNull { it.isDefault }?.let { def -> localRepo.setDefaultNewsroomLook(def.id) }
        }
    }

    fun setCoreCaptions(enabled: Boolean) = updateRenderOptions("Captions") { it.copy(captions = enabled) }

    fun setCoreBreakingStyle(style: BreakingNewsStyle) = updateRenderOptions("Chyron style") { it.copy(breakingStyle = style) }

    fun setCoreShowLowerThird(show: Boolean) = updateRenderOptions("Lower-third toggle") { it.copy(showLowerThird = show) }

    fun updateChyronSubline(subline: String) = updateRenderOptions("Chyron subline") {
        it.copy(chyronSubline = subline.trim().take(80))
    }

    fun setCoreBrandBug(show: Boolean, text: String? = null) = updateRenderOptions("Corner bug") { cur ->
        cur.copy(
            showBrandBug = show,
            cornerBugText = text?.trim()?.take(24)?.ifBlank { cur.cornerBugText } ?: cur.cornerBugText
        )
    }

    fun setCoreDefaultTransition(transition: ClipTransitionType) {
        updateRenderOptions("Default transition") { it.copy(defaultTransition = transition.wire) }
    }

    /** Applies [transition] and [durationMs] to every clause in the story. */
    fun applyTransitionToAllCuts(transition: ClipTransitionType, durationMs: Int = 350) {
        val clamped = durationMs.coerceIn(150, 900)
        val current = _uiState.value.corePipelineSession
        commitCoreEdit(
            current.copy(
                renderOptions = current.renderOptions.copy(defaultTransition = transition.wire),
                clauses = current.clauses.map {
                    it.copy(transitionType = transition.wire, transitionDurationMs = clamped)
                }
            ),
            label = "Transition (${transition.label})"
        )
        showToast("Applied ${transition.label} to all cuts")
    }

    /** Updates the transition entering clause [index]. */
    fun setClauseTransition(index: Int, transition: ClipTransitionType, durationMs: Int = 350) {
        val clamped = durationMs.coerceIn(150, 900)
        val current = _uiState.value.corePipelineSession
        if (index !in current.clauses.indices) return
        val curClause = current.clauses[index]
        if (curClause.transitionType == transition.wire && curClause.transitionDurationMs == clamped) return
        commitCoreEdit(
            current.copy(
                clauses = current.clauses.mapIndexed { i, c ->
                    if (i == index) c.copy(transitionType = transition.wire, transitionDurationMs = clamped) else c
                }
            ),
            label = "Cut ${index + 1} transition"
        )
    }

    /** Updates the visual B-roll prompt for clause [index] (clears stale generated media ID if prompt changed). */
    fun updateClauseBrollPrompt(index: Int, prompt: String) {
        val clean = prompt.trim().take(240)
        val current = _uiState.value.corePipelineSession
        if (index !in current.clauses.indices) return
        val existing = current.clauses[index]
        if (existing.bRollPrompt == clean && existing.brollCaption == clean) return
        commitCoreEdit(
            current.copy(
                clauses = current.clauses.mapIndexed { i, c ->
                    if (i == index) {
                        c.copy(
                            bRollPrompt = clean,
                            brollCaption = clean,
                            brollMediaId = if (c.customBrollExt.isBlank()) null else c.brollMediaId
                        )
                    } else {
                        c
                    }
                }
            ),
            label = "B-roll prompt"
        )
    }

    /** Generates a real B-roll still on the Mac rig for clause [index] and stores its servable URL/ID. */
    fun generateBrollForClause(index: Int, promptOverride: String? = null) {
        val current = _uiState.value.corePipelineSession
        val clause = current.clauses.getOrNull(index) ?: return
        if (index in _uiState.value.generatingBrollClauseIndices) return
        val prompt = promptOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: clause.bRollPrompt.trim().ifBlank { clause.brollCaption.trim().ifBlank { clause.spokenText.trim() } }
        if (prompt.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Describe the B-roll visual before generating.") }
            return
        }
        val aspect = current.renderOptions.aspect
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    generatingBrollClauseIndices = it.generatingBrollClauseIndices + index,
                    errorMessage = null
                )
            }
            val persisted = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
            val rigUrl = persisted.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
            val result = runCatching {
                val health = macRigGateway.resolveAndCheckHealth(rigUrl)
                macRigGateway.generateBrollPreview(health.resolvedUrl, prompt, aspect)
            }
            result.onSuccess { media ->
                val latest = _uiState.value.corePipelineSession
                if (index in latest.clauses.indices) {
                    commitCoreEdit(
                        latest.copy(
                            clauses = latest.clauses.mapIndexed { i, c ->
                                if (i == index) {
                                    c.copy(
                                        segmentMode = BrollSegmentMode.BROLL_CUTAWAY,
                                        bRollPrompt = prompt,
                                        brollCaption = prompt,
                                        brollMediaId = media.mediaId,
                                        brollPreviewUrl = media.url,
                                        bRollSha = null,
                                        customBrollExt = ""
                                    )
                                } else {
                                    c
                                }
                            }
                        ),
                        label = "Generate B-roll"
                    )
                }
                _uiState.update {
                    it.copy(
                        generatingBrollClauseIndices = it.generatingBrollClauseIndices - index,
                        toastMessage = "B-roll generated for cut ${index + 1}"
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update {
                    it.copy(
                        generatingBrollClauseIndices = it.generatingBrollClauseIndices - index,
                        errorMessage = "B-roll generation failed: ${err.localizedMessage ?: "rig unreachable"}."
                    )
                }
            }
        }
    }

    /** Imports a user-picked photo or video clip from phone storage into CAS & uploads it for clause [index]. */
    fun importCustomBrollMediaForClause(index: Int, uri: Uri) {
        val current = _uiState.value.corePipelineSession
        if (index !in current.clauses.indices) return
        if (index in _uiState.value.uploadingBrollClauseIndices) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    uploadingBrollClauseIndices = it.uploadingBrollClauseIndices + index,
                    errorMessage = null
                )
            }
            try {
                val (bytes, ext, isVideo) = readPickedBrollMedia(uri)
                val (stored, uploaded) = storeAndUploadBrollMedia(bytes, ext)

                val latest = _uiState.value.corePipelineSession
                if (index in latest.clauses.indices) {
                    commitCoreEdit(
                        latest.copy(
                            clauses = latest.clauses.mapIndexed { i, c ->
                                if (i == index) {
                                    c.copy(
                                        segmentMode = BrollSegmentMode.BROLL_CUTAWAY,
                                        bRollSha = stored.sha256,
                                        customBrollExt = ext,
                                        brollMediaId = uploaded?.mediaId,
                                        brollPreviewUrl = stored.file.absolutePath
                                    )
                                } else {
                                    c
                                }
                            }
                        ),
                        label = "Attach custom B-roll"
                    )
                }
                _uiState.update {
                    it.copy(
                        uploadingBrollClauseIndices = it.uploadingBrollClauseIndices - index,
                        toastMessage = if (isVideo) "Video attached to cut ${index + 1}" else "Photo attached to cut ${index + 1}"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        uploadingBrollClauseIndices = it.uploadingBrollClauseIndices - index,
                        errorMessage = "Could not attach B-roll media: ${e.localizedMessage ?: "unsupported file"}."
                    )
                }
            }
        }
    }

    /** Reads a picked photo (re-encoded JPEG, max 1600 px) or video (< 38 MB) for B-roll. */
    private fun readPickedBrollMedia(uri: Uri): Triple<ByteArray, String, Boolean> {
        val resolver = getApplication<Application>().contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        val isVideo = mime.startsWith("video/")
        if (isVideo) {
            val raw = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read selected video.")
            if (raw.isEmpty()) throw IllegalStateException("Selected video is empty.")
            if (raw.size > 38 * 1024 * 1024) {
                throw IllegalStateException("B-roll video must be under 38 MB.")
            }
            return Triple(raw, if (mime.contains("quicktime")) "mov" else "mp4", true)
        }
        val source = ImageDecoder.createSource(resolver, uri)
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val maxDim = maxOf(info.size.width, info.size.height)
            if (maxDim > 1600) {
                val ratio = 1600f / maxDim.toFloat()
                decoder.setTargetSize(
                    (info.size.width * ratio).toInt().coerceAtLeast(1),
                    (info.size.height * ratio).toInt().coerceAtLeast(1)
                )
            }
        }
        val jpg = ByteArrayOutputStream().use { baos ->
            decoded.compress(Bitmap.CompressFormat.JPEG, 90, baos)
            decoded.recycle()
            baos.toByteArray()
        }
        if (jpg.isEmpty()) throw IllegalStateException("Selected image could not be encoded.")
        return Triple(jpg, "jpg", false)
    }

    /** Stores picked B-roll bytes in CAS and uploads them to the rig (null media when the rig is unreachable). */
    private suspend fun storeAndUploadBrollMedia(bytes: ByteArray, ext: String): Pair<com.example.data.local.CasStoredAsset, com.example.data.gateway.BrollMediaResult?> {
        val stored = casStore.putBytes(bytes, ext)
        val persisted = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
        val rigUrl = persisted.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
        val uploaded = runCatching {
            val health = macRigGateway.resolveAndCheckHealth(rigUrl)
            macRigGateway.uploadBrollMedia(health.resolvedUrl, bytes, ext)
        }.getOrNull()
        return stored to uploaded
    }

    // ----------------------------------------------------------------- B-roll segment sources
    // The Cut B-roll sheet edits a timeline segment. A segment linked to a sentence mirrors that
    // sentence's B-roll fields (CutTimeline.normalize), so those edits go through the clause actions.

    private fun linkedClauseIndex(segmentId: String): Int? {
        val session = _uiState.value.corePipelineSession
        val origin = session.brollSegments.firstOrNull { it.id == segmentId }?.originClauseId ?: return null
        return session.clauses.indexOfFirst { it.id == origin }.takeIf { it >= 0 }
    }

    private fun editSegment(segmentId: String, label: String, change: (com.example.data.BrollSegment) -> com.example.data.BrollSegment) {
        val current = _uiState.value.corePipelineSession
        if (current.brollSegments.none { it.id == segmentId }) return
        val next = current.brollSegments.map { if (it.id == segmentId) change(it) else it }
        if (next == current.brollSegments) return
        commitCoreEdit(current.copy(brollSegments = next), label = label)
    }

    /** Sets the visual prompt of B-roll segment [segmentId] (clears a generated still made from an older prompt). */
    fun updateBrollSegmentPrompt(segmentId: String, prompt: String) {
        linkedClauseIndex(segmentId)?.let { return updateClauseBrollPrompt(it, prompt) }
        val clean = prompt.trim().take(240)
        editSegment(segmentId, "B-roll prompt") { seg ->
            if (seg.prompt == clean && seg.caption == clean) {
                seg
            } else {
                seg.copy(prompt = clean, caption = clean, mediaId = if (seg.customExt.isBlank()) null else seg.mediaId)
            }
        }
    }

    /**
     * Sets the framing of B-roll segment [segmentId] (`pip`, `full`, `split`). The choice also becomes
     * the render default, so the next block you add copies it; blocks that were following the old
     * default are pinned to it first so they don't change.
     */
    fun setBrollSegmentFraming(segmentId: String, framing: String) {
        val valid = framing.trim().lowercase().takeIf {
            it in setOf(CoreRenderOptions.BROLL_FRAMING_PIP, CoreRenderOptions.BROLL_FRAMING_FULL, CoreRenderOptions.BROLL_FRAMING_SPLIT)
        } ?: return
        val current = _uiState.value.corePipelineSession
        val target = current.brollSegments.firstOrNull { it.id == segmentId } ?: return
        val oldDefault = current.renderOptions.brollFraming
        val clauses = current.clauses.map { c ->
            when {
                c.id == target.originClauseId -> c.copy(brollFramingOverride = valid)
                c.segmentMode == BrollSegmentMode.BROLL_CUTAWAY && c.brollFramingOverride.isBlank() -> c.copy(brollFramingOverride = oldDefault)
                else -> c
            }
        }
        val segments = current.brollSegments.map { seg ->
            when {
                seg.id == segmentId -> seg.copy(framingOverride = valid)
                seg.originClauseId == null && seg.framingOverride.isBlank() -> seg.copy(framingOverride = oldDefault)
                else -> seg
            }
        }
        commitCoreEdit(
            current.copy(
                clauses = clauses,
                brollSegments = segments,
                renderOptions = current.renderOptions.copy(brollFraming = valid)
            ),
            label = "B-roll framing"
        )
    }

    /** Generates a B-roll still on the Mac rig for segment [segmentId] from [prompt] (or its saved prompt). */
    fun generateBrollForSegment(segmentId: String, prompt: String? = null) {
        linkedClauseIndex(segmentId)?.let { return generateBrollForClause(it, prompt) }
        val seg = _uiState.value.corePipelineSession.brollSegments.firstOrNull { it.id == segmentId } ?: return
        if (segmentId in _uiState.value.generatingBrollSegmentIds) return
        val cleanPrompt = prompt?.trim()?.takeIf { it.isNotEmpty() } ?: seg.prompt.trim().ifBlank { seg.caption.trim() }
        if (cleanPrompt.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Describe the B-roll visual before generating.") }
            return
        }
        val aspect = _uiState.value.corePipelineSession.renderOptions.aspect
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(generatingBrollSegmentIds = it.generatingBrollSegmentIds + segmentId, errorMessage = null) }
            val persisted = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
            val rigUrl = persisted.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
            val result = runCatching {
                val health = macRigGateway.resolveAndCheckHealth(rigUrl)
                macRigGateway.generateBrollPreview(health.resolvedUrl, cleanPrompt, aspect)
            }
            result.onSuccess { media ->
                editSegment(segmentId, "Generate B-roll") {
                    it.copy(prompt = cleanPrompt, caption = cleanPrompt, mediaId = media.mediaId, previewUrl = media.url, sha = null, customExt = "")
                }
                _uiState.update {
                    it.copy(generatingBrollSegmentIds = it.generatingBrollSegmentIds - segmentId, toastMessage = "B-roll generated")
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update {
                    it.copy(
                        generatingBrollSegmentIds = it.generatingBrollSegmentIds - segmentId,
                        errorMessage = "B-roll generation failed: ${err.localizedMessage ?: "rig unreachable"}."
                    )
                }
            }
        }
    }

    /** Attaches a photo or video picked from phone storage to B-roll segment [segmentId]. */
    fun importCustomBrollMediaForSegment(segmentId: String, uri: Uri) {
        linkedClauseIndex(segmentId)?.let { return importCustomBrollMediaForClause(it, uri) }
        if (_uiState.value.corePipelineSession.brollSegments.none { it.id == segmentId }) return
        if (segmentId in _uiState.value.uploadingBrollSegmentIds) return
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(uploadingBrollSegmentIds = it.uploadingBrollSegmentIds + segmentId, errorMessage = null) }
            try {
                val (bytes, ext, isVideo) = readPickedBrollMedia(uri)
                val (stored, uploaded) = storeAndUploadBrollMedia(bytes, ext)
                editSegment(segmentId, "Attach custom B-roll") {
                    it.copy(sha = stored.sha256, customExt = ext, mediaId = uploaded?.mediaId, previewUrl = stored.file.absolutePath)
                }
                _uiState.update {
                    it.copy(
                        uploadingBrollSegmentIds = it.uploadingBrollSegmentIds - segmentId,
                        toastMessage = if (isVideo) "Video attached to B-roll" else "Photo attached to B-roll"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        uploadingBrollSegmentIds = it.uploadingBrollSegmentIds - segmentId,
                        errorMessage = "Could not attach B-roll media: ${e.localizedMessage ?: "unsupported file"}."
                    )
                }
            }
        }
    }

    /** Edits an existing saved overlay inline from the Newsroom Overlays Editor and persists to Room. */
    fun updateSavedOverlayInline(
        overlayId: String,
        headline: String,
        subline: String? = null,
        calloutStat: String? = null,
        breakingStyle: BreakingNewsStyle? = null,
        kind: OverlayObjectKind? = null,
        durationSec: Int? = null
    ) {
        val existing = _uiState.value.savedOverlays.firstOrNull { it.id == overlayId } ?: return
        val nextHeadline = headline.trim().ifBlank { existing.headline }.take(64)
        val nextSubline = subline?.trim()?.take(80) ?: existing.subline
        val nextStat = calloutStat?.trim()?.take(28) ?: existing.calloutStat
        val updated = existing.copy(
            kind = kind ?: existing.kind,
            headline = nextHeadline,
            subline = nextSubline,
            calloutStat = nextStat,
            durationSec = durationSec?.coerceIn(2, 20) ?: existing.durationSec,
            breakingStyle = breakingStyle ?: existing.breakingStyle,
            a2uiComponentsJson = AircheckA2uiController.serializeOverlayAsA2uiComponentsJson(
                headline = nextHeadline,
                subline = nextSubline,
                calloutStat = nextStat
            )
        )
        _uiState.update { st ->
            st.copy(
                savedOverlays = st.savedOverlays.map { if (it.id == overlayId) updated else it },
                toastMessage = "Overlay updated"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            localRepo.saveNewsroomOverlay(updated)
        }
    }

    /** Cut's aspect key: `9:16` portrait or `16:9` landscape for the next render, with undo. */
    fun setCoreAspect(aspect: String) {
        require(aspect == CoreRenderOptions.ASPECT_VERTICAL || aspect == CoreRenderOptions.ASPECT_HORIZONTAL) {
            "Unsupported aspect $aspect"
        }
        updateRenderOptions("Aspect $aspect") { it.copy(aspect = aspect) }
    }

    private fun updateRenderOptions(
        label: String = "Render setting",
        transform: (CoreRenderOptions) -> CoreRenderOptions
    ) {
        val current = _uiState.value.corePipelineSession
        val next = transform(current.renderOptions)
        if (next == current.renderOptions) return
        commitCoreEdit(current.copy(renderOptions = next), label = label)
    }

    /**
     * `sync voice` / `re-voice edited words`: re-runs Stage 1 TTS on the edited clauses, then
     * Stage 3 so the talking head matches the new audio.
     */
    fun resyncEditedVoice() {
        if (_uiState.value.isCoreStageBusy) return
        if (_uiState.value.corePipelineSession.unsyncedClauseIndices.isEmpty()) return
        startCoreStage(CoreStageWorker.OP_RESYNC, mapOf(CoreStageWorker.KEY_PHOTO_SHA to activePhotoSha()))
    }

    // =========================================================================
    // Clip Studio v4: 04 NEWSROOM looks
    // =========================================================================


    /**
     * Persists the session as it is when the save runs, not as it was when the edit was made, so
     * two quick edits can never land out of order and the latest state always wins.
     */
    private fun persistLatestSession(alsoSave: suspend () -> Unit = {}) {
        // UNDISPATCHED: the save joins the mutex queue on the caller's thread, in call order, then
        // writes on IO without waiting for the main thread.
        viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            studioSaveMutex.withLock {
                localRepo.saveCorePipelineSession(_uiState.value.corePipelineSession)
                alsoSave()
            }
        }
    }

    fun createNewsroomLook(name: String): String {
        val look = NewsroomLook(
            name = name.trim().ifBlank { "LOOK_${_uiState.value.newsroomLooks.size + 1}" },
            isDefault = _uiState.value.newsroomLooks.isEmpty()
        )
        _uiState.update { it.copy(newsroomLooks = listOf(look) + it.newsroomLooks) }
        viewModelScope.launch {
            studioSaveMutex.withLock {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    localRepo.saveNewsroomLook(look)
                }
            }
        }
        return look.id
    }

    fun updateNewsroomLook(look: NewsroomLook) {
        val clamped = look.copy(
            blurPercent = look.blurPercent.coerceIn(0, 100),
            brightnessEv = (Math.round(look.brightnessEv.coerceIn(-3.0, 3.0) * 10.0) / 10.0),
            light = look.light.takeIf {
                it in setOf(NewsroomLook.LIGHT_WARM, NewsroomLook.LIGHT_COOL, NewsroomLook.LIGHT_NEUTRAL)
            } ?: NewsroomLook.LIGHT_NEUTRAL
        )
        _uiState.update { st -> st.copy(newsroomLooks = st.newsroomLooks.map { if (it.id == clamped.id) clamped else it }) }
        viewModelScope.launch {
            studioSaveMutex.withLock {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    localRepo.saveNewsroomLook(clamped)
                }
            }
        }
    }

    fun duplicateNewsroomLook(id: String): String? {
        val source = _uiState.value.newsroomLooks.firstOrNull { it.id == id } ?: return null
        val copy = source.copy(
            id = NewsroomLook(name = "x").id,
            name = source.name.take(40) + "_COPY",
            isDefault = false,
            createdAtMillis = maxOf(System.currentTimeMillis(), source.createdAtMillis + 1L)
        )
        _uiState.update { it.copy(newsroomLooks = listOf(copy) + it.newsroomLooks) }
        viewModelScope.launch {
            studioSaveMutex.withLock {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    localRepo.saveNewsroomLook(copy)
                }
            }
        }
        return copy.id
    }

    fun setDefaultNewsroomLook(id: String) {
        _uiState.update { st -> st.copy(newsroomLooks = st.newsroomLooks.map { it.copy(isDefault = it.id == id) }) }
        viewModelScope.launch {
            studioSaveMutex.withLock {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    localRepo.setDefaultNewsroomLook(id)
                }
            }
            _uiState.update { it.copy(statusNotice = "Default look set — applied to the next cut.") }
        }
    }

    /**
     * Clip Studio v5 `Video look` primary action (`"use this look"`):
     * saves any pending look edits, marks [lookId] as the persisted default in Room, and posts
     * toast `"look applied · render to see it"`.
     */
    fun useLookAndReturn(lookId: String, draftOverride: NewsroomLook? = null) {
        val baseLook = draftOverride
            ?: _uiState.value.newsroomLooks.firstOrNull { it.id == lookId }
            ?: NewsroomLook(
                id = lookId.trim().ifBlank { "look_default" },
                name = "LOOK_01",
                isDefault = true
            )
        val clamped = baseLook.copy(
            blurPercent = baseLook.blurPercent.coerceIn(0, 100),
            brightnessEv = (Math.round(baseLook.brightnessEv.coerceIn(-3.0, 3.0) * 10.0) / 10.0),
            light = baseLook.light.takeIf {
                it in setOf(NewsroomLook.LIGHT_WARM, NewsroomLook.LIGHT_COOL, NewsroomLook.LIGHT_NEUTRAL)
            } ?: NewsroomLook.LIGHT_NEUTRAL,
            isDefault = true,
            updatedAtMillis = System.currentTimeMillis()
        )
        _uiState.update { st ->
            val exists = st.newsroomLooks.any { it.id == clamped.id }
            val updatedList = if (exists) {
                st.newsroomLooks.map { if (it.id == clamped.id) clamped else it.copy(isDefault = false) }
            } else {
                listOf(clamped) + st.newsroomLooks.map { it.copy(isDefault = false) }
            }
            val prevLooks = st.newsroomLooks
            synchronized(coreUndoStack) {
                coreUndoStack.addLast(
                    CoreUndoEntry(
                        label = "Overlays & look",
                        session = st.corePipelineSession,
                        looks = prevLooks
                    )
                )
                while (coreUndoStack.size > MAX_CORE_UNDO) coreUndoStack.removeFirst()
            }
            st.copy(
                newsroomLooks = updatedList,
                coreUndoDepth = coreUndoStack.size,
                lastUndoLabel = "Overlays & look",
                toastMessage = if (st.corePipelineSession.hasTalkingHead) {
                    "Overlays saved · tap Render Video to apply"
                } else {
                    "Overlays saved · will apply when rendered"
                }
            )
        }
        viewModelScope.launch {
            studioSaveMutex.withLock {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    localRepo.saveNewsroomLook(clamped)
                    localRepo.setDefaultNewsroomLook(clamped.id)
                }
            }
        }
    }

    /**
     * Updates the `TAG ABOVE TITLE` style (`"none"` -> `CLEAN`, `"breaking"` -> `BREAKING`,
     * `"developing"` -> `DEVELOPING`, `"explainer"` -> `EXCLUSIVE`) and persists to Room.
     */
    fun setTitleTagStyle(tag: String) {
        val style = BreakingNewsStyle.fromTitleTag(tag)
        setCoreBreakingStyle(style)
    }

    /** Updates the on-screen title in `Video look` and persists to Room. */
    fun updateTitleOnScreen(newTitle: String) {
        val clean = newTitle.trim()
        val current = _uiState.value.corePipelineSession
        commitCoreEdit(
            current.copy(
                title = clean.ifBlank { current.title },
                renderOptions = current.renderOptions.copy(chyronHeadline = clean)
            )
        )
        if (clean.isNotEmpty()) {
            val proj = _uiState.value.activeProject
            persistProject(
                proj.copy(
                    title = clean,
                    stageConfig = proj.stageConfig.copy(chyronHeadline = clean)
                )
            )
        }
    }

    /**
     * Calls real `POST /v1/ai-assist` (`mode = "polish_headline"`) on the Mac rig to rewrite
     * the active on-screen title, persisting the result to Room.
     */
    fun refreshHeadlineWithAi() {
        if (_uiState.value.isRefreshingHeadline) return
        val session = _uiState.value.corePipelineSession
        val activeProj = _uiState.value.activeProject
        val currentHeadline = session.renderOptions.chyronHeadline.trim()
            .ifBlank { session.title.trim() }
            .ifBlank { activeProj.stageConfig.chyronHeadline.trim() }
            .ifBlank { activeProj.title.trim() }
        val storyContext = session.fullStoryText.trim()
            .ifBlank { activeProj.ideaSpark.trim() }
            .ifBlank { currentHeadline }
        if (currentHeadline.isEmpty() && storyContext.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Load or write a story before refreshing the title.") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRefreshingHeadline = true, errorMessage = null) }
            val persisted = runCatching { profileStore.current() }.getOrDefault(_uiState.value.settings)
            val rigUrl = persisted.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
            val result = runCatching {
                val health = macRigGateway.resolveAndCheckHealth(rigUrl)
                macRigGateway.polishHeadline(
                    rigBaseUrl = health.resolvedUrl,
                    currentHeadline = currentHeadline,
                    storyContext = storyContext
                )
            }
            result.onSuccess { refreshed ->
                val clean = refreshed.trim()
                val latestSession = _uiState.value.corePipelineSession
                commitCoreEdit(
                    latestSession.copy(
                        title = clean,
                        renderOptions = latestSession.renderOptions.copy(chyronHeadline = clean)
                    )
                )
                val proj = _uiState.value.activeProject
                persistProject(
                    proj.copy(
                        title = clean,
                        stageConfig = proj.stageConfig.copy(chyronHeadline = clean)
                    )
                )
                _uiState.update {
                    it.copy(
                        isRefreshingHeadline = false,
                        toastMessage = "title refreshed",
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update {
                    it.copy(
                        isRefreshingHeadline = false,
                        errorMessage = "Title refresh failed: ${err.localizedMessage ?: "rig unreachable"}."
                    )
                }
            }
        }
    }

    /** Generates a backdrop plate for look [lookId] from [prompt] on the rig and attaches it. */
    fun generateBackdropForLook(lookId: String, prompt: String) {
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Describe the backdrop before generating.") }
            return
        }
        if (_uiState.value.isGeneratingBackdrop) return
        CoreStageWorker.ensureChannel(getApplication())
        _uiState.update { it.copy(isGeneratingBackdrop = true, errorMessage = null) }
        CoreStageWorker.enqueue(
            getApplication(),
            CoreStageWorker.OP_BACKDROP,
            mapOf(CoreStageWorker.KEY_LOOK_ID to lookId, CoreStageWorker.KEY_PROMPT to clean),
            unique = CoreStageWorker.UNIQUE_BACKDROP
        )
    }

    // =========================================================================
    // Phone-Only Voice Model Care & Studio Settings
    // =========================================================================

    fun setPhoneOnlyVoiceMode(enabled: Boolean) {
        if (enabled) {
            rigHealthCheckJob?.cancel()
        }
        _uiState.update { current ->
            current.copy(
                settings = current.settings.copy(
                    phoneOnlyVoiceMode = enabled,
                    providers = current.settings.providers.copy(useLanVoice = !enabled)
                ),
                statusNotice = if (enabled) {
                    "Phone-only voice mode active: zero Mac voice sync."
                } else {
                    "Network sync unlocked."
                }
            )
        }
        container.appScope.launch {
            profileStore.setPhoneOnlyVoiceMode(enabled)
        }
    }

    fun refreshVoiceModelCare(verifyChecksums: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            if (verifyChecksums) {
                _uiState.update { it.copy(isVerifyingVoiceFiles = true, errorMessage = null) }
            }
            val snapshot = runCatching {
                voiceModelCareManager.inspectLocalVoiceStorage(verifyChecksums = verifyChecksums)
            }.getOrNull()
            _uiState.update {
                it.copy(
                    voiceStorageSnapshot = snapshot ?: it.voiceStorageSnapshot,
                    isVerifyingVoiceFiles = false,
                    statusNotice = if (verifyChecksums && snapshot != null) {
                        "Verified ${snapshot.presentArtifactCount}/${snapshot.totalExpectedArtifacts} on-phone voice artifacts."
                    } else {
                        it.statusNotice
                    }
                )
            }
        }
    }

    fun startVoiceCareSampleRecording() {
        if (_uiState.value.isRecordingVoiceCareSample) return
        _uiState.update { it.copy(isRecordingVoiceCareSample = true, errorMessage = null) }
        vadAudioEngine.startMomentaryClutch(
            scope = viewModelScope,
            onError = { err ->
                _uiState.update {
                    it.copy(
                        isRecordingVoiceCareSample = false,
                        errorMessage = err
                    )
                }
            }
        )
    }

    fun stopVoiceCareSampleRecording() {
        if (!_uiState.value.isRecordingVoiceCareSample) return
        viewModelScope.launch {
            val outFile = voiceModelCareManager.nextSampleOutputFile()
            val saved = vadAudioEngine.stopMomentaryClutch(outFile)
            val snapshot = voiceModelCareManager.inspectLocalVoiceStorage(verifyChecksums = false)
            _uiState.update {
                it.copy(
                    isRecordingVoiceCareSample = false,
                    voiceStorageSnapshot = snapshot,
                    statusNotice = if (saved != null) {
                        "Saved voice sample ${saved.name} on phone."
                    } else {
                        null
                    },
                    errorMessage = if (saved == null) {
                        "No voiced speech detected in recording."
                    } else {
                        it.errorMessage
                    }
                )
            }
        }
    }

    fun addVoiceSamplePcmForCare(pcm16k: ShortArray, fileName: String? = null) {
        viewModelScope.launch {
            val saved = runCatching {
                voiceModelCareManager.writeWavSampleForCare(pcm16k, fileName)
            }
            val snapshot = voiceModelCareManager.inspectLocalVoiceStorage(verifyChecksums = false)
            saved.onSuccess { file ->
                _uiState.update {
                    it.copy(
                        voiceStorageSnapshot = snapshot,
                        statusNotice = "Saved ${file.name} on phone."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        voiceStorageSnapshot = snapshot,
                        errorMessage = err.localizedMessage ?: "Failed writing voice sample."
                    )
                }
            }
        }
    }

    fun deleteVoiceCareSample(fileName: String) {
        viewModelScope.launch {
            voiceModelCareManager.deleteVoiceSample(fileName)
            val snapshot = voiceModelCareManager.inspectLocalVoiceStorage(verifyChecksums = false)
            _uiState.update {
                it.copy(
                    voiceStorageSnapshot = snapshot,
                    statusNotice = "Removed $fileName from phone."
                )
            }
        }
    }

    fun importLocalVoiceModelUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(errorMessage = null) }
            val result = voiceModelCareManager.importLocalModelOrLoraUri(uri)
            val snapshot = voiceModelCareManager.inspectLocalVoiceStorage(verifyChecksums = false)
            result.onSuccess { imported ->
                _uiState.update {
                    it.copy(
                        voiceStorageSnapshot = snapshot,
                        statusNotice = "Imported ${imported.fileName} (${imported.sha256Hex.take(8)}) on phone."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        voiceStorageSnapshot = snapshot,
                        errorMessage = err.localizedMessage ?: "Failed importing model file."
                    )
                }
            }
        }
    }

    fun importLocalVoiceModelFile(file: File) {
        viewModelScope.launch {
            _uiState.update { it.copy(errorMessage = null) }
            val result = voiceModelCareManager.importLocalModelOrLoraFile(file)
            val snapshot = voiceModelCareManager.inspectLocalVoiceStorage(verifyChecksums = false)
            result.onSuccess { imported ->
                _uiState.update {
                    it.copy(
                        voiceStorageSnapshot = snapshot,
                        statusNotice = "Imported ${imported.fileName} (${imported.sha256Hex.take(8)}) on phone."
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        voiceStorageSnapshot = snapshot,
                        errorMessage = err.localizedMessage ?: "Failed importing model file."
                    )
                }
            }
        }
    }

    fun runOnPhoneVoiceQualityCheck() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isCheckingVoiceQuality = true, errorMessage = null) }
            val report = runCatching { voiceModelCareManager.runOnPhoneQualityCheck() }
            report.onSuccess { r ->
                _uiState.update {
                    it.copy(
                        isCheckingVoiceQuality = false,
                        voiceQualityReport = r,
                        statusNotice = r.summaryMessage
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCheckingVoiceQuality = false,
                        errorMessage = err.localizedMessage ?: "Quality check failed."
                    )
                }
            }
        }
    }

    fun observeClip(clipId: String): Flow<ClipRecord?> = localRepo.observeClip(clipId)

    private fun persistProject(updated: ScriptProject) {
        val stamped = updated.copy(updatedAtMillis = System.currentTimeMillis())
        _uiState.update { state ->
            val updatedList = if (state.projects.any { it.id == stamped.id }) {
                state.projects.map { if (it.id == stamped.id) stamped else it }
            } else {
                listOf(stamped) + state.projects
            }
            state.copy(activeProject = stamped, projects = updatedList)
        }
        viewModelScope.launch {
            scriptSaveMutex.withLock {
                localRepo.saveScript(stamped)
                profileStore.setActiveScriptId(stamped.id)
            }
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(statusNotice = null) }
    }

    private fun showStatusNotice(message: String) {
        val clean = message.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(statusNotice = clean) }
        viewModelScope.launch {
            kotlinx.coroutines.delay(5_000L)
            _uiState.update { st ->
                if (st.statusNotice == clean) st.copy(statusNotice = null) else st
            }
        }
    }

    fun showToast(message: String) {
        val clean = message.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(toastMessage = clean) }
        // Auto-dismiss so toasts like "look applied · render to see it" never pin the UI.
        viewModelScope.launch {
            kotlinx.coroutines.delay(4_000L)
            _uiState.update { st ->
                if (st.toastMessage == clean) st.copy(toastMessage = null) else st
            }
        }
    }

    fun dismissToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    /** Re-queries Room `clips` (`status == READY`) and `LocalGraphDatabase` replies to refresh `lastCompletedVideo`. */
    fun refreshLastCompletedVideo() {
        recomputeLastCompletedVideo(_uiState.value.clipCards)
    }

    private fun recomputeLastCompletedVideo(cards: List<ClipCardRow>) {
        val latestReady = cards
            .filter { it.status == RenderJobStatus.READY }
            .maxByOrNull { it.updatedAtMillis }
        if (latestReady == null) {
            _uiState.update { it.copy(lastCompletedVideo = null) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val clip = localRepo.getClipById(latestReady.id)
            if (clip == null || clip.status != RenderJobStatus.READY) {
                _uiState.update { it.copy(lastCompletedVideo = null) }
                return@launch
            }
            val latestSession = localRepo.getLatestCorePipelineSession()
            val scriptTranscript = if (clip.scriptId.isNotBlank()) {
                localRepo.getScriptById(clip.scriptId)?.let { proj ->
                    proj.activeBeats.joinToString(" ") { it.spokenText.trim() }
                        .trim()
                        .ifBlank { proj.ideaSpark.trim() }
                }?.takeIf { it.isNotBlank() }
            } else {
                null
            }
            val resolvedTranscript = when {
                latestSession != null &&
                    latestSession.finalClipId == clip.id &&
                    latestSession.fullStoryText.isNotBlank() -> latestSession.fullStoryText.trim()
                !scriptTranscript.isNullOrBlank() -> scriptTranscript
                clip.alignedWords.isNotEmpty() -> clip.alignedWords.joinToString(" ") { it.word }.trim()
                clip.chyronSubline.isNotBlank() -> clip.chyronSubline.trim()
                else -> clip.title.trim()
            }
            val cleanTitle = clip.title.trim()
                .ifBlank { clip.chyronHeadline.trim() }
                .ifBlank { "Untitled clip" }
            val thumbPath = casStore.fileForSha(clip.thumbHash, "jpg")?.absolutePath
                ?: casStore.fileForSha(clip.photoSha, "jpg")?.absolutePath
                ?: extractAndCacheVideoFrame1(clip)
            val topReply = resolveTopReplyQuestionFromGraph(cleanTitle, resolvedTranscript)
            val summary = LastVideoSummary(
                clipId = clip.id,
                title = cleanTitle,
                durationMs = clip.durationMs,
                updatedAtMillis = clip.updatedAtMillis,
                thumbFilePath = thumbPath,
                transcript = resolvedTranscript,
                topReplyQuestion = topReply,
                remoteThumbUrl = _uiState.value.remoteThumbUrls[clip.id]?.ifBlank { null },
                remoteVideoUrl = clip.remoteFinalUrl?.ifBlank { null }
            )
            _uiState.update { state ->
                val stillHasReady = state.clipCards.any { it.id == clip.id && it.status == RenderJobStatus.READY }
                if (stillHasReady) {
                    state.copy(lastCompletedVideo = summary)
                } else {
                    state.copy(lastCompletedVideo = null)
                }
            }
        }
    }

    private fun resolveTopReplyQuestionFromGraph(title: String, transcript: String): String? {
        val replies = runCatching {
            localGraphDatabase.getAllPosts()
                .map { it.record }
                .filter { it.isReplyToUser && it.text.isNotBlank() }
        }.getOrDefault(emptyList())
        if (replies.isEmpty()) return null

        val topicWords = Regex("[a-z0-9]{4,}")
            .findAll("$title $transcript".lowercase())
            .map { it.value }
            .toSet()

        val ranked = replies.sortedWith(
            compareByDescending<com.example.graph.GraphPostRecord> { it.text.contains('?') }
                .thenByDescending { post ->
                    val words = Regex("[a-z0-9]{4,}").findAll(post.text.lowercase()).map { it.value }.toSet()
                    words.count { it in topicWords }
                }
                .thenByDescending { it.createdAtEpochMs }
        )
        val best = ranked.firstOrNull() ?: return null
        return best.text
            .replace(Regex("^(?:@[A-Za-z0-9_]+\\s+)+"), "")
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    fun clearPendingShareIntent() {
        _uiState.update { it.copy(pendingShareIntent = null) }
    }

    fun consumeLiveNavToClip() {
        _uiState.update { it.copy(liveNavToClipId = null) }
    }

    fun refreshRemoteClips() {
        viewModelScope.launch {
            val baseUrl = _uiState.value.rigHealth.resolvedUrl.trim()
            if (baseUrl.isEmpty()) return@launch
            val renders = runCatching { macRigGateway.listRemoteRenders(baseUrl) }.getOrNull() ?: return@launch
            mergeRemoteRendersIntoRoom(renders)
        }
    }

    private suspend fun mergeRemoteRendersIntoRoom(renders: List<RemoteRenderSummary>) {
        if (renders.isEmpty()) return
        val thumbMap = renders.associate { it.id to it.thumbUrl }
        _uiState.update { it.copy(remoteThumbUrls = it.remoteThumbUrls + thumbMap) }
        val now = System.currentTimeMillis()
        renders.forEachIndexed { idx, item ->
            val existing = localRepo.getClipById(item.id)
            if (existing == null) {
                localRepo.upsertClip(
                    ClipRecord(
                        id = item.id,
                        scriptId = "",
                        jobId = item.id,
                        title = item.title,
                        photoSha = null,
                        voiceSha = null,
                        alignSha = null,
                        lipsyncSha = null,
                        finalSha = null,
                        status = RenderJobStatus.READY,
                        progressFraction = 1f,
                        stageDetail = "Ready",
                        errorMessage = null,
                        durationMs = item.durationMs,
                        waveformPeaks = emptyList(),
                        thumbHash = null,
                        alignedWords = emptyList(),
                        chyronHeadline = item.title,
                        chyronSubline = "",
                        remoteLipsyncUrl = null,
                        remoteFinalUrl = item.videoUrl,
                        exportedUri = null,
                        createdAtMillis = now - idx * 1_000L,
                        updatedAtMillis = now - idx * 1_000L
                    )
                )
            } else if (existing.remoteFinalUrl.isNullOrBlank()) {
                localRepo.upsertClip(existing.copy(remoteFinalUrl = item.videoUrl))
            }
        }
    }

    fun exportClip(clip: ClipRecord, openShareSheet: Boolean = false) {
        viewModelScope.launch {
            _uiState.update { it.copy(exportState = ExportState.EXPORTING, errorMessage = null) }
            val result = clipExporter.exportClip(
                finalSha = clip.finalSha,
                remoteFinalUrl = clip.remoteFinalUrl,
                projectTitle = clip.title
            )
            result.onSuccess { exported ->
                localRepo.markClipExported(clip.id, exported.mediaStoreUri.toString())
                _uiState.update {
                    it.copy(
                        exportState = ExportState.EXPORTED,
                        pendingShareIntent = if (openShareSheet) exported.shareIntent else null
                    )
                }
                showToast("Saved to Photos.")
                showStatusNotice("Saved to Photos.")
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        exportState = ExportState.IDLE,
                        errorMessage = err.localizedMessage ?: "Export failed."
                    )
                }
            }
        }
    }

    fun setBrandChannel(channel: BrandChannel) {
        viewModelScope.launch { profileStore.setBrandChannel(channel) }
    }

    fun setHardwareTheme(theme: com.example.data.HardwareTheme) {
        _uiState.update { st ->
            st.copy(
                settings = st.settings.copy(hardwareTheme = theme),
                toastMessage = "Finish: ${theme.label}"
            )
        }
        viewModelScope.launch { profileStore.setHardwareTheme(theme) }
    }

    private fun CorePipelineSession.withoutHeadAndCut(): CorePipelineSession {
        if (!hasTalkingHead && !hasFinalVideo && pendingHeadJobId.isNullOrBlank()) return this
        return copy(
            talkingHeadJobId = null,
            pendingHeadJobId = null,
            talkingHeadSha = null,
            talkingHeadVideoUrl = null,
            finalClipId = null,
            finalVideoSha = null,
            finalVideoUrl = null,
            lastCutSignature = null,
            updatedAtMillis = maxOf(System.currentTimeMillis(), updatedAtMillis + 1L)
        )
    }

    private fun CorePipelineSession.withoutVoiceAndHead(): CorePipelineSession {
        if (!hasTtsAudio && !hasTalkingHead && !hasFinalVideo && pendingHeadJobId.isNullOrBlank()) return this
        return copy(
            ttsVoiceSha = null,
            ttsAudioUrl = null,
            talkingHeadJobId = null,
            pendingHeadJobId = null,
            talkingHeadSha = null,
            talkingHeadVideoUrl = null,
            finalClipId = null,
            finalVideoSha = null,
            finalVideoUrl = null,
            lastCutSignature = null,
            updatedAtMillis = maxOf(System.currentTimeMillis(), updatedAtMillis + 1L)
        )
    }

    fun setRigVoiceBackend(backend: String) {
        val clean = backend.trim().lowercase().ifBlank { "auto" }
        val changed = !_uiState.value.settings.rigVoiceBackend.equals(clean, ignoreCase = true)
        val label = _uiState.value.studioRigOptions?.voiceBackends?.firstOrNull { it.id == clean }?.label ?: clean
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = if (changed) st.corePipelineSession.withoutVoiceAndHead() else st.corePipelineSession
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(rigVoiceBackend = clean),
                toastMessage = "Voice engine: $label"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setRigVoiceBackend(clean)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    fun setRigVideoBackend(backend: String) {
        val clean = backend.trim().lowercase().ifBlank { "heygen" }
        val changed = !_uiState.value.settings.rigVideoBackend.equals(clean, ignoreCase = true)
        val label = _uiState.value.studioRigOptions?.videoBackends?.firstOrNull { it.id == clean }?.label ?: clean
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = if (changed) st.corePipelineSession.withoutHeadAndCut() else st.corePipelineSession
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(rigVideoBackend = clean),
                toastMessage = "Video provider: $label"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setRigVideoBackend(clean)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    private fun extractAndCacheVideoFrame1(clip: ClipRecord): String? {
        val app = getApplication<Application>()
        val cachedThumb = File(app.cacheDir, "frame1_${clip.id}.jpg")
        if (cachedThumb.isFile && cachedThumb.length() > 0L) return cachedThumb.absolutePath
        val localVideo = casStore.fileForSha(clip.finalSha, "mp4")
            ?: casStore.fileForSha(clip.lipsyncSha, "mp4")
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            when {
                localVideo != null && localVideo.isFile -> retriever.setDataSource(localVideo.absolutePath)
                !clip.remoteFinalUrl.isNullOrBlank() -> retriever.setDataSource(clip.remoteFinalUrl, HashMap())
                else -> return null
            }
            val bmp = retriever.getFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
                ?: return null
            val bytes = ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                bmp.recycle()
                out.toByteArray()
            }
            if (bytes.isEmpty()) return null
            cachedThumb.writeBytes(bytes)
            cachedThumb.absolutePath
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Perturbs the active portrait photo (outfit, setting, window, lighting) on the Mac Studio rig
     * (`POST /v1/studio/perturb-portrait`), saves the new JPEG into CAS + savedAvatarPhotoShas,
     * and makes it the active portrait across all providers.
     */
    fun perturbActivePortrait(prompt: String) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Describe how to change the outfit, setting, or lighting.") }
            return
        }
        if (_uiState.value.isPerturbingPortrait) return
        _uiState.update {
            it.copy(
                isPerturbingPortrait = true,
                perturbStatusLabel = "Perturbing portrait…",
                errorMessage = null
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val st = _uiState.value
                val health = macRigGateway.resolveAndCheckHealth(st.settings.tailscaleRigUrl)
                var srcSha = (st.activeProject.stageConfig.photoSha ?: st.settings.persona.defaultPhotoSha)
                    .takeIf { !it.isNullOrBlank() }
                if (srcSha == null && st.settings.heygenLookId.isNotBlank()) {
                    val lookUrl = st.studioRigOptions?.heygenLooks
                        ?.firstOrNull { it.id == st.settings.heygenLookId }
                        ?.previewImageUrl?.trim().orEmpty()
                    if (lookUrl.startsWith("http://") || lookUrl.startsWith("https://")) {
                        srcSha = runCatching {
                            val conn = java.net.URL(lookUrl).openConnection() as java.net.HttpURLConnection
                            conn.connectTimeout = 5_000
                            conn.readTimeout = 8_000
                            val bytes = conn.inputStream.use { it.readBytes() }
                            if (bytes.isNotEmpty()) casStore.putBytes(bytes, "jpg").sha256 else null
                        }.getOrNull()
                    }
                }
                val aspect = st.corePipelineSession.renderOptions.aspect.ifBlank { "9:16" }
                val stored = macRigGateway.perturbPortrait(
                    rigBaseUrl = health.resolvedUrl,
                    prompt = cleanPrompt,
                    aspect = aspect,
                    photoSha = srcSha
                )
                studioSaveMutex.withLock {
                    profileStore.setDefaultPhotoSha(stored.sha256)
                    profileStore.setHeygenLookId("")
                    val curProj = _uiState.value.activeProject
                    val updatedProj = curProj.copy(stageConfig = curProj.stageConfig.copy(photoSha = stored.sha256))
                    persistProject(updatedProj)
                    val invalidated = _uiState.value.corePipelineSession.withoutHeadAndCut()
                    val headCleared = invalidated !== _uiState.value.corePipelineSession
                    if (headCleared) localRepo.saveCorePipelineSession(invalidated)
                    val nextSaved = (listOf(stored.sha256) + _uiState.value.settings.savedAvatarPhotoShas).distinct().take(12)
                    _uiState.update { cur ->
                        cur.copy(
                            isPerturbingPortrait = false,
                            perturbStatusLabel = null,
                            activeProject = updatedProj,
                            corePipelineSession = invalidated,
                            exportState = if (headCleared) ExportState.IDLE else cur.exportState,
                            settings = cur.settings.copy(
                                heygenLookId = "",
                                savedAvatarPhotoShas = nextSaved,
                                persona = cur.settings.persona.copy(defaultPhotoSha = stored.sha256)
                            ),
                            toastMessage = "Portrait perturbed & selected"
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isPerturbingPortrait = false,
                        perturbStatusLabel = null,
                        errorMessage = "Portrait edit failed: ${e.localizedMessage ?: "rig error"}"
                    )
                }
            }
        }
    }

    fun setVoicePace(pace: Float) {
        val clamped = (Math.round(pace.coerceIn(0.80f, 1.25f) * 20f) / 20f)
        val changed = kotlin.math.abs(_uiState.value.settings.voicePace - clamped) >= 0.01f
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = if (changed) st.corePipelineSession.withoutVoiceAndHead() else st.corePipelineSession
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(voicePace = clamped)
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setVoicePace(clamped)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    fun setVoiceExpressiveness(expressiveness: Float) {
        val clamped = (Math.round(expressiveness.coerceIn(0f, 1f) * 20f) / 20f)
        val changed = kotlin.math.abs(_uiState.value.settings.voiceExpressiveness - clamped) >= 0.01f
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = if (changed) st.corePipelineSession.withoutVoiceAndHead() else st.corePipelineSession
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(voiceExpressiveness = clamped)
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setVoiceExpressiveness(clamped)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    fun startCustomVoiceRefRecording() {
        if (_uiState.value.isRecordingCustomVoiceRef) return
        _uiState.update { it.copy(isRecordingCustomVoiceRef = true, errorMessage = null) }
        vadAudioEngine.startMomentaryClutch(
            scope = viewModelScope,
            onError = { err ->
                _uiState.update { it.copy(isRecordingCustomVoiceRef = false, errorMessage = err) }
            }
        )
    }

    fun stopCustomVoiceRefRecording() {
        if (!_uiState.value.isRecordingCustomVoiceRef) return
        viewModelScope.launch(Dispatchers.IO) {
            val scratch = casStore.createTempScratchFile("voice_ref_", "wav")
            val saved = vadAudioEngine.stopMomentaryClutch(scratch)
            if (saved == null || !saved.exists() || saved.length() <= 44L) {
                _uiState.update {
                    it.copy(isRecordingCustomVoiceRef = false, errorMessage = "Hold and speak for a few seconds to capture a voice reference.")
                }
                return@launch
            }
            val stored = casStore.putFile(saved, "wav")
            saved.delete()
            studioSaveMutex.withLock {
                profileStore.setCustomVoiceRefSha(stored.sha256)
                val invalidated = _uiState.value.corePipelineSession.withoutVoiceAndHead()
                val cleared = invalidated !== _uiState.value.corePipelineSession
                if (cleared) localRepo.saveCorePipelineSession(invalidated)
                _uiState.update { st ->
                    st.copy(
                        isRecordingCustomVoiceRef = false,
                        corePipelineSession = invalidated,
                        exportState = if (cleared) ExportState.IDLE else st.exportState,
                        settings = st.settings.copy(customVoiceRefSha = stored.sha256),
                        toastMessage = "Custom voice clone reference saved"
                    )
                }
            }
        }
    }

    fun clearCustomVoiceRef() {
        val changed = _uiState.value.settings.customVoiceRefSha.isNotBlank()
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = if (changed) st.corePipelineSession.withoutVoiceAndHead() else st.corePipelineSession
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(customVoiceRefSha = ""),
                toastMessage = "Reset to studio voice reference"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setCustomVoiceRefSha("")
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    fun auditionVoiceModel() {
        if (_uiState.value.isAuditioningVoice) return
        _uiState.update { it.copy(isAuditioningVoice = true, errorMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val st = _uiState.value
                val health = macRigGateway.resolveAndCheckHealth(st.settings.tailscaleRigUrl)
                val sampleLine = st.corePipelineSession.clauses
                    .firstOrNull { it.spokenText.isNotBlank() }
                    ?.spokenText
                    ?.take(140)
                    ?: "Aircheck voice studio check. Testing pace, tone, and clarity before rendering."
                val res = macRigGateway.synthesizeCoreStoryTts(
                    rigBaseUrl = health.resolvedUrl,
                    projectId = "voice_audition",
                    clauses = listOf(CoreStoryClause(id = "audition_0", index = 0, spokenText = sampleLine)),
                    task = null,
                    voiceBackend = st.settings.rigVoiceBackend.ifBlank { "auto" },
                    voicePace = st.settings.voicePace,
                    voiceExpressiveness = st.settings.voiceExpressiveness,
                    referenceWavSha = st.settings.customVoiceRefSha.takeIf { it.isNotBlank() }
                )
                val stored = macRigGateway.downloadAudioWavToCas(res.audioUrl)
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    playerController.prepareUri(Uri.fromFile(stored.file), autoPlay = true)
                }
                _uiState.update {
                    it.copy(isAuditioningVoice = false, toastMessage = "Playing voice preview")
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isAuditioningVoice = false,
                        errorMessage = "Voice preview failed: ${e.localizedMessage ?: "rig offline"}"
                    )
                }
            }
        }
    }

    fun selectSavedCustomAvatarPhoto(photoSha: String) {
        val clean = photoSha.trim()
        if (clean.isEmpty()) return
        val curProj = _uiState.value.activeProject
        val updatedProj = curProj.copy(stageConfig = curProj.stageConfig.copy(photoSha = clean))
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = st.corePipelineSession.withoutHeadAndCut()
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                activeProject = updatedProj,
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(
                    heygenLookId = "",
                    persona = st.settings.persona.copy(defaultPhotoSha = clean)
                ),
                toastMessage = "Talking head photo updated"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setDefaultPhotoSha(clean)
                profileStore.setHeygenLookId("")
                persistProject(updatedProj)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    fun toggleVideoProviderActive(backendId: String) {
        val clean = backendId.trim().lowercase()
        if (clean.isEmpty()) return
        val st = _uiState.value
        val options = st.studioRigOptions?.videoBackends.orEmpty()
        val targetOpt = options.firstOrNull { it.id.equals(clean, ignoreCase = true) }
        if (targetOpt != null && !targetOpt.available) {
            showToast("${targetOpt.label} unavailable: ${targetOpt.detail.ifBlank { "offline on rig" }}")
            return
        }
        val currentlyDisabled = clean in st.settings.disabledVideoBackends
        val enable = currentlyDisabled
        if (!enable) {
            val remaining = options.filter {
                it.available && !it.id.equals(clean, ignoreCase = true) && it.id.lowercase() !in st.settings.disabledVideoBackends
            }
            if (remaining.isEmpty()) {
                showToast("Keep at least one video provider active")
                return
            }
            if (st.settings.rigVideoBackend.equals(clean, ignoreCase = true)) {
                setRigVideoBackend(remaining.first().id)
            }
        } else {
            setRigVideoBackend(clean)
        }
        val nextSet = if (enable) st.settings.disabledVideoBackends - clean else st.settings.disabledVideoBackends + clean
        _uiState.update { cur -> cur.copy(settings = cur.settings.copy(disabledVideoBackends = nextSet)) }
        viewModelScope.launch { profileStore.toggleVideoBackendEnabled(clean, enable) }
    }

    fun toggleVoiceProviderActive(backendId: String) {
        val clean = backendId.trim().lowercase()
        if (clean.isEmpty()) return
        val st = _uiState.value
        val options = st.studioRigOptions?.voiceBackends.orEmpty()
        val targetOpt = options.firstOrNull { it.id.equals(clean, ignoreCase = true) }
        if (targetOpt != null && !targetOpt.available) {
            showToast("${targetOpt.label} unavailable: ${targetOpt.detail.ifBlank { "offline on rig" }}")
            return
        }
        val currentlyDisabled = clean in st.settings.disabledVoiceBackends
        val enable = currentlyDisabled
        if (!enable) {
            val remaining = options.filter {
                it.available && !it.id.equals(clean, ignoreCase = true) && it.id.lowercase() !in st.settings.disabledVoiceBackends
            }
            if (remaining.isEmpty()) {
                showToast("Keep at least one TTS provider active")
                return
            }
            if (st.settings.rigVoiceBackend.equals(clean, ignoreCase = true)) {
                setRigVoiceBackend(remaining.first().id)
            }
        }
        val nextSet = if (enable) st.settings.disabledVoiceBackends - clean else st.settings.disabledVoiceBackends + clean
        _uiState.update { cur -> cur.copy(settings = cur.settings.copy(disabledVoiceBackends = nextSet)) }
        viewModelScope.launch { profileStore.toggleVoiceBackendEnabled(clean, enable) }
    }

    fun setHeygenLookId(lookId: String) {
        val clean = lookId.trim()
        val lookOpt = _uiState.value.studioRigOptions?.heygenLooks?.firstOrNull { it.id == clean }
        val lookName = lookOpt?.name ?: clean.take(10)
        val clearedProj = _uiState.value.activeProject.let { p ->
            p.copy(stageConfig = p.stageConfig.copy(photoSha = null))
        }
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = st.corePipelineSession.withoutHeadAndCut()
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                activeProject = clearedProj,
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(
                    heygenLookId = clean,
                    persona = st.settings.persona.copy(defaultPhotoSha = "")
                ),
                toastMessage = "Talking head: $lookName"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setHeygenLookId(clean)
                profileStore.setDefaultPhotoSha("")
                persistProject(clearedProj)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
            // Cache the portrait JPEG into CAS so local MLX providers (LongCat / AvatarForcing / MuseTalk)
            // and Newsroom/Backdrop previews use this exact portrait automatically!
            val previewUrl = lookOpt?.previewImageUrl?.trim().orEmpty()
            if (previewUrl.startsWith("http://") || previewUrl.startsWith("https://")) {
                val cachedSha = runCatching {
                    val conn = java.net.URL(previewUrl).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 5_000
                    conn.readTimeout = 8_000
                    val rawBytes = conn.inputStream.use { it.readBytes() }
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
                    val jpgBytes = if (bmp != null) {
                        ByteArrayOutputStream().use { out ->
                            bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
                            bmp.recycle()
                            out.toByteArray()
                        }
                    } else {
                        rawBytes
                    }
                    if (jpgBytes.isNotEmpty()) casStore.putBytes(jpgBytes, "jpg").sha256 else null
                }.getOrNull()
                if (!cachedSha.isNullOrBlank()) {
                    studioSaveMutex.withLock {
                        if (_uiState.value.settings.heygenLookId == clean) {
                            profileStore.setDefaultPhotoSha(cachedSha)
                            val curProj = _uiState.value.activeProject
                            val updatedProj = curProj.copy(stageConfig = curProj.stageConfig.copy(photoSha = cachedSha))
                            _uiState.update { st ->
                                st.copy(
                                    activeProject = updatedProj,
                                    settings = st.settings.copy(persona = st.settings.persona.copy(defaultPhotoSha = cachedSha))
                                )
                            }
                            persistProject(updatedProj)
                        }
                    }
                }
            }
        }
    }

    fun setHeygenEngine(engine: String) {
        val clean = engine.trim().lowercase().ifBlank { "heygen-avatar-6" }
        val changed = !_uiState.value.settings.heygenEngine.equals(clean, ignoreCase = true)
        val label = _uiState.value.studioRigOptions?.heygenEngines?.firstOrNull { it.id == clean }?.label ?: clean
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val adjustedRes = when {
                clean.startsWith("heygen-avatar-6") && st.settings.heygenResolution == "720p" -> "1080p"
                !clean.startsWith("heygen-avatar-6") && st.settings.heygenResolution == "2k" -> "1080p"
                else -> st.settings.heygenResolution.ifBlank { "1080p" }
            }
            val nextSession = if (changed) st.corePipelineSession.withoutHeadAndCut() else st.corePipelineSession
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(heygenEngine = clean, heygenResolution = adjustedRes),
                toastMessage = "HeyGen engine: $label"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setHeygenEngine(clean)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    fun setHeygenResolution(resolution: String) {
        val clean = resolution.trim().lowercase().ifBlank { "1080p" }
        val changed = !_uiState.value.settings.heygenResolution.equals(clean, ignoreCase = true)
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = if (changed) st.corePipelineSession.withoutHeadAndCut() else st.corePipelineSession
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(heygenResolution = clean),
                toastMessage = "Video quality: ${clean.uppercase()}"
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setHeygenResolution(clean)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    fun setHeygenMotionPrompt(prompt: String) {
        val clean = prompt.trim().take(400)
        val changed = _uiState.value.settings.heygenMotionPrompt.trim() != clean
        var sessionToPersist: CorePipelineSession? = null
        _uiState.update { st ->
            val nextSession = if (changed) st.corePipelineSession.withoutHeadAndCut() else st.corePipelineSession
            if (nextSession !== st.corePipelineSession) sessionToPersist = nextSession
            st.copy(
                corePipelineSession = nextSession,
                exportState = if (nextSession !== st.corePipelineSession) ExportState.IDLE else st.exportState,
                settings = st.settings.copy(heygenMotionPrompt = clean)
            )
        }
        showToast("Motion prompt saved.")
        viewModelScope.launch(Dispatchers.IO) {
            studioSaveMutex.withLock {
                profileStore.setHeygenMotionPrompt(clean)
                sessionToPersist?.let { localRepo.saveCorePipelineSession(it) }
            }
        }
    }

    fun loadStudioRigOptions(refresh: Boolean = false) {
        val currentState = _uiState.value
        val fallbackUrl = currentState.settings.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingStudioOptions = true, studioOptionsError = null) }
            val result = runCatching {
                val persistedUrl = runCatching { profileStore.current().tailscaleRigUrl.trim() }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                val effectiveCandidate = when {
                    currentState.rigHealth.status == RigConnectionStatus.ONLINE &&
                        currentState.rigHealth.resolvedUrl.isNotBlank() -> currentState.rigHealth.resolvedUrl.trim()
                    !persistedUrl.isNullOrBlank() -> persistedUrl
                    else -> fallbackUrl
                }
                val baseUrl = runCatching { macRigGateway.resolveAndCheckHealth(effectiveCandidate).resolvedUrl }
                    .getOrDefault(effectiveCandidate)
                macRigGateway.fetchStudioOptions(baseUrl, refresh = refresh)
            }
            result.onSuccess { opts ->
                _uiState.update {
                    it.copy(
                        studioRigOptions = opts,
                        isLoadingStudioOptions = false,
                        studioOptionsError = opts.heygenError
                    )
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update {
                    it.copy(
                        isLoadingStudioOptions = false,
                        studioOptionsError = err.localizedMessage ?: "Connect to Mac Studio to load voice & HeyGen options."
                    )
                }
            }
        }
    }

    fun clearCasCache() {
        viewModelScope.launch {
            casStore.clearAllCache()
            _uiState.update { it.copy(statusNotice = "Cache cleared.") }
        }
    }

    fun saveTailscaleRigUrl(url: String) {
        val trimmed = url.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
        viewModelScope.launch {
            profileStore.setTailscaleRigUrl(trimmed)
            _uiState.update {
                it.copy(
                    rigHealth = RigHealthUiState(resolvedUrl = trimmed),
                    statusNotice = "Studio server URL saved."
                )
            }
            testMacRigConnection(trimmed)
        }
    }

    fun testMacRigConnection(overrideUrl: String? = null) {
        val candidate = overrideUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: _uiState.value.settings.tailscaleRigUrl.trim().ifBlank { DEFAULT_MAC_RIG_LAN_URL }
        rigHealthCheckJob?.cancel()
        rigHealthCheckJob = viewModelScope.launch {
            _uiState.update {
                it.copy(rigHealth = RigHealthUiState(status = RigConnectionStatus.CHECKING, resolvedUrl = candidate))
            }
            val result = runCatching { macRigGateway.resolveAndCheckHealth(candidate) }
            result.onSuccess { health ->
                _uiState.update {
                    it.copy(
                        rigHealth = RigHealthUiState(
                            status = RigConnectionStatus.ONLINE,
                            resolvedUrl = health.resolvedUrl,
                            loraVersion = health.loraVersion,
                            bundleVersion = health.bundleVersion,
                            pendingPreferences = health.pendingPreferences,
                            renderBridgeAvailable = health.renderBridgeAvailable,
                            errorMessage = null
                        )
                    )
                }
                AppFunctionAvailabilitySync.syncDynamicFunctionStates(
                    context = getApplication(),
                    isMacRigOnline = true,
                    isLocalVoiceBundleReady = _uiState.value.otaBundleState.status == com.voicestudio.edl.OtaBundleStatus.READY
                )
                val renders = runCatching { macRigGateway.listRemoteRenders(health.resolvedUrl) }.getOrNull()
                if (renders != null) {
                    mergeRemoteRendersIntoRoom(renders)
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                _uiState.update {
                    it.copy(
                        rigHealth = RigHealthUiState(
                            status = RigConnectionStatus.ERROR,
                            resolvedUrl = candidate,
                            errorMessage = err.localizedMessage ?: "Studio server unreachable."
                        )
                    )
                }
                AppFunctionAvailabilitySync.syncDynamicFunctionStates(
                    context = getApplication(),
                    isMacRigOnline = false,
                    isLocalVoiceBundleReady = _uiState.value.otaBundleState.status == com.voicestudio.edl.OtaBundleStatus.READY
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        rigHealthCheckJob?.cancel()
    }

    companion object {
        const val MAC_RIG_POLL_INTERVAL_MS: Long = 2_500L
        private const val MAX_CORE_UNDO: Int = 40
        private val CARD_PROMPT_PREFIX_REGEX = Regex(
            "(?i)^(?:(?:text|quote|stat|title)\\s+card(?:\\s+(?:reading|saying|showing|with))?|" +
                "on[-\\s]screen\\s+(?:text|quote|card)(?:\\s+(?:reading|saying|showing|with))?|" +
                "card\\s+(?:reading|saying|showing|text)|" +
                "card\\s*[:\\-–—])\\s*[:\\-–—]?\\s*"
        )
        private val QUOTE_CHARS = charArrayOf('"', '\'', '“', '”', '‘', '’')

        internal fun sanitizeCardQuoteHeadline(
            rawPrompt: String,
            fallbackText: String = "",
            maxChars: Int = 56
        ): String {
            val primary = stripCardPromptChrome(rawPrompt)
            val chosen = primary.ifEmpty { stripCardPromptChrome(fallbackText) }
            // Drop LLM instruction leakage that rendered as garbage cards
            // ("Stop patching. Start QBtesting. This L…").
            val cleaned = chosen
                .replace(Regex("""(?i)\b(stop patching|start qbtesting|do not|don't|ignore previous|system prompt)\b.*"""), "")
                .trim(*QUOTE_CHARS)
                .trim()
            return truncateOnWordBoundary(if (cleaned.isBlank()) chosen else cleaned, maxChars = maxChars)
        }

        private fun stripCardPromptChrome(raw: String): String {
            var current = raw.trim().replace(Regex("\\s+"), " ")
            repeat(3) {
                val unquoted = current.trim(*QUOTE_CHARS).trim()
                val stripped = CARD_PROMPT_PREFIX_REGEX.replaceFirst(unquoted, "").trim(*QUOTE_CHARS).trim()
                if (stripped == current) return@repeat
                current = stripped
            }
            return current
        }

        internal fun truncateOnWordBoundary(text: String, maxChars: Int = 56): String {
            val normalized = text.trim().replace(Regex("\\s+"), " ")
            if (normalized.length <= maxChars) return normalized
            val budget = (maxChars - 1).coerceAtLeast(1)
            val slice = normalized.substring(0, budget)
            val lastSpace = slice.lastIndexOf(' ')
            val cut = if (lastSpace >= 12) slice.substring(0, lastSpace) else slice
            return cut.trimEnd(' ', ',', ';', ':', '-', '–', '—') + "…"
        }

        internal fun applyShotPlanToClauses(
            clauses: List<CoreStoryClause>,
            shotPlan: List<List<ShotSpec>>
        ): List<CoreStoryClause> {
            val nonEmptyBeats = shotPlan.filter { it.isNotEmpty() }
            if (clauses.isEmpty() || nonEmptyBeats.isEmpty()) return clauses

            val beatIndexByClause = IntArray(clauses.size) { cIdx ->
                ((cIdx * nonEmptyBeats.size) / clauses.size).coerceIn(0, nonEmptyBeats.lastIndex)
            }
            val clausesPerBeat = IntArray(nonEmptyBeats.size)
            val seenPerBeat = IntArray(nonEmptyBeats.size)
            for (bIdx in beatIndexByClause) {
                clausesPerBeat[bIdx]++
            }

            return clauses.mapIndexed { cIdx, clause ->
                val bIdx = beatIndexByClause[cIdx]
                val localOffset = seenPerBeat[bIdx]++
                val bucketSize = clausesPerBeat[bIdx].coerceAtLeast(1)
                val beatShots = nonEmptyBeats[bIdx]
                val chosenShot = if (bucketSize == 1 && beatShots.size > 1) {
                    val defaultCount = ShotType.defaultTypesForBeat(bIdx).size
                    if (beatShots.size > defaultCount) {
                        beatShots.last()
                    } else {
                        beatShots.first()
                    }
                } else {
                    val sIdx = ((localOffset * beatShots.size) / bucketSize).coerceIn(0, beatShots.lastIndex)
                    beatShots[sIdx]
                }

                when (chosenShot.type) {
                    ShotType.PIP, ShotType.BROLL -> {
                        val cue = chosenShot.prompt.trim().ifBlank { clause.spokenText.take(48) }
                        clause.copy(
                            segmentMode = BrollSegmentMode.BROLL_CUTAWAY,
                            brollCaption = cue,
                            bRollPrompt = chosenShot.prompt.trim().ifBlank { clause.spokenText.take(72) },
                            shotTypeWire = chosenShot.type.wireValue
                        )
                    }
                    ShotType.FACE, ShotType.CARD -> {
                        clause.copy(
                            segmentMode = BrollSegmentMode.TALKING_HEAD,
                            shotTypeWire = chosenShot.type.wireValue
                        )
                    }
                }
            }
        }
    }
}
