package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.sharp.Mic
import androidx.compose.material.icons.sharp.PlayArrow
import androidx.compose.material.icons.sharp.Stop
import com.example.ui.clipstudio.StudioTickRuler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.sharp.Add
import androidx.compose.material.icons.sharp.ChevronRight
import androidx.compose.material.icons.sharp.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.R
import com.example.data.BrandChannel
import com.example.data.HardwareTheme
import com.example.data.local.CasMediaStore
import com.example.ui.RigConnectionStatus
import com.example.ui.StudioUiState
import com.example.ui.clipstudio.PulseSettingsCard
import com.example.ui.clipstudio.StudioToast
import com.example.ui.design.AcCard
import com.example.ui.design.AcDisplay
import com.example.ui.design.AcEngravedBracket
import com.example.ui.design.AcField
import com.example.ui.design.AcKey
import com.example.ui.design.AcKeySize
import com.example.ui.design.AcKoPad
import com.example.ui.design.AcKoPadTone
import com.example.ui.design.AcLed
import com.example.ui.design.AcOpTile
import com.example.ui.design.AcOpTileGrid
import com.example.ui.design.AcTokens
import com.example.ui.design.AcTxTogglePill
import com.example.ui.design.AcType

/**
 * Identity-First Hardware Studio Settings (v3.2 approved by Ryan 2026-11-28):
 * 01 · Talking Head Photo (enshrined top-level avatar bank above all providers)
 * 02 · Voice Model (K.O. II mechanical pad bank)
 * 03 · Image & Video Gen Providers Active (TX-6 orange-bar multi-toggles)
 * 04 · TTS Providers Active (TX-6 orange-bar multi-toggles)
 * 05 · On This Phone / Overlays / Activity
 * 06 · Chassis Finish (relocated from top header!) & Mac Studio Rig
 */
