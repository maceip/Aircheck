package com.example.ui.clipstudio

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.sharp.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.design.AcDisplay
import com.example.ui.design.AcKey
import com.example.ui.design.AcKeySize
import com.example.ui.design.AcNotice
import com.example.ui.design.AcNoticeKind
import com.example.ui.design.AcPrimaryKey
import com.example.ui.design.AcTokens
import com.example.ui.design.AcType
import kotlin.math.roundToInt

/** Eyebrow / section caption (Caption style, written uppercase). */
@Composable
fun SectionCaption(text: String, modifier: Modifier = Modifier, color: Color = AcTokens.Ink2) {
    Text(
        text = text.uppercase(),
        style = AcType.Caption.copy(color = color),
        modifier = modifier,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

enum class LedState { IDLE, WORKING, READY, ERROR }

data class PipelineLedState(
    val rig: LedState = LedState.IDLE,
    val voice: LedState = LedState.IDLE,
    val head: LedState = LedState.IDLE,
    val cut: LedState = LedState.IDLE,
)

/**
 * Top bar for the 3-stage creator progression (`01 SPARK` -> `02 PICTURE` -> `03 CUT`):
 * Doto step header with the active stage word in red, inactive step numbers muted & tappable,
 * plus trailing SIGMA pocket keys.
 */
@Composable
fun StudioTopBar(
    activeStage: Int,
    onNavigate: (Int) -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val normalizedActive = activeStage.coerceIn(1, 3)
    val stageNames = listOf("SPARK", "PICTURE", "CUT")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        stageNames.forEachIndexed { idx, name ->
            val stageNum = idx + 1
            val isActive = stageNum == normalizedActive
            Box(
                modifier = Modifier
                    .height(44.dp)
                    .defaultMinSize(minWidth = 34.dp)
                    .then(if (isActive) Modifier else Modifier.clickable(role = Role.Tab) { onNavigate(stageNum) })
                    .padding(horizontal = 2.dp)
                    .testTag("cs_crumb_$stageNum"),
                contentAlignment = Alignment.Center
            ) {
                if (isActive) {
                    Text(
                        text = buildAnnotatedString {
                            append("%02d ".format(stageNum))
                            withStyle(AcType.Step.copy(color = AcTokens.Red).toSpanStyle()) { append(name) }
                        },
                        style = AcType.Step,
                        maxLines = 1,
                        softWrap = false
                    )
                } else {
                    Text(
                        text = "%02d".format(stageNum),
                        style = AcType.Step.copy(color = AcTokens.ChassisLo),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
            content = trailing
        )
    }
}

@Composable
private fun TxLcdActivityBars(
    color: Color,
    leftFill: () -> Float = { 0.85f },
    rightFill: () -> Float = { 0.58f },
    modifier: Modifier = Modifier
) {
    val trackColor = AcTokens.LcdInk.copy(alpha = 0.16f)
    Canvas(modifier.size(width = 8.dp, height = 22.dp)) {
        val barW = 3.dp.toPx()
        val gap = size.width - barW * 2f
        val rx = barW + gap.coerceAtLeast(1f)
        drawRect(trackColor, Offset(0f, 0f), Size(barW, size.height))
        drawRect(trackColor, Offset(rx, 0f), Size(barW, size.height))
        val lh = (size.height * leftFill().coerceIn(0.15f, 1f))
        val rh = (size.height * rightFill().coerceIn(0.15f, 1f))
        drawRect(color, Offset(0f, size.height - lh), Size(barW, lh))
        drawRect(color, Offset(rx, size.height - rh), Size(barW, rh))
    }
}

/**
 * TX-6 flush backlit technical LCD toast (`v32-notice-opt-b`, approved 2026-11-28):
 * Dual TX-6 activity bars, technical header + monospace message, and recessed SIGMA pocket [OK] key.
 */
@Composable
fun BoxScope.StudioToast(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    kind: AcNoticeKind = AcNoticeKind.SUCCESS
) {
    if (message.isNullOrBlank()) return
    val currentDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(message) {
        kotlinx.coroutines.delay(2_600L)
        currentDismiss()
    }
    AcNotice(
        kind = kind,
        modifier = modifier
            .align(Alignment.TopCenter)
            .padding(start = 14.dp, top = 56.dp, end = 14.dp)
            .fillMaxWidth()
            .testTag("cs_toast"),
        onClick = onDismiss,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TxLcdActivityBars(color = AcTokens.LcdInk)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "RIG NOTICE · ${kind.tagLabel}",
                    style = AcType.Caption.copy(fontSize = 8.8.sp, color = AcTokens.LcdInk.copy(alpha = 0.68f), fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
                Text(
                    text = message,
                    style = AcType.Label.copy(color = AcTokens.LcdInk, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(AcTokens.PocketBg)
                    .padding(2.5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(AcTokens.Chassis)
                        .border(0.75.dp, AcTokens.Hairline, CircleShape)
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .testTag("cs_toast_ok"),
                    contentAlignment = Alignment.Center
                ) {
                    Text("OK", style = AcType.Caption.copy(color = AcTokens.Ink, fontWeight = FontWeight.Bold, fontSize = 9.5.sp))
                }
            }
        }
    }
}

/** Tappable TX-6 backlit technical LCD alert / info strip (`v32-notice-opt-b`). */
@Composable
fun StudioStatusLine(
    error: String?,
    notice: String?,
    onDismissError: () -> Unit,
    onDismissNotice: () -> Unit
) {
    val (text, kind, dismiss) = when {
        !error.isNullOrBlank() -> Triple(error, AcNoticeKind.ERROR, onDismissError)
        !notice.isNullOrBlank() -> Triple(notice, AcNoticeKind.INFO, onDismissNotice)
        else -> return
    }
    val barColor = if (kind == AcNoticeKind.ERROR) AcTokens.Red else AcTokens.LcdInk
    AcNotice(
        kind = kind,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 3.dp)
            .testTag("cs_status_line"),
        onClick = dismiss,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            TxLcdActivityBars(color = barColor, leftFill = { 0.9f }, rightFill = { 0.45f })
            Text(
                text = text,
                style = AcType.Label.copy(
                    color = if (kind == AcNoticeKind.ERROR) AcTokens.Red else AcTokens.LcdInk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * TX-6 flush backlit technical LCD progress unit (`cs_busy_box`, `v32-notice-opt-b` approved 2026-11-28):
 * Replaces [AcPrimaryKey] inside [StudioDock] during major generations (TTS render, 200s Talking Head /
 * Final Video render, Backdrop set generation, and Spark 4-beat AI outlining).
 * Displays live-animated dual TX-6 activity bars, real substage + elapsed clock, measured %, and a 16-cell LCD bar.
 */
@Composable
fun StudioProgressDisplay(
    label: String,
    progressFraction: Float?,
    modifier: Modifier = Modifier,
    height: Dp = 56.dp,
    tag: String = "cs_busy_box"
) {
    val target = (progressFraction ?: 0f).coerceIn(0f, 1f)
    val animatedState = animateFloatAsState(target, tween(180, easing = LinearEasing), label = "busy_progress")
    val pulseTransition = rememberInfiniteTransition(label = "busy_rail_pulse")
    val railScanState = pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "busy_rail_scan"
    )
    AcNotice(
        kind = AcNoticeKind.BUSY,
        modifier = modifier
            .height(height)
            .testTag(tag),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            TxLcdActivityBars(
                color = AcTokens.KoOrange,
                leftFill = {
                    val phase = railScanState.value * 2f * Math.PI.toFloat()
                    0.35f + 0.60f * kotlin.math.abs(kotlin.math.sin(phase))
                },
                rightFill = {
                    val phase = railScanState.value * 2f * Math.PI.toFloat()
                    0.30f + 0.65f * kotlin.math.abs(kotlin.math.cos(phase * 1.3f))
                }
            )
            Text(
                text = label,
                style = AcType.Label.copy(color = AcTokens.LcdInk, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (progressFraction != null) {
                Text(
                    text = "${(target * 100f).roundToInt()}%",
                    style = AcType.numeral(17.sp).copy(color = AcTokens.LcdInk),
                    maxLines = 1
                )
            }
        }
        // 16-cell TX-6 backlit LCD segmented progress bar driven strictly in the draw phase (zero 60 Hz recompositions!).
        val cells = 16
        val unlitCell = AcTokens.LcdInk.copy(alpha = 0.16f)
        val scanCell = AcTokens.LcdInk.copy(alpha = 0.65f)
        val litCell = AcTokens.KoOrange
        Box(
            Modifier
                .fillMaxWidth()
                .height(5.dp)
                .drawBehind {
                    val litCells = if (progressFraction != null) (animatedState.value * cells).roundToInt().coerceIn(0, cells) else 0
                    val scanIdx = ((railScanState.value * (cells - litCells).coerceAtLeast(1)).toInt() + litCells).coerceIn(0, cells - 1)
                    val gap = 2.dp.toPx()
                    val cellW = ((size.width - gap * (cells - 1)) / cells).coerceAtLeast(2f)
                    for (i in 0 until cells) {
                        val c = when {
                            i < litCells -> litCell
                            i == scanIdx -> scanCell
                            else -> unlitCell
                        }
                        drawRoundRect(
                            color = c,
                            topLeft = Offset(i * (cellW + gap), 0f),
                            size = Size(cellW, size.height),
                            cornerRadius = CornerRadius(1.dp.toPx(), 1.dp.toPx())
                        )
                    }
                }
        )
    }
}

/**
 * Animated TP-7 precision tape-reel hardware loader displayed inside the video/picture monitor
 * during major generations (TTS, 200s Talking Head, Final Cut, Portrait Perturbation, Backdrop Set).
 */
@Composable
fun StudioReelLoader(
    label: String,
    progressFraction: Float? = null,
    modifier: Modifier = Modifier
) {
    val spinTransition = rememberInfiniteTransition(label = "tp7_reel_spin")
    val spinDegState = spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "tp7_reel_deg"
    )
    val shape = RoundedCornerShape(10.dp)
    val ringColor = AcTokens.MediaKeyHi
    val armColor = AcTokens.KoOrange
    val hubColor = AcTokens.DisplayInk
    Column(
        modifier = modifier
            .clip(shape)
            .background(AcTokens.Display.copy(alpha = 0.88f))
            .border(1.25.dp, AcTokens.MediaKeyHi, shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Canvas(Modifier.size(44.dp)) {
            val r = size.minDimension / 2f - 2.dp.toPx()
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(ringColor, radius = r, center = c, style = Stroke(1.5.dp.toPx()))
            val rad = Math.toRadians(spinDegState.value.toDouble()).toFloat()
            for (arm in 0 until 3) {
                val a = rad + arm * (2f * Math.PI.toFloat() / 3f)
                val ex = c.x + kotlin.math.cos(a) * r * 0.84f
                val ey = c.y + kotlin.math.sin(a) * r * 0.84f
                drawLine(armColor, c, Offset(ex, ey), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
            }
            drawCircle(hubColor, radius = 4.5.dp.toPx(), center = c)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = label,
                style = AcType.Label.copy(color = AcTokens.DisplayInk, fontSize = 12.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (progressFraction != null) {
                Text(
                    text = "${(progressFraction.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                    style = AcType.numeral(16.sp).copy(color = AcTokens.KoOrange),
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Bottom dock: optional [leading] OP-1 tile pair / well, then the screen's one [AcPrimaryKey]
 * (replaced by [StudioProgressDisplay] while a real job runs).
 */
@Composable
fun StudioDock(
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    primaryTag: String,
    modifier: Modifier = Modifier,
    leading: (@Composable RowScope.() -> Unit)? = null,
    primaryIcon: ImageVector? = null,
    primaryEnabled: Boolean = true,
    isBusy: Boolean = false,
    busyLabel: String? = null,
    busyFraction: Float? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 14.dp, top = 6.dp, end = 14.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading?.invoke(this)
        if (isBusy) {
            StudioProgressDisplay(
                label = busyLabel ?: "working…",
                progressFraction = busyFraction,
                modifier = Modifier.weight(1f)
            )
        } else {
            AcPrimaryKey(
                label = primaryLabel,
                onClick = onPrimaryClick,
                icon = primaryIcon,
                enabled = primaryEnabled,
                modifier = Modifier
                    .weight(1f)
                    .testTag(primaryTag)
            )
        }
    }
}

/** Bottom sheet surface on the hardware chassis. */
@Composable
fun StudioSheet(
    title: String,
    onDismiss: () -> Unit,
    closeTag: String,
    closeDescription: String,
    modifier: Modifier = Modifier,
    fill: Boolean = false,
    topInset: Dp = 118.dp,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.52f))
                .clickable(onClick = onDismiss)
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(if (fill) Modifier.fillMaxSize().padding(top = topInset) else Modifier)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(AcTokens.Chassis)
                .border(1.dp, AcTokens.Hairline, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .then(modifier),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(18.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(AcTokens.ChassisLo)
                )
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = AcType.Title)
                    if (subtitle != null) Text(subtitle, style = AcType.BodySmall)
                }
                AcKey(
                    icon = Icons.Sharp.Close,
                    contentDescription = closeDescription,
                    onClick = onDismiss,
                    size = AcKeySize.Small,
                    modifier = Modifier.testTag(closeTag)
                )
            }
            content()
        }
    }
}

fun Modifier.hairlineBottom(color: Color = AcTokens.Hairline): Modifier = drawBehind {
    drawLine(color, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1.dp.toPx())
}

fun Modifier.hairlineTop(color: Color = AcTokens.Hairline): Modifier = drawBehind {
    drawLine(color, Offset(0f, 0.5f), Offset(size.width, 0.5f), 1.dp.toPx())
}

/** Dual-lane TX-6 level meter driven strictly by real persisted [peaks] at [positionMs]. */
@Composable
fun StudioLevelMeter(
    peaks: List<Float>,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    fun levelAt(offset: Int): Float {
        if (peaks.isEmpty() || durationMs <= 0L || (!isPlaying && positionMs == 0L)) return 0f
        val frac = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 0.999f)
        val idx = ((frac * peaks.size).toInt() + offset).coerceIn(0, peaks.lastIndex)
        return peaks[idx].coerceIn(0f, 1f)
    }
    val left = levelAt(0)
    val right = levelAt(1)
    AcDisplay(modifier = modifier.width(22.dp).testTag("cs_stereo_meter"), radius = 6.dp) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(3.dp)
                .drawBehind {
                    val laneW = 6.dp.toPx()
                    val gapW = 2.dp.toPx()
                    val barH = 1.5.dp.toPx()
                    val pitch = 4.dp.toPx()
                    val redZoneY = 20.dp.toPx()
                    val total = (size.height / pitch).toInt().coerceAtLeast(1)
                    val litL = (left * total).toInt()
                    val litR = (right * total).toInt()
                    for (i in 0 until total) {
                        val y = size.height - (i + 1) * pitch
                        val peak = y < redZoneY
                        fun c(lit: Boolean) = when {
                            lit && peak -> AcTokens.OpRed
                            lit -> AcTokens.OpGreen
                            else -> AcTokens.MediaKey
                        }
                        drawRect(c(i < litL), Offset(0f, y), Size(laneW, barH))
                        drawRect(c(i < litR), Offset(laneW + gapW, y), Size(laneW, barH))
                    }
                }
        )
    }
}

/**
 * Recessed fader slot with the sculpted 3D rectangular grooved fader cap (approved 2026-11-28):
 * 3.5dp dark skirt, specular top edge, and 3 vertical grip grooves with glowing orange/red center index.
 */
@Composable
fun StudioTickRuler(
    label: String,
    valueText: String,
    normalizedValue: Float,
    enabled: Boolean,
    onStep: (deltaSteps: Int) -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    centerDetent: Boolean = false
) {
    var accumPx by remember { mutableFloatStateOf(0f) }
    val latestStep by rememberUpdatedState(onStep)
    val norm = normalizedValue.coerceIn(0f, 1f)
    AcDisplay(
        modifier = modifier
            .fillMaxWidth()
            .height(68.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { accumPx = 0f },
                    onDragEnd = { accumPx = 0f },
                    onDragCancel = { accumPx = 0f }
                ) { change, dx ->
                    change.consume()
                    accumPx += dx
                    val pxPerStep = 14.dp.toPx()
                    val steps = (accumPx / pxPerStep).toInt()
                    if (steps != 0) {
                        accumPx -= steps * pxPerStep
                        latestStep(steps)
                    }
                }
            }
            .testTag(tag)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val padX = 16.dp.toPx()
                    val x0 = padX
                    val x1 = (size.width - padX).coerceAtLeast(x0 + 1f)
                    val trackY = size.height - 18.dp.toPx()

                    // Calibrated ticks flanking the recessed slot
                    val ticks = 32
                    for (i in 0..ticks) {
                        val x = x0 + (x1 - x0) * (i.toFloat() / ticks)
                        val isCenter = centerDetent && i == ticks / 2
                        val major = i % 4 == 0
                        val halfH = when {
                            isCenter -> 11.dp.toPx()
                            major -> 7.dp.toPx()
                            else -> 4.dp.toPx()
                        }
                        val tickColor = when {
                            !enabled -> AcTokens.MediaKey
                            isCenter -> AcTokens.OpRed
                            major -> AcTokens.OpGrey.copy(alpha = 0.75f)
                            else -> AcTokens.MediaKeyHi
                        }
                        drawLine(
                            tickColor,
                            Offset(x, trackY - halfH),
                            Offset(x, trackY + halfH),
                            if (isCenter) 1.5.dp.toPx() else 1.dp.toPx()
                        )
                    }

                    // Deep recessed black fader slot
                    val slotH = 6.dp.toPx()
                    drawRoundRect(
                        color = Color.Black,
                        topLeft = Offset(x0 - 4.dp.toPx(), trackY - slotH / 2f),
                        size = Size((x1 - x0) + 8.dp.toPx(), slotH),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    )

                    // Sculpted 3D Square/Rectangular Grooved Fader Cap
                    val nx = x0 + (x1 - x0) * norm
                    val capW = 20.dp.toPx()
                    val capH = 26.dp.toPx()
                    val skirt = 3.5.dp.toPx()
                    val r = 4.5.dp.toPx()
                    val capLeft = (nx - capW / 2f).coerceIn(x0 - capW / 2f, x1 - capW / 2f)
                    val capTop = trackY - capH / 2f

                    // Hard 3D bottom skirt
                    drawRoundRect(
                        color = Color(0xFF050507),
                        topLeft = Offset(capLeft, capTop + skirt),
                        size = Size(capW, capH),
                        cornerRadius = CornerRadius(r, r)
                    )
                    // Machined cap body gradient
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            0f to Color(0xFF3E3E46),
                            1f to Color(0xFF222227),
                            startY = capTop,
                            endY = capTop + capH
                        ),
                        topLeft = Offset(capLeft, capTop),
                        size = Size(capW, capH),
                        cornerRadius = CornerRadius(r, r)
                    )
                    // Specular top highlight
                    drawLine(
                        color = Color.White.copy(alpha = 0.28f),
                        start = Offset(capLeft + 3.dp.toPx(), capTop + 1.dp.toPx()),
                        end = Offset(capLeft + capW - 3.dp.toPx(), capTop + 1.dp.toPx()),
                        strokeWidth = 1.dp.toPx()
                    )
                    // 3 Vertical grip grooves: center glowing orange/red index + flanking grooves
                    val gTop = capTop + 4.dp.toPx()
                    val gBot = capTop + capH - 4.dp.toPx()
                    val centerX = capLeft + capW / 2f
                    val grooveOffset = 4.dp.toPx()
                    drawLine(Color.White.copy(alpha = 0.20f), Offset(centerX - grooveOffset, gTop), Offset(centerX - grooveOffset, gBot), 1.2.dp.toPx())
                    drawLine(if (enabled) AcTokens.OpOrange else AcTokens.OpGrey, Offset(centerX, gTop), Offset(centerX, gBot), 2.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.20f), Offset(centerX + grooveOffset, gTop), Offset(centerX + grooveOffset, gBot), 1.2.dp.toPx())
                }
        )
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(enabled = enabled) { latestStep(-1) }
                    .testTag("${tag}_dec")
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(enabled = enabled) { latestStep(1) }
                    .testTag("${tag}_inc")
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label.uppercase(), style = AcType.Caption.copy(color = AcTokens.OpGrey), maxLines = 1)
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black)
                    .border(0.75.dp, AcTokens.MediaKey, CircleShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    valueText,
                    style = AcType.Caption.copy(color = if (enabled) AcTokens.DisplayInk else AcTokens.OpGrey, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    modifier = Modifier.testTag("${tag}_value")
                )
            }
        }
    }
}

@Composable
fun ColumnScope.Gap(height: Dp) = Spacer(Modifier.height(height))
