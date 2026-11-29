package com.example.ui.clipstudio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.sharp.ArrowBack
import androidx.compose.material.icons.automirrored.sharp.ArrowForward
import androidx.compose.material.icons.automirrored.sharp.Undo
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.sharp.Add
import androidx.compose.material.icons.sharp.Layers
import androidx.compose.material.icons.sharp.Movie
import androidx.compose.material.icons.sharp.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.data.NewsroomLook
import com.example.ui.RigConnectionStatus
import com.example.ui.StudioUiState
import com.example.ui.StudioViewModel
import com.example.ui.design.AcDisplay
import com.example.ui.design.AcEngravedBracket
import com.example.ui.design.AcField
import com.example.ui.design.AcKey
import com.example.ui.design.AcKeySize
import com.example.ui.design.AcOpTile
import com.example.ui.design.AcOpTileGrid
import com.example.ui.design.AcTokens
import com.example.ui.design.AcTxTogglePill
import com.example.ui.design.AcType

/**
 * Stage `02 PICTURE` (also reachable from Newsroom's backdrop button):
 * Lets the user see their live portrait + studio frame, pick a portrait tile, perturb the portrait
 * (outfit, desk, window behind them, lighting) via `POST /v1/studio/perturb-portrait`, or generate
 * a background room plate before advancing to `03 CUT` to render the full talking-head video.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackdropScreen(
    state: StudioUiState,
    vm: StudioViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigate: (Int) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenNewsroom: () -> Unit = {},
    onStartRenderToCut: () -> Unit = {},
    onNewIdea: () -> Unit = {},
    showBackKey: Boolean = false,
    renderGlobalOverlays: Boolean = true
) {
    val looks = state.newsroomLooks
    val look = looks.firstOrNull { it.isDefault } ?: looks.firstOrNull()
    val draftLook = look ?: NewsroomLook(name = "LOOK_01", isDefault = true)
    val update: (NewsroomLook) -> Unit = { updated ->
        if (look == null) {
            val id = vm.createNewsroomLook(updated.name)
            vm.updateNewsroomLook(updated.copy(id = id, isDefault = true))
            vm.setDefaultNewsroomLook(id)
        } else {
            vm.updateNewsroomLook(updated)
            if (!look.isDefault) vm.setDefaultNewsroomLook(look.id)
        }
    }

    LaunchedEffect(Unit) {
        if (state.studioRigOptions == null && !state.isLoadingStudioOptions) {
            vm.loadStudioRigOptions(false)
        }
    }

    val settings = state.settings
    val options = state.studioRigOptions
    val activeCustomSha = (state.activeProject.stageConfig.photoSha ?: settings.persona.defaultPhotoSha)
        .takeIf { !it.isNullOrBlank() }
    val activeLookId = settings.heygenLookId.ifBlank {
        if (activeCustomSha == null) options?.defaultHeygenLookId.orEmpty() else ""
    }
    val selectedHeygenPreviewUrl = remember(options, activeLookId, settings.tailscaleRigUrl) {
        options?.heygenLooks?.firstOrNull { it.id == activeLookId }?.previewImageUrl?.takeIf { it.isNotBlank() }
            ?: settings.tailscaleRigUrl.trim().trimEnd('/').takeIf { it.startsWith("http") }?.let { "$it/v1/default-avatar" }
    }
    val anchorPhotoFile = remember(state.activeProject.stageConfig.photoSha, state.settings.persona.defaultPhotoSha) {
        vm.resolveAnchorPhotoFile()
    }
    val customFiles = remember(settings.savedAvatarPhotoShas, activeCustomSha) {
        val allShas = (listOfNotNull(activeCustomSha) + settings.savedAvatarPhotoShas).distinct()
        allShas.mapNotNull { sha ->
            val f = vm.casStore.fileForSha(sha, "jpg")
            if (f != null && f.isFile) sha to f else null
        }
    }

    var perturbPrompt by rememberSaveable { mutableStateOf("") }
    var roomPrompt by rememberSaveable(draftLook.id) { mutableStateOf(draftLook.platePrompt) }
    LaunchedEffect(draftLook.id, draftLook.platePrompt) {
        if (roomPrompt.isBlank() && draftLook.platePrompt.isNotBlank()) roomPrompt = draftLook.platePrompt
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.importAnchorPhoto(uri)
    }

    val isPictureBusy = state.isPerturbingPortrait || state.isGeneratingBackdrop
    val pictureBusyLabel = when {
        state.isPerturbingPortrait -> state.perturbStatusLabel ?: "perturbing portrait…"
        else -> "generating room set…"
    }
    val hasScriptClauses = state.corePipelineSession.clauses.isNotEmpty()
    val needsHeadRerender = hasScriptClauses &&
        state.corePipelineSession.hasTtsAudio &&
        !state.corePipelineSession.hasTalkingHead

    Box(
        modifier
            .fillMaxSize()
            .background(AcTokens.Chassis)
            .testTag("cs_backdrop_root")
    ) {
        Column(Modifier.fillMaxSize()) {
            StudioTopBar(
                activeStage = 2,
                onNavigate = onNavigate
            ) {
                if (showBackKey) {
                    AcKey(
                        icon = Icons.AutoMirrored.Sharp.ArrowBack,
                        contentDescription = "Back",
                        onClick = onBack,
                        size = AcKeySize.Small,
                        modifier = Modifier.testTag("cs_backdrop_back")
                    )
                } else {
                    AcKey(
                        icon = Icons.Sharp.Add,
                        contentDescription = "New idea",
                        onClick = onNewIdea,
                        size = AcKeySize.Small,
                        modifier = Modifier.testTag("cs_picture_new_idea")
                    )
                }
                AcKey(
                    icon = Icons.AutoMirrored.Sharp.Undo,
                    contentDescription = "Undo",
                    enabled = state.coreUndoDepth > 0,
                    onClick = vm::undoCoreEdit,
                    size = AcKeySize.Small,
                    modifier = Modifier.testTag("cs_backdrop_undo")
                )
                val rigDot = when (state.rigHealth.status) {
                    RigConnectionStatus.ONLINE -> AcTokens.Ink
                    RigConnectionStatus.ERROR -> AcTokens.Red
                    else -> null
                }
                AcKey(
                    icon = Icons.Sharp.Settings,
                    contentDescription = "Settings",
                    onClick = onOpenSettings,
                    size = AcKeySize.Small,
                    badgeColor = rigDot,
                    modifier = Modifier.testTag("cs_picture_settings")
                )
            }

            StudioStatusLine(
                error = state.errorMessage,
                notice = state.statusNotice,
                onDismissError = vm::dismissError,
                onDismissNotice = vm::dismissNotice
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                // 1. Live Framed Portrait + Set Monitor
                AcDisplay(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(310.dp)
                        .testTag("cs_backdrop_preview")
                ) {
                    AspectFrame(state.corePipelineSession.renderOptions.aspect) {
                        LookBackdropLayer(
                            look = draftLook,
                            anchorPhotoFile = anchorPhotoFile,
                            fallbackPortraitUrl = selectedHeygenPreviewUrl,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Text(
                        text = when {
                            needsHeadRerender -> "NEW HEAD · VOICE KEPT"
                            anchorPhotoFile != null -> "PORTRAIT · CUSTOM"
                            else -> "PORTRAIT · STUDIO"
                        },
                        style = AcType.Caption.copy(color = if (needsHeadRerender) AcTokens.OpOrange else AcTokens.OpGrey),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                    )
                    if (isPictureBusy) {
                        StudioReelLoader(
                            label = pictureBusyLabel,
                            modifier = Modifier
                                .padding(16.dp)
                                .testTag("cs_picture_loader")
                        )
                    }
                }

                // 2. Pick Portrait Bank (same unified bank as Studio settings, right on Stage 02!)
                AcEngravedBracket("Pick portrait")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("cs_picture_photo_bank"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    customFiles.forEachIndexed { idx, (sha, file) ->
                        val selected = settings.heygenLookId.isBlank() && activeCustomSha == sha
                        PicturePortraitTile(
                            label = if (idx == 0) "Active Photo" else "Photo ${idx + 1}",
                            model = file,
                            selected = selected,
                            onClick = { vm.selectSavedCustomAvatarPhoto(sha) },
                            modifier = Modifier.testTag("cs_pic_custom_$sha")
                        )
                    }
                    options?.heygenLooks.orEmpty().forEach { lookOpt ->
                        val selected = activeLookId == lookOpt.id && (settings.heygenLookId.isNotBlank() || activeCustomSha == null)
                        PicturePortraitTile(
                            label = lookOpt.name,
                            model = lookOpt.previewImageUrl.ifBlank { null },
                            selected = selected,
                            onClick = { vm.setHeygenLookId(lookOpt.id) },
                            modifier = Modifier.testTag("cs_pic_look_${lookOpt.id}")
                        )
                    }
                    PictureAddTile(
                        onClick = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        modifier = Modifier.testTag("cs_choose_photo")
                    )
                    if (anchorPhotoFile != null) {
                        AcKey(
                            label = "reset",
                            onClick = vm::clearAnchorPhoto,
                            size = AcKeySize.Small,
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .testTag("cs_reset_photo")
                        )
                    }
                }

                // 3. Perturb Portrait (fast ~6s AI image-edit pass before committing to 200s video render!)
                AcEngravedBracket("Perturb portrait")
                AcField(
                    value = perturbPrompt,
                    onValueChange = { perturbPrompt = it },
                    placeholder = "e.g. Dark crewneck sweater, rainy Tokyo night window behind desk…",
                    maxLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cs_perturb_prompt")
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Studio blazer" to "Wearing a tailored charcoal studio blazer at a broadcast desk",
                        "Black crewneck" to "Wearing a matte black crewneck in a minimal warm studio",
                        "City night window" to "Nighttime skyline window with soft rain bokeh behind presenter",
                        "Sunlit library" to "Warm sunlit architectural studio with bookshelves behind presenter"
                    ).forEach { (chipLabel, chipPrompt) ->
                        AcTxTogglePill(
                            label = chipLabel,
                            active = perturbPrompt == chipPrompt,
                            onClick = { perturbPrompt = chipPrompt }
                        )
                    }
                }
                AcKey(
                    onClick = { vm.perturbActivePortrait(perturbPrompt) },
                    enabled = perturbPrompt.isNotBlank() && !isPictureBusy,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    size = AcKeySize.Regular,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cs_perturb_button")
                ) { tint ->
                    Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = AcTokens.KoOrange, modifier = Modifier.size(18.dp))
                    Text(
                        text = if (state.isPerturbingPortrait) "Perturbing portrait…" else "Perturb portrait",
                        style = AcType.Label.copy(color = tint)
                    )
                }

                // 4. Optional Separate Room Plate & Grade
                AcEngravedBracket("Room backdrop & grade")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AcField(
                        value = roomPrompt,
                        onValueChange = { roomPrompt = it },
                        placeholder = "Optional empty room plate behind you…",
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("cs_backdrop_prompt")
                    )
                    AcKey(
                        label = "Generate set",
                        enabled = roomPrompt.isNotBlank() && !isPictureBusy,
                        onClick = {
                            val lookId = look?.id ?: vm.createNewsroomLook(draftLook.name).also(vm::setDefaultNewsroomLook)
                            vm.generateBackdropForLook(lookId, roomPrompt)
                        },
                        size = AcKeySize.Small,
                        modifier = Modifier.testTag("cs_backdrop_generate")
                    )
                }

                AcEngravedBracket("Accent")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "crimson" to NewsroomLook.ACCENT_CRIMSON,
                        "amber" to NewsroomLook.ACCENT_AMBER,
                        "cobalt" to NewsroomLook.ACCENT_COBALT,
                        "mint" to NewsroomLook.ACCENT_MINT
                    ).forEach { (name, hex) ->
                        AcKey(
                            onClick = { update(draftLook.copy(accentHex = hex)) },
                            selected = draftLook.accentHex.equals(hex, ignoreCase = true),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            size = AcKeySize.Small,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("cs_accent_$name")
                        ) { tint ->
                            Box(Modifier.size(10.dp).clip(CircleShape).background(parseAccentHex(hex)))
                            Text(name, style = AcType.Caption.copy(color = tint), maxLines = 1)
                        }
                    }
                }

                AcEngravedBracket("Light")
                AcOpTileGrid(modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        NewsroomLook.LIGHT_WARM to "warm",
                        NewsroomLook.LIGHT_NEUTRAL to "neutral",
                        NewsroomLook.LIGHT_COOL to "cool"
                    ).forEach { (wire, label) ->
                        AcOpTile(
                            label = label,
                            onClick = { update(draftLook.copy(light = wire)) },
                            selected = draftLook.light == wire,
                            height = 40.dp,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("cs_light_$label")
                        )
                    }
                }

                StudioTickRuler(
                    label = "BLUR",
                    valueText = "${draftLook.blurPercent}%",
                    normalizedValue = (draftLook.blurPercent / 100f).coerceIn(0f, 1f),
                    enabled = true,
                    onStep = { delta -> update(draftLook.copy(blurPercent = (draftLook.blurPercent + delta * 5).coerceIn(0, 100))) },
                    tag = "cs_scrub_blur"
                )
                val evLabel = "${if (draftLook.brightnessEv > 0) "+" else ""}${"%.1f".format(draftLook.brightnessEv)} EV"
                StudioTickRuler(
                    label = "EXPOSURE",
                    valueText = evLabel,
                    normalizedValue = (((draftLook.brightnessEv + 3.0) / 6.0).toFloat()).coerceIn(0f, 1f),
                    enabled = true,
                    centerDetent = true,
                    onStep = { delta ->
                        val next = (Math.round((draftLook.brightnessEv + delta * 0.2) * 10.0) / 10.0).coerceIn(-3.0, 3.0)
                        update(draftLook.copy(brightnessEv = next))
                    },
                    tag = "cs_scrub_ev"
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AcTxTogglePill(
                        label = "film grain",
                        active = draftLook.grain,
                        onClick = { update(draftLook.copy(grain = !draftLook.grain)) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("cs_look_grain")
                    )
                    AcTxTogglePill(
                        label = "frame border",
                        active = draftLook.border,
                        onClick = { update(draftLook.copy(border = !draftLook.border)) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("cs_look_border")
                    )
                }

                SectionCaption("Saved looks")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    looks.forEach { item ->
                        AcKey(
                            label = item.name,
                            selected = item.id == look?.id,
                            onClick = { vm.setDefaultNewsroomLook(item.id) },
                            size = AcKeySize.Small,
                            modifier = Modifier.testTag("cs_look_tile_${item.id}")
                        )
                    }
                    AcKey(
                        label = "new look",
                        icon = Icons.Sharp.Add,
                        onClick = { vm.setDefaultNewsroomLook(vm.createNewsroomLook("LOOK_%02d".format(looks.size + 1))) },
                        size = AcKeySize.Small,
                        modifier = Modifier.testTag("cs_look_new")
                    )
                    if (look != null) {
                        AcKey(
                            label = "duplicate",
                            onClick = { vm.duplicateNewsroomLook(look.id)?.let(vm::setDefaultNewsroomLook) },
                            size = AcKeySize.Small,
                            modifier = Modifier.testTag("cs_look_duplicate")
                        )
                    }
                }
            }

            StudioDock(
                leading = {
                    if (showBackKey) {
                        AcOpTileGrid(modifier = Modifier.width(64.dp)) {
                            AcOpTile(
                                icon = Icons.AutoMirrored.Sharp.ArrowBack,
                                contentDescription = "Back to Overlays",
                                caption = "BACK",
                                onClick = onBack,
                                height = 50.dp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        AcOpTileGrid(modifier = Modifier.width(68.dp)) {
                            AcOpTile(
                                icon = Icons.Sharp.Layers,
                                contentDescription = "Overlays",
                                caption = "GFX",
                                onClick = onOpenNewsroom,
                                height = 50.dp,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("cs_picture_overlays")
                            )
                        }
                    }
                },
                primaryLabel = when {
                    showBackKey -> "use this set"
                    needsHeadRerender -> "re-render head"
                    hasScriptClauses -> "render video"
                    else -> "next: cut & overlays"
                },
                primaryIcon = if (hasScriptClauses && !showBackKey) Icons.Sharp.Movie else Icons.AutoMirrored.Sharp.ArrowForward,
                primaryTag = "cs_picture_render",
                primaryEnabled = !isPictureBusy && !state.isCoreStageBusy,
                isBusy = isPictureBusy || state.isCoreStageBusy,
                busyLabel = if (isPictureBusy) pictureBusyLabel else (state.coreStageStatusLabel ?: "rendering video…"),
                busyFraction = if (state.isCoreStageBusy) state.coreStageProgress.takeIf { it > 0f } else null,
                onPrimaryClick = {
                    if (showBackKey) {
                        onBack()
                    } else if (hasScriptClauses) {
                        onStartRenderToCut()
                    } else {
                        onNavigate(3)
                    }
                }
            )
        }

        if (renderGlobalOverlays) {
            StudioToast(message = state.toastMessage, onDismiss = vm::dismissToast)
        }
    }
}

@Composable
private fun PicturePortraitTile(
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
            .width(80.dp)
            .dropShadow(shape, Shadow(radius = 4.dp, color = Color.Black.copy(alpha = if (AcTokens.isDark) 0.65f else 0.18f), offset = DpOffset(0.dp, 2.5.dp)))
            .clip(shape)
            .background(bg)
            .border(1.dp, skirt, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        AcDisplay(
            radius = 6.dp,
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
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
            style = AcType.Caption.copy(color = fg, fontWeight = FontWeight.SemiBold, fontSize = 9.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PictureAddTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(9.dp)
    Column(
        modifier = modifier
            .width(76.dp)
            .clip(shape)
            .background(AcTokens.Ui)
            .border(1.dp, AcTokens.Hairline, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        AcDisplay(
            radius = 6.dp,
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
        ) {
            Icon(Icons.Sharp.Add, contentDescription = "Add portrait photo", tint = AcTokens.DisplayInk, modifier = Modifier.size(20.dp))
        }
        Text(
            text = "ADD PHOTO",
            style = AcType.Caption.copy(color = AcTokens.Ink, fontWeight = FontWeight.SemiBold, fontSize = 8.8.sp),
            maxLines = 1
        )
    }
}