@Composable
fun SystemDeckSheet(
    uiState: StudioUiState,
    onSelectChannel: (BrandChannel) -> Unit,
    onClearCasCache: () -> Unit,
    onClose: () -> Unit,
    onSaveTailscaleRigUrl: (String) -> Unit,
    onTestRigConnection: (String) -> Unit,
    onOpenNewsroomStudio: () -> Unit = {},
    onSelectHardwareTheme: ((HardwareTheme) -> Unit)? = null,
    onLoadActivity: (suspend () -> List<String>)? = null,
    onDeviceModels: (@Composable () -> Unit)? = null,
    onLoadStudioOptions: ((refresh: Boolean) -> Unit)? = null,
    onSelectVoiceBackend: ((String) -> Unit)? = null,
    onSelectVideoBackend: ((String) -> Unit)? = null,
    onSelectHeygenLook: ((String) -> Unit)? = null,
    onSelectHeygenEngine: ((String) -> Unit)? = null,
    onSelectHeygenResolution: ((String) -> Unit)? = null,
    onSaveHeygenMotionPrompt: ((String) -> Unit)? = null,
    casStore: CasMediaStore? = null,
    onImportAvatarPhoto: ((Uri) -> Unit)? = null,
    onSelectCustomAvatarPhoto: ((String) -> Unit)? = null,
    onToggleVideoBackendActive: ((String) -> Unit)? = null,
    onToggleVoiceBackendActive: ((String) -> Unit)? = null,
    onSetVoicePace: ((Float) -> Unit)? = null,
    onSetVoiceExpressiveness: ((Float) -> Unit)? = null,
    onStartVoiceRefRecording: (() -> Unit)? = null,
    onStopVoiceRefRecording: (() -> Unit)? = null,
    onClearVoiceRef: (() -> Unit)? = null,
    onAuditionVoice: (() -> Unit)? = null,
    onShowToast: ((String) -> Unit)? = null,
    onDismissToast: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val rigHealth = uiState.rigHealth
    var rigUrlDraft by remember(uiState.settings.tailscaleRigUrl) {
        mutableStateOf(uiState.settings.tailscaleRigUrl)
    }

    val rigStatusLabel = when (rigHealth.status) {
        RigConnectionStatus.IDLE -> "Not tested"
        RigConnectionStatus.CHECKING -> "Checking…"
        RigConnectionStatus.ONLINE -> "Connected"
        RigConnectionStatus.ERROR -> "Offline"
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AcTokens.Chassis)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Clean top header: ONLY Title + Close SIGMA pocket key (NO theme switcher in top bar!).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Studio settings",
                    style = AcType.Title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                AcKey(
                    icon = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.cd_close_sheet),
                    onClick = onClose,
                    size = AcKeySize.Small,
                    modifier = Modifier.testTag("close_system_deck_button")
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .testTag("system_deck_lazy_list"),
                contentPadding = PaddingValues(start = 14.dp, top = 4.dp, end = 14.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // 01–04: Identity-First Photo Avatar, Voice Model, and Active Provider Pools
                if (onLoadStudioOptions != null &&
                    onSelectVoiceBackend != null &&
                    onSelectHeygenLook != null &&
                    onSelectHeygenEngine != null &&
                    onSelectHeygenResolution != null &&
                    onSaveHeygenMotionPrompt != null
                ) {
                    item(key = "voice_heygen_card") {
                        IdentityAndProviderPoolsSection(
                            uiState = uiState,
                            casStore = casStore,
                            onLoadOptions = onLoadStudioOptions,
                            onSelectVoiceBackend = onSelectVoiceBackend,
                            onSelectVideoBackend = onSelectVideoBackend ?: {},
                            onSelectHeygenLook = onSelectHeygenLook,
                            onSelectHeygenEngine = onSelectHeygenEngine,
                            onSelectHeygenResolution = onSelectHeygenResolution,
                            onSaveMotionPrompt = onSaveHeygenMotionPrompt,
                            onImportAvatarPhoto = onImportAvatarPhoto,
                            onSelectCustomAvatarPhoto = onSelectCustomAvatarPhoto,
                            onToggleVideoBackendActive = onToggleVideoBackendActive,
                            onToggleVoiceBackendActive = onToggleVoiceBackendActive,
                            onSetVoicePace = onSetVoicePace,
                            onSetVoiceExpressiveness = onSetVoiceExpressiveness,
                            onStartVoiceRefRecording = onStartVoiceRefRecording,
                            onStopVoiceRefRecording = onStopVoiceRefRecording,
                            onClearVoiceRef = onClearVoiceRef,
                            onAuditionVoice = onAuditionVoice,
                            onUnavailableClick = { msg -> onShowToast?.invoke(msg) }
                        )
                    }
                }

                // 05 · On This Phone
                if (onDeviceModels != null) {
                    item(key = "on_device_models_card") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AcEngravedBracket("On this phone")
                            onDeviceModels()
                        }
                    }
                }

                // Pulse & X Archive
                item(key = "pulse_settings_entry") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AcEngravedBracket("Pulse")
                        PulseSettingsCard()
                    }
                }

                // Overlays jump
                item(key = "newsroom_studio_entry") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AcEngravedBracket("Overlays")
                        AcCard(
                            onClick = onOpenNewsroomStudio,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_newsroom_studio_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(Icons.Sharp.Layers, contentDescription = null, tint = AcTokens.Ink, modifier = Modifier.size(20.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Newsroom Overlays Editor", style = AcType.Body)
                                    Text("Chyrons, corner bug, callout cards & live backdrop", style = AcType.BodySmall)
                                }
                                Icon(Icons.Sharp.ChevronRight, contentDescription = null, tint = AcTokens.Ink2, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }

                // Activity log
                if (onLoadActivity != null) {
                    item(key = "activity_card") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            AcEngravedBracket("Activity")
                            ActivityLogCard(loadLogs = onLoadActivity)
                        }
                    }
                }

                // Relocated Chassis Finish (moved out of top bar down to bottom section per Pin #3!)
                if (onSelectHardwareTheme != null) {
                    item(key = "hardware_theme_card") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("hardware_theme_card"),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AcEngravedBracket("Chassis finish")
                            AcOpTileGrid(modifier = Modifier.fillMaxWidth()) {
                                HardwareTheme.entries.forEach { theme ->
                                    AcOpTile(
                                        label = theme.label,
                                        onClick = { onSelectHardwareTheme(theme) },
                                        selected = uiState.settings.hardwareTheme == theme,
                                        height = 42.dp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("hardware_theme_${theme.wireValue}")
                                    )
                                }
                            }
                        }
                    }
                }

                // Mac Studio Rig Connection
                item(key = "studio_server_card") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AcEngravedBracket("Mac Studio rig")
                        AcCard(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AcDisplay(
                                radius = 7.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, AcTokens.MediaKey, RoundedCornerShape(7.dp))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("MAC STUDIO SERVER", style = AcType.Caption.copy(color = AcTokens.OpGrey))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        AcLed(
                                            on = rigHealth.status == RigConnectionStatus.ONLINE,
                                            size = 7.dp,
                                            activeColor = AcTokens.OpGreen
                                        )
                                        Text(
                                            text = rigStatusLabel,
                                            style = AcType.Caption.copy(
                                                color = when (rigHealth.status) {
                                                    RigConnectionStatus.ONLINE -> AcTokens.OpGreen
                                                    RigConnectionStatus.ERROR -> AcTokens.OpRed
                                                    else -> AcTokens.OpGrey
                                                }
                                            ),
                                            maxLines = 1,
                                            modifier = Modifier.testTag("rig_connection_status_label")
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AcField(
                                    value = rigUrlDraft,
                                    onValueChange = { rigUrlDraft = it },
                                    singleLine = true,
                                    placeholder = "http://10.0.0.242:8443",
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("tailscale_rig_url_input")
                                )
                                AcKey(
                                    label = "Save",
                                    onClick = { onSaveTailscaleRigUrl(rigUrlDraft) },
                                    size = AcKeySize.Small,
                                    modifier = Modifier.testTag("save_tailscale_url_button")
                                )
                            }

                            AcKey(
                                onClick = { onTestRigConnection(rigUrlDraft) },
                                enabled = rigHealth.status != RigConnectionStatus.CHECKING,
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                size = AcKeySize.Small,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("test_rig_connection_button")
                            ) { tint ->
                                Icon(
                                    imageVector = Icons.Filled.NetworkCheck,
                                    contentDescription = null,
                                    tint = tint,
                                    modifier = Modifier.size(17.dp)
                                )
                                Text(
                                    text = if (rigHealth.status == RigConnectionStatus.CHECKING) "Checking connection…" else "Test connection",
                                    style = AcType.Label.copy(color = tint)
                                )
                            }

                            val rigError = rigHealth.errorMessage
                            if (rigHealth.status == RigConnectionStatus.ERROR && !rigError.isNullOrBlank()) {
                                Text(
                                    text = rigError,
                                    style = AcType.BodySmall.copy(color = AcTokens.Red),
                                    modifier = Modifier.testTag("rig_connection_error_label")
                                )
                            }
                        }
                    }
                }

                // Storage
                item(key = "storage_card") {
                    val mbUsed = uiState.casTotalBytes / (1024.0 * 1024.0)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AcEngravedBracket("Storage")
                        AcCard(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("LOCAL VIDEO CACHE", style = AcType.Caption)
                                Text(
                                    text = "${"%.1f".format(mbUsed)} MB",
                                    style = AcType.Label.copy(color = AcTokens.Ink2),
                                    modifier = Modifier.testTag("cas_cache_size_label")
                                )
                            }
                            AcKey(
                                onClick = onClearCasCache,
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                size = AcKeySize.Small,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("clear_cas_cache_button")
                            ) { tint ->
                                Icon(Icons.Filled.DeleteSweep, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
                                Text("Clear cached files", style = AcType.Label.copy(color = tint))
                            }
                        }
                    }
                }
            }
        }

        StudioToast(
            message = uiState.toastMessage,
            onDismiss = onDismissToast
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IdentityAndProviderPoolsSection(
    uiState: StudioUiState,
    casStore: CasMediaStore?,
    onLoadOptions: (refresh: Boolean) -> Unit,
    onSelectVoiceBackend: (String) -> Unit,
    onSelectVideoBackend: (String) -> Unit,
    onSelectHeygenLook: (String) -> Unit,
    onSelectHeygenEngine: (String) -> Unit,
    onSelectHeygenResolution: (String) -> Unit,
    onSaveMotionPrompt: (String) -> Unit,
    onImportAvatarPhoto: ((Uri) -> Unit)?,
    onSelectCustomAvatarPhoto: ((String) -> Unit)?,
    onToggleVideoBackendActive: ((String) -> Unit)?,
    onToggleVoiceBackendActive: ((String) -> Unit)?,
    onSetVoicePace: ((Float) -> Unit)?,
    onSetVoiceExpressiveness: ((Float) -> Unit)?,
    onStartVoiceRefRecording: (() -> Unit)?,
    onStopVoiceRefRecording: (() -> Unit)?,
    onClearVoiceRef: (() -> Unit)?,
    onAuditionVoice: (() -> Unit)?,
    onUnavailableClick: (String) -> Unit
) {
    val context = LocalContext.current
    val settings = uiState.settings
    val options = uiState.studioRigOptions
    var motionDraft by remember(settings.heygenMotionPrompt) {
        mutableStateOf(settings.heygenMotionPrompt)
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) onImportAvatarPhoto?.invoke(uri)
    }
    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onStartVoiceRefRecording?.invoke()
    }

    LaunchedEffect(Unit) {
        if (uiState.studioRigOptions == null && !uiState.isLoadingStudioOptions) {
            onLoadOptions(false)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("voice_heygen_card"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // =====================================================================
        // 01 · TALKING HEAD PHOTO (ENSHRINED TOP-LEVEL AVATAR BANK)
        // =====================================================================
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AcEngravedBracket("01 · Talking head photo", modifier = Modifier.weight(1f))
            AcKey(
                onClick = { onLoadOptions(true) },
                enabled = !uiState.isLoadingStudioOptions,
                size = AcKeySize.Small,
                circle = true,
                modifier = Modifier.testTag("studio_options_refresh_button")
            ) { tint ->
                Icon(Icons.Filled.Refresh, contentDescription = "Refresh options", tint = tint, modifier = Modifier.size(16.dp))
            }
        }

        val err = uiState.studioOptionsError
        if (!err.isNullOrBlank()) {
            Text(
                text = err,
                style = AcType.BodySmall.copy(color = AcTokens.Red),
                modifier = Modifier.testTag("studio_options_error")
            )
        }

        val activeCustomSha = (uiState.activeProject.stageConfig.photoSha ?: settings.persona.defaultPhotoSha)
            .takeIf { !it.isNullOrBlank() }
        val activeLookId = settings.heygenLookId.ifBlank {
            if (activeCustomSha == null) options?.defaultHeygenLookId.orEmpty() else ""
        }
        val customFiles = remember(settings.savedAvatarPhotoShas, activeCustomSha, casStore) {
            val allShas = (listOfNotNull(activeCustomSha) + settings.savedAvatarPhotoShas).distinct()
            allShas.mapNotNull { sha ->
                val f = casStore?.fileForSha(sha, "jpg")
                if (f != null && f.isFile) sha to f else null
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("settings_photo_bank"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Custom Phone Portrait Tiles
            customFiles.forEachIndexed { idx, (sha, file) ->
                val selected = settings.heygenLookId.isBlank() && activeCustomSha == sha
                AvatarPortraitTile(
                    label = if (idx == 0) "Phone Photo" else "Photo ${idx + 1}",
                    model = file,
                    selected = selected,
                    onClick = { onSelectCustomAvatarPhoto?.invoke(sha) },
                    modifier = Modifier.testTag("custom_avatar_$sha")
                )
            }
            // Synced Studio Portrait Tiles (bridged automatically across HeyGen + MLX!)
            options?.heygenLooks.orEmpty().forEach { look ->
                val selected = activeLookId == look.id && (settings.heygenLookId.isNotBlank() || activeCustomSha == null)
                AvatarPortraitTile(
                    label = look.name,
                    model = look.previewImageUrl.ifBlank { null },
                    selected = selected,
                    onClick = { onSelectHeygenLook(look.id) },
                    modifier = Modifier.testTag("heygen_look_${look.id}")
                )
            }
            // [+ Add Photo] Tile
            if (onImportAvatarPhoto != null) {
                AvatarAddTile(
                    onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.testTag("settings_add_avatar_photo")
                )
            }
        }

        // =================================================================
        // 02 · VOICE MODEL [x] [y] [z] + DELIVERY & CLONE TUNING
        // =================================================================
        AcEngravedBracket("02 · Voice model")
        if (options != null) {
            val voicePads = options.voiceBackends
            voicePads.chunked(3).forEachIndexed { rIdx, row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    row.forEachIndexed { cIdx, opt ->
                        val vIdx = rIdx * 3 + cIdx + 1
                        val selected = settings.rigVoiceBackend.equals(opt.id, ignoreCase = true)
                        AcKoPad(
                            indexTag = "V$vIdx",
                            label = opt.label,
                            ledLabel = if (selected) "ACTIVE" else opt.id.take(6),
                            tone = if (cIdx == 2) AcKoPadTone.CHARCOAL else AcKoPadTone.ASH,
                            selected = selected,
                            onClick = {
                                if (!opt.available) {
                                    onUnavailableClick("${opt.label} unavailable: ${opt.detail.ifBlank { "not configured on rig" }}")
                                } else {
                                    onSelectVoiceBackend(opt.id)
                                }
                            },
                            keyHeight = 44.dp,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_backend_${opt.id}")
                        )
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        if (onSetVoicePace != null && onSetVoiceExpressiveness != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_tuning_panel"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val paceNorm = ((settings.voicePace - 0.80f) / 0.45f).coerceIn(0f, 1f)
                StudioTickRuler(
                    label = "PACE",
                    valueText = "${"%.2f".format(settings.voicePace)}×",
                    normalizedValue = paceNorm,
                    enabled = true,
                    centerDetent = true,
                    onStep = { delta -> onSetVoicePace((settings.voicePace + delta * 0.05f).coerceIn(0.80f, 1.25f)) },
                    tag = "voice_scrub_pace"
                )
                val exprPercent = (settings.voiceExpressiveness * 100f).toInt().coerceIn(0, 100)
                StudioTickRuler(
                    label = "EXPRESSIVENESS",
                    valueText = "$exprPercent%",
                    normalizedValue = settings.voiceExpressiveness.coerceIn(0f, 1f),
                    enabled = true,
                    onStep = { delta -> onSetVoiceExpressiveness((settings.voiceExpressiveness + delta * 0.05f).coerceIn(0f, 1f)) },
                    tag = "voice_scrub_expr"
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onStartVoiceRefRecording != null && onStopVoiceRefRecording != null) {
                        val isRec = uiState.isRecordingCustomVoiceRef
                        AcKey(
                            onClick = {
                                if (isRec) {
                                    onStopVoiceRefRecording()
                                } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                    onStartVoiceRefRecording()
                                } else {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            selected = isRec,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            size = AcKeySize.Small,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_ref_record_button")
                        ) { tint ->
                            Icon(
                                imageVector = if (isRec) Icons.Sharp.Stop else Icons.Sharp.Mic,
                                contentDescription = null,
                                tint = if (isRec) AcTokens.DisplayInk else AcTokens.KoOrange,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = when {
                                    isRec -> "stop & save ref"
                                    settings.customVoiceRefSha.isNotBlank() -> "re-record ref"
                                    else -> "record voice ref"
                                },
                                style = AcType.Label.copy(color = tint, fontSize = 11.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (settings.customVoiceRefSha.isNotBlank() && onClearVoiceRef != null) {
                        AcKey(
                            label = "reset ref",
                            onClick = onClearVoiceRef,
                            size = AcKeySize.Small,
                            modifier = Modifier.testTag("voice_ref_reset_button")
                        )
                    }
                    if (onAuditionVoice != null) {
                        AcKey(
                            onClick = onAuditionVoice,
                            enabled = !uiState.isAuditioningVoice,
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            size = AcKeySize.Small,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_audition_button")
                        ) { tint ->
                            Icon(Icons.Sharp.PlayArrow, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                            Text(
                                text = if (uiState.isAuditioningVoice) "voicing…" else "audition voice",
                                style = AcType.Label.copy(color = tint, fontSize = 11.5.sp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (options == null) {
            Text(
                text = if (uiState.isLoadingStudioOptions) {
                    "Syncing studio voices & active providers from Mac Studio…"
                } else {
                    "Connect to Mac Studio and tap Refresh to sync voices & providers."
                },
                style = AcType.BodySmall.copy(color = AcTokens.Ink2)
            )
        } else {

            // =================================================================
            // 03 · IMAGE & VIDEO GEN PROVIDERS ACTIVE {x, y, z} (TX-6 Switches)
            // =================================================================
            val activeVideoBackend = settings.rigVideoBackend.ifBlank { options.defaultVideoBackend }
            val activeVideoOption = options.videoBackends.firstOrNull {
                it.id.equals(activeVideoBackend, ignoreCase = true)
            }
            if (options.videoBackends.isNotEmpty()) {
                AcEngravedBracket("03 · Image & video gen active")
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    options.videoBackends.forEach { vOpt ->
                        val inPool = vOpt.available && vOpt.id.lowercase() !in settings.disabledVideoBackends
                        val isPrimary = activeVideoBackend.equals(vOpt.id, ignoreCase = true)
                        val lit = if (onToggleVideoBackendActive != null) (inPool && (isPrimary || settings.disabledVideoBackends.isNotEmpty() || vOpt.available)) else isPrimary
                        AcTxTogglePill(
                            label = vOpt.label,
                            active = lit && vOpt.available,
                            onClick = {
                                if (!vOpt.available) {
                                    onUnavailableClick("${vOpt.label} unavailable: ${vOpt.detail.ifBlank { "not configured on rig" }}")
                                } else if (!isPrimary) {
                                    // Selecting a provider activates it in the pool and routes head renders through it.
                                    if (vOpt.id.lowercase() in settings.disabledVideoBackends) {
                                        onToggleVideoBackendActive?.invoke(vOpt.id)
                                    } else {
                                        onSelectVideoBackend(vOpt.id)
                                    }
                                } else if (onToggleVideoBackendActive != null) {
                                    onToggleVideoBackendActive(vOpt.id)
                                }
                            },
                            modifier = Modifier.testTag("video_backend_${vOpt.id}")
                        )
                    }
                }

                if (!activeVideoBackend.equals("heygen", ignoreCase = true)) {
                    val detail = activeVideoOption?.detail.orEmpty()
                    if (detail.isNotBlank()) {
                        Text(
                            text = detail,
                            style = AcType.Caption.copy(color = AcTokens.Ink2),
                            modifier = Modifier.testTag("video_backend_active_detail")
                        )
                    }
                    if (activeVideoBackend.equals("longcat_avatar_mlx", ignoreCase = true)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AcField(
                                value = motionDraft,
                                onValueChange = { motionDraft = it },
                                singleLine = true,
                                placeholder = "Scene prompt (optional)…",
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("longcat_scene_prompt_input")
                            )
                            AcKey(
                                label = "Save",
                                onClick = { onSaveMotionPrompt(motionDraft) },
                                size = AcKeySize.Small,
                                modifier = Modifier.testTag("longcat_scene_prompt_save")
                            )
                        }
                    }
                } else {
                    // Compact engine / quality / motion controls when HeyGen is routing
                    val activeEngine = settings.heygenEngine.ifBlank { options.defaultHeygenEngine }
                    val activeLook = options.heygenLooks.firstOrNull { it.id == activeLookId }
                    val supportedForLook = activeLook?.supportedEngines.orEmpty()
                    if (options.heygenEngines.isNotEmpty()) {
                        AcOpTileGrid(modifier = Modifier.fillMaxWidth()) {
                            options.heygenEngines.forEach { eng ->
                                val selected = activeEngine.equals(eng.id, ignoreCase = true)
                                val eligible = supportedForLook.isEmpty() || supportedForLook.contains(eng.id)
                                AcOpTile(
                                    label = eng.label,
                                    selected = selected,
                                    onClick = {
                                        if (!eligible) onUnavailableClick("${eng.label} is not supported by the selected look")
                                        else onSelectHeygenEngine(eng.id)
                                    },
                                    height = 38.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("heygen_engine_${eng.id}")
                                )
                            }
                        }
                    }
                    val engineResolutions = options.heygenEngines
                        .firstOrNull { it.id.equals(activeEngine, ignoreCase = true) }
                        ?.resolutions
                        ?.takeIf { it.isNotEmpty() }
                        ?: listOf("1080p")
                    val activeRes = settings.heygenResolution.ifBlank { options.defaultHeygenResolution }
                    AcOpTileGrid(modifier = Modifier.fillMaxWidth()) {
                        engineResolutions.forEach { res ->
                            AcOpTile(
                                label = res.uppercase(),
                                selected = activeRes.equals(res, ignoreCase = true),
                                onClick = { onSelectHeygenResolution(res) },
                                height = 36.dp,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("heygen_res_$res")
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AcField(
                            value = motionDraft,
                            onValueChange = { motionDraft = it },
                            singleLine = true,
                            placeholder = "Motion prompt (optional)…",
                            modifier = Modifier
                                .weight(1f)
                                .testTag("heygen_motion_prompt_input")
                        )
                        AcKey(
                            label = "Save",
                            onClick = { onSaveMotionPrompt(motionDraft) },
                            size = AcKeySize.Small,
                            modifier = Modifier.testTag("heygen_motion_prompt_save")
                        )
                    }
                }
            }

            // =================================================================
            // 04 · TTS PROVIDERS ACTIVE {x, y, z} (TX-6 Multi-Toggle Switches)
            // =================================================================
            if (options.voiceBackends.isNotEmpty()) {
                AcEngravedBracket("04 · TTS providers active")
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    options.voiceBackends.filterNot { it.id == "auto" }.forEach { vOpt ->
                        val active = vOpt.available && vOpt.id.lowercase() !in settings.disabledVoiceBackends
                        AcTxTogglePill(
                            label = vOpt.label,
                            active = active,
                            onClick = {
                                if (!vOpt.available) {
                                    onUnavailableClick("${vOpt.label} unavailable: ${vOpt.detail.ifBlank { "not configured on rig" }}")
                                } else if (onToggleVoiceBackendActive != null) {
                                    onToggleVoiceBackendActive(vOpt.id)
                                } else {
                                    onSelectVoiceBackend(vOpt.id)
                                }
                            },
                            modifier = Modifier.testTag("tts_pool_${vOpt.id}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AvatarPortraitTile(
    label: String,
    model: Any?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(9.dp)
    val bg = if (selected) AcTokens.KoOrange else AcTokens.Ui
    val fg = if (selected) Color.White else AcTokens.Ink
    val skirt = if (selected) AcTokens.KoOrangeSkirt else AcTokens.ChassisLo
    Column(
        modifier = modifier
            .width(86.dp)
            .dropShadow(shape, Shadow(radius = 4.dp, color = Color.Black.copy(alpha = if (AcTokens.isDark) 0.65f else 0.18f), offset = DpOffset(0.dp, 2.5.dp)))
            .clip(shape)
            .background(bg)
            .border(1.dp, skirt, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AcDisplay(
            radius = 6.dp,
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            if (model != null) {
                AsyncImage(
                    model = model,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        Text(
            text = label,
            style = AcType.Caption.copy(color = fg, fontWeight = FontWeight.SemiBold, fontSize = 9.5.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AvatarAddTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(9.dp)
    Column(
        modifier = modifier
            .width(82.dp)
            .clip(shape)
            .background(AcTokens.Ui)
            .border(1.dp, AcTokens.Hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AcDisplay(
            radius = 6.dp,
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            Icon(Icons.Sharp.Add, contentDescription = "Add talking head photo", tint = AcTokens.DisplayInk, modifier = Modifier.size(22.dp))
        }
        Text(
            text = "ADD PHOTO",
            style = AcType.Caption.copy(color = AcTokens.Ink, fontWeight = FontWeight.SemiBold, fontSize = 9.sp),
            maxLines = 1
        )
    }
}

@Composable
private fun ActivityLogCard(loadLogs: suspend () -> List<String>) {
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshKey by remember { mutableStateOf(0) }
    LaunchedEffect(refreshKey) {
        loading = true
        lines = runCatching { loadLogs() }.getOrDefault(emptyList())
        loading = false
    }
    AcCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("activity_log_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("ACTIVITY LOG", style = AcType.Caption)
            Text(
                text = if (loading) "loading…" else "${lines.size} events",
                style = AcType.Caption.copy(color = AcTokens.Ink2),
                modifier = Modifier.testTag("activity_log_count")
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 200.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(AcTokens.Display)
                .verticalScroll(rememberScrollState())
                .padding(10.dp)
                .testTag("activity_log_scroll")
        ) {
            if (lines.isEmpty()) {
                Text(
                    text = if (loading) "Loading…" else "No activity yet.",
                    style = AcType.BodySmall.copy(color = AcTokens.OpGrey)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    lines.takeLast(120).forEach { line ->
                        Text(text = line, style = AcType.Caption.copy(color = AcTokens.DisplayInk))
                    }
                }
            }
        }
        AcKey(
            label = if (loading) "Refreshing…" else "Refresh",
            onClick = { refreshKey++ },
            enabled = !loading,
            size = AcKeySize.Small,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("activity_refresh_button")
        )
    }
}
