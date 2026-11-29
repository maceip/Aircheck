package com.example.ui.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// =============================================================================
// Aircheck Hardware Design System v3 (OP-1 Field, EP-133 K.O. II, SIGMA BF, TP-7, TX-6).
// Approved by Ryan 2026-11-28.
// =============================================================================

enum class AcKeySize(val height: Dp, val iconKey: Dp, val glyph: Dp, val padding: Dp) {
    Regular(height = 46.dp, iconKey = 50.dp, glyph = 20.dp, padding = 16.dp),
    Small(height = 38.dp, iconKey = 38.dp, glyph = 18.dp, padding = 12.dp)
}

@Composable
internal fun rememberAcPressed(interaction: MutableInteractionSource, enabled: Boolean): Boolean {
    val haptic = LocalHapticFeedback.current
    val isEnabled by rememberUpdatedState(enabled)
    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            if (event is PressInteraction.Press && isEnabled) {
                haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
            }
        }
    }
    val pressed by interaction.collectIsPressedAsState()
    return pressed && enabled
}

private fun Modifier.acSink(pressed: Boolean, depth: Dp): Modifier = graphicsLayer {
    if (pressed) {
        translationY = depth.toPx()
        scaleX = 0.98f
        scaleY = 0.98f
    }
}

/**
 * Tactile hardware elevation:
 * - Light Aluminum: crisp white specular top-left rim + tight bottom-right shadow.
 * - Stealth Black: ZERO outer grey fog — strictly a 1dp top specular rim + tight dark contact shadow.
 */
private fun Modifier.acRaised(shape: Shape, red: Boolean = false, soft: Boolean = false): Modifier {
    val isDark = AcTokens.isDark
    val dark = when {
        red -> AcTokens.RedLo.copy(alpha = if (isDark) 0.72f else 0.45f)
        isDark -> Color.Black.copy(alpha = if (soft) 0.68f else 0.78f)
        else -> AcTokens.RaiseShadow.copy(alpha = if (soft) 0.22f else 0.28f)
    }
    return if (isDark) {
        this
            .dropShadow(shape, Shadow(radius = if (soft) 6.dp else 8.dp, color = dark, offset = DpOffset(0.dp, 4.dp)))
            .innerShadow(shape, Shadow(radius = 0.dp, color = Color.White.copy(alpha = if (red) 0.28f else 0.12f), offset = DpOffset(0.dp, 1.dp)))
    } else {
        val hi = Color.White.copy(alpha = if (red) 0.78f else 0.9f)
        this
            .dropShadow(shape, Shadow(radius = if (soft) 5.dp else 6.dp, color = hi, offset = DpOffset((-2).dp, (-2).dp)))
            .dropShadow(shape, Shadow(radius = if (soft) 7.dp else 9.dp, color = dark, offset = DpOffset(3.dp, 4.dp)))
    }
}

private fun Modifier.acInset(shape: Shape, red: Boolean = false): Modifier {
    val isDark = AcTokens.isDark
    val darkShadow = if (red) AcTokens.RedLo.copy(alpha = 0.78f) else AcTokens.RaiseShadow.copy(alpha = if (isDark) 0.8f else 0.35f)
    val hiShadow = if (red) AcTokens.RedHi.copy(alpha = 0.35f) else Color.White.copy(alpha = if (isDark) 0.10f else 0.85f)
    return this
        .innerShadow(shape, Shadow(radius = 5.dp, color = darkShadow, offset = DpOffset(2.dp, 2.dp)))
        .innerShadow(shape, Shadow(radius = 4.dp, color = hiShadow, offset = DpOffset((-1).dp, (-1).dp)))
}

// -----------------------------------------------------------------------------
// 1. AcKey + AcSigmaPocketKey — tactile controls & SIGMA recessed pocket buttons
// -----------------------------------------------------------------------------

@Composable
fun AcKey(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    size: AcKeySize = AcKeySize.Regular,
    circle: Boolean = false,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    contentPadding: Dp? = null,
    role: Role = Role.Button,
    content: @Composable RowScope.(contentColor: Color) -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, enabled)
    val shape = if (circle) CircleShape else RoundedCornerShape(10.dp)
    val fg = when {
        !enabled -> AcTokens.Ink2
        selected -> AcTokens.DisplayInk
        else -> AcTokens.Ink
    }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = role,
                onClick = onClick
            )
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center
    ) {
        if (circle) {
            // SIGMA BF recessed circular pocket around round utility keys.
            Box(
                modifier = Modifier
                    .size(size.iconKey)
                    .clip(CircleShape)
                    .background(AcTokens.PocketBg)
                    .innerShadow(CircleShape, Shadow(radius = 3.dp, color = AcTokens.PocketShadow, offset = DpOffset(1.5.dp, 2.dp)))
                    .padding(3.5.dp)
                    .alpha(if (enabled) 1f else 0.5f),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .size(size.iconKey - 7.dp)
                        .acSink(pressed, 1.dp)
                        .clip(CircleShape)
                        .background(if (selected) AcTokens.Red else AcTokens.Ui)
                        .innerShadow(CircleShape, Shadow(radius = 0.dp, color = Color.White.copy(alpha = if (AcTokens.isDark) 0.14f else 0.85f), offset = DpOffset(0.dp, 1.dp))),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    content(fg)
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .heightIn(min = size.height)
                    .widthIn(min = size.height)
                    .acSink(pressed, 1.5.dp)
                    .then(if (pressed) Modifier else Modifier.acRaised(shape, red = selected))
                    .clip(shape)
                    .background(if (selected) AcTokens.Red else AcTokens.Ui)
                    .then(if (pressed) Modifier.acInset(shape, red = selected) else Modifier)
                    .padding(horizontal = contentPadding ?: size.padding)
                    .alpha(if (enabled) 1f else 0.5f),
                horizontalArrangement = horizontalArrangement,
                verticalAlignment = Alignment.CenterVertically
            ) {
                content(fg)
            }
        }
    }
}

@Composable
fun AcKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    size: AcKeySize = AcKeySize.Regular,
    icon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    maxLines: Int = 1,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    role: Role = Role.Button
) {
    AcKey(
        onClick = onClick,
        modifier = modifier,
        selected = selected,
        enabled = enabled,
        size = size,
        horizontalArrangement = horizontalArrangement,
        role = role
    ) { fg ->
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(size.glyph))
        }
        Text(
            text = label,
            style = AcType.Label.copy(color = fg),
            maxLines = maxLines,
            softWrap = maxLines > 1,
            overflow = TextOverflow.Ellipsis,
            modifier = if (trailingIcon != null) Modifier.weight(1f, fill = false) else Modifier
        )
        if (trailingIcon != null) {
            Icon(trailingIcon, contentDescription = null, tint = fg, modifier = Modifier.size(size.glyph))
        }
    }
}

@Composable
fun AcKey(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    size: AcKeySize = AcKeySize.Regular,
    badgeColor: Color? = null
) {
    Box(contentAlignment = Alignment.Center) {
        AcKey(
            onClick = onClick,
            modifier = modifier,
            selected = selected,
            enabled = enabled,
            size = size,
            circle = true
        ) { fg ->
            Icon(icon, contentDescription = contentDescription, tint = fg, modifier = Modifier.size(size.glyph))
        }
        if (badgeColor != null) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .padding(start = size.iconKey * 0.56f, bottom = size.iconKey * 0.56f)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(AcTokens.Chassis)
                    .padding(1.5.dp)
                    .clip(CircleShape)
                    .background(badgeColor)
            )
        }
    }
}

// -----------------------------------------------------------------------------
// 1b. OP-1 Field Square Module Tile Grid (01 · AcOpTileGrid / AcOpTile / AcOpHoldTile)
// -----------------------------------------------------------------------------

/**
 * OP-1 Field flush square/rectangular tile container: 1.5dp dark machined channels with
 * symmetric outer corner clipping so inner tiles never poke past rounded corners.
 */
@Composable
fun AcOpTileGrid(
    modifier: Modifier = Modifier,
    radius: Dp = 11.dp,
    content: @Composable RowScope.() -> Unit
) {
    val outer = RoundedCornerShape(radius)
    val inner = RoundedCornerShape((radius - 1.5.dp).coerceAtLeast(4.dp))
    Box(
        modifier = modifier
            .dropShadow(outer, Shadow(radius = 0.dp, color = AcTokens.ChassisHi, offset = DpOffset(0.dp, 1.dp)))
            .clip(outer)
            .background(AcTokens.Seam)
            .padding(1.5.dp)
            .clip(inner)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .background(AcTokens.Seam),
            horizontalArrangement = Arrangement.spacedBy(1.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/**
 * One OP-1 Field flush plate seating a raised circular cap (with optional micro-caption below).
 */
@Composable
fun AcOpTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    iconTint: Color? = null,
    caption: String? = null,
    label: String? = null,
    selected: Boolean = false,
    toggle: Boolean? = null,
    enabled: Boolean = true,
    height: Dp = 56.dp
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, enabled)
    val lit = selected || toggle == true
    val capBg = when {
        lit -> AcTokens.Red
        else -> AcTokens.TileCap
    }
    val fg = when {
        !enabled -> AcTokens.Ink2
        lit -> AcTokens.DisplayInk
        iconTint != null -> iconTint
        else -> AcTokens.Ink
    }
    Box(
        modifier = modifier
            .heightIn(min = height)
            .background(AcTokens.Ui)
            .innerShadow(RoundedCornerShape(0.dp), Shadow(radius = 0.dp, color = Color.White.copy(alpha = if (AcTokens.isDark) 0.08f else 0.8f), offset = DpOffset(0.dp, 1.dp)))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .semantics { this.selected = lit }
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.Center
    ) {
        if (label != null && icon == null) {
            Text(
                text = label.uppercase(),
                style = AcType.Caption.copy(
                    color = if (lit) AcTokens.Red else AcTokens.Ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                modifier = Modifier.padding(vertical = 4.dp, horizontal = 2.dp)
            ) {
                val capSize = if (caption != null) 32.dp else 38.dp
                Box(
                    modifier = Modifier
                        .size(capSize)
                        .acSink(pressed, 1.5.dp)
                        .dropShadow(CircleShape, Shadow(radius = 3.dp, color = Color.Black.copy(alpha = if (AcTokens.isDark) 0.55f else 0.18f), offset = DpOffset(0.dp, 2.dp)))
                        .clip(CircleShape)
                        .background(capBg)
                        .border(0.75.dp, Color.Black.copy(alpha = if (AcTokens.isDark) 0.45f else 0.08f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = contentDescription,
                            tint = fg,
                            modifier = Modifier.size(if (caption != null) 17.dp else 20.dp)
                        )
                    }
                }
                if (caption != null) {
                    Text(
                        text = caption.uppercase(),
                        style = AcType.Caption.copy(
                            fontSize = 8.sp,
                            letterSpacing = 0.04.sp,
                            color = if (lit) AcTokens.Red else AcTokens.Ink2
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Press-and-hold OP-1 Field record tile with raised oblong cap + punch-orange record dot.
 */
@Composable
fun AcOpHoldTile(
    onPress: () -> Unit,
    onRelease: () -> Unit,
    held: Boolean,
    caption: String,
    semanticsLabel: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 62.dp
) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = modifier
            .heightIn(min = height)
            .background(AcTokens.Ui)
            .innerShadow(RoundedCornerShape(0.dp), Shadow(radius = 0.dp, color = Color.White.copy(alpha = if (AcTokens.isDark) 0.08f else 0.8f), offset = DpOffset(0.dp, 1.dp)))
            .semantics(mergeDescendants = true) {
                this.role = Role.Button
                onClick(label = semanticsLabel) {
                    if (held) release() else press()
                    true
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectAcHoldGesture(
                    onPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                        press()
                    },
                    onRelease = { release() }
                )
            }
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .height(40.dp)
                .acSink(held && enabled, 2.dp)
                .dropShadow(CircleShape, Shadow(radius = 4.dp, color = Color.Black.copy(alpha = if (AcTokens.isDark) 0.6f else 0.20f), offset = DpOffset(0.dp, 2.dp)))
                .clip(CircleShape)
                .background(if (held) AcTokens.KoOrange else AcTokens.TileCap)
                .border(0.75.dp, Color.Black.copy(alpha = if (AcTokens.isDark) 0.45f else 0.09f), CircleShape)
                .padding(horizontal = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (held) AcTokens.DisplayInk else AcTokens.KoOrange)
            )
            Text(
                text = caption.uppercase(),
                style = AcType.Caption.copy(
                    color = if (held) AcTokens.DisplayInk else AcTokens.Ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// -----------------------------------------------------------------------------
// 1c. EP-133 K.O. II Mechanical Pad + Chassis Pin-Hole LED (02 · AcKoPad)
// -----------------------------------------------------------------------------

enum class AcKoPadTone { CHALK, ASH, CHARCOAL }

/**
 * EP-133 K.O. II square mechanical keycap with 3dp hard skirt, corner index + bottom label,
 * and an external chassis pin-hole LED seated above the cap.
 */
@Composable
fun AcKoPad(
    indexTag: String,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    ledLabel: String = indexTag,
    tone: AcKoPadTone = AcKoPadTone.ASH,
    enabled: Boolean = true,
    keyHeight: Dp = 46.dp
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, enabled)
    val skirt = 3.dp
    val shape = RoundedCornerShape(6.dp)
    val (bg, skirtColor, fg) = when {
        selected -> Triple(AcTokens.KoOrange, AcTokens.KoOrangeSkirt, Color.White)
        tone == AcKoPadTone.CHARCOAL -> Triple(AcTokens.KoCharcoal, AcTokens.KoCharcoalSkirt, AcTokens.DisplayInk)
        tone == AcKoPadTone.CHALK -> Triple(AcTokens.Ui, AcTokens.ChassisLo, AcTokens.Ink)
        else -> Triple(AcTokens.KoAsh, AcTokens.KoAshSkirt, AcTokens.KoAshInk)
    }
    Column(
        modifier = modifier
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick
            )
            .semantics { this.selected = selected }
            .alpha(if (enabled) 1f else 0.5f),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            AcLed(on = selected, size = 6.dp)
            Text(
                text = ledLabel.uppercase(),
                style = AcType.Caption.copy(fontSize = 8.5.sp, color = AcTokens.Ink2),
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(keyHeight + skirt)
                .padding(bottom = skirt)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(keyHeight)
                    .acSink(pressed, 2.dp)
                    .then(
                        if (pressed) Modifier else Modifier
                            .dropShadow(shape, Shadow(radius = 5.dp, color = Color.Black.copy(alpha = if (AcTokens.isDark) 0.65f else 0.20f), offset = DpOffset(0.dp, 3.dp)))
                            .drawBehind {
                                val r = 6.dp.toPx()
                                drawRoundRect(
                                    color = skirtColor,
                                    topLeft = Offset(0f, skirt.toPx()),
                                    size = Size(size.width, size.height),
                                    cornerRadius = CornerRadius(r, r)
                                )
                            }
                    )
                    .clip(shape)
                    .background(bg)
                    .innerShadow(shape, Shadow(radius = 0.dp, color = Color.White.copy(alpha = if (selected) 0.32f else 0.20f), offset = DpOffset(0.dp, 1.dp)))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = indexTag.uppercase(),
                    style = AcType.Caption.copy(color = fg.copy(alpha = 0.85f), fontWeight = FontWeight.Bold, fontSize = 9.5.sp),
                    maxLines = 1
                )
                Text(
                    text = label,
                    style = AcType.Label.copy(color = fg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// 1d. TX-6 Oblong Bar-LED Multi-Toggle Switch (07 · AcTxTogglePill)
// -----------------------------------------------------------------------------

/**
 * TX-6 oblong metallic switch with an inset horizontal indicator bar (dark off, glowing orange active).
 */
@Composable
fun AcTxTogglePill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, enabled)
    val shape = CircleShape
    val skirt = 2.5.dp
    Box(
        modifier = modifier
            .height(36.dp + skirt)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Checkbox,
                onClick = onClick
            )
            .semantics { this.selected = active }
            .padding(bottom = skirt)
            .alpha(if (enabled) 1f else 0.55f)
    ) {
        Row(
            modifier = Modifier
                .height(36.dp)
                .acSink(pressed, 1.5.dp)
                .then(
                    if (pressed) Modifier else Modifier
                        .dropShadow(shape, Shadow(radius = 4.dp, color = Color.Black.copy(alpha = if (AcTokens.isDark) 0.65f else 0.18f), offset = DpOffset(0.dp, 3.dp)))
                        .drawBehind {
                            val r = size.height / 2f
                            drawRoundRect(
                                color = AcTokens.TxPillSkirt,
                                topLeft = Offset(0f, skirt.toPx()),
                                size = Size(size.width, size.height),
                                cornerRadius = CornerRadius(r, r)
                            )
                        }
                )
                .clip(shape)
                .background(AcTokens.TxPill)
                .innerShadow(shape, Shadow(radius = 0.dp, color = Color.White.copy(alpha = if (AcTokens.isDark) 0.12f else 0.82f), offset = DpOffset(0.dp, 1.dp)))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val barShape = RoundedCornerShape(2.dp)
            Box(
                Modifier
                    .size(width = 16.dp, height = 6.dp)
                    .then(
                        if (active) Modifier.dropShadow(barShape, Shadow(radius = 5.dp, color = AcTokens.KoOrange.copy(alpha = 0.8f)))
                        else Modifier
                    )
                    .clip(barShape)
                    .background(if (active) AcTokens.KoOrange else AcTokens.MediaKeyLo)
            )
            Text(
                text = label,
                style = AcType.Label.copy(color = AcTokens.Ink, fontSize = 11.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// -----------------------------------------------------------------------------
// 1e. EP-133 K.O. II Engraved Callout Bracket + SIGMA Diamond-Knurl Grip
// -----------------------------------------------------------------------------

/** EP-133 K.O. II 1dp engraved technical callout bracket (`┌─ LABEL ──────┐`). */
@Composable
fun AcEngravedBracket(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = AcTokens.Ink2
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Canvas(Modifier.size(width = 12.dp, height = 8.dp)) {
            val s = 1.dp.toPx()
            val y = size.height * 0.35f
            drawLine(color.copy(alpha = 0.7f), Offset(0f, y), Offset(size.width, y), s)
            drawLine(color.copy(alpha = 0.7f), Offset(0f, y), Offset(0f, size.height), s)
        }
        Text(
            text = text.uppercase(),
            style = AcType.Caption.copy(color = color, fontWeight = FontWeight.SemiBold, fontSize = 9.5.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Canvas(Modifier.weight(1f).height(8.dp)) {
            val s = 1.dp.toPx()
            val y = size.height * 0.35f
            drawLine(color.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), s)
            drawLine(color.copy(alpha = 0.5f), Offset(size.width, y), Offset(size.width, size.height), s)
        }
    }
}

/** SIGMA BF cross-hatched diamond-knurl grip strip for high-friction drag resize bars. */
@Composable
fun AcKnurlGrip(modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .height(13.dp)
            .clip(shape)
            .background(AcTokens.MediaKeyLo)
            .border(0.75.dp, AcTokens.MediaKey, shape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.matchParentSize()) {
            val step = 6.dp.toPx()
            val hi = Color.White.copy(alpha = 0.13f)
            var x = -size.height
            while (x < size.width + size.height) {
                drawLine(hi, Offset(x, 0f), Offset(x + size.height, size.height), 0.8.dp.toPx())
                drawLine(hi, Offset(x + size.height, 0f), Offset(x, size.height), 0.8.dp.toPx())
                x += step
            }
            val barW = 28.dp.toPx()
            drawLine(
                color = AcTokens.DisplayInk.copy(alpha = 0.7f),
                start = Offset((size.width - barW) / 2f, size.height / 2f),
                end = Offset((size.width + barW) / 2f, size.height / 2f),
                strokeWidth = 2.dp.toPx()
            )
        }
    }
}

// -----------------------------------------------------------------------------
// 1f. AcVideoOverlayKey — controls overlaid on video are FLAT
// -----------------------------------------------------------------------------

@Composable
fun AcVideoOverlayKey(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 52.dp
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, enabled)
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(size)
            .graphicsLayer { if (pressed) { scaleX = 0.96f; scaleY = 0.96f } }
            .clip(CircleShape)
            .background(AcTokens.Display.copy(alpha = if (pressed) 0.62f else 0.42f))
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = AcTokens.DisplayInk, modifier = Modifier.size(size * 0.5f))
    }
}

// -----------------------------------------------------------------------------
// 2. AcPrimaryKey — the one raised red action per screen
// -----------------------------------------------------------------------------

private val PrimaryLabelStyle: TextStyle
    get() = AcType.Label.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)

@Composable
fun AcPrimaryKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, enabled)
    val shape = RoundedCornerShape(12.dp)
    val skirt = 4.dp
    val density = LocalDensity.current
    Box(
        modifier = modifier
            .height(50.dp + skirt)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            )
            .padding(bottom = skirt)
            .alpha(if (enabled) 1f else 0.45f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .graphicsLayer {
                    translationY = if (pressed) with(density) { 3.dp.toPx() } else 0f
                    if (pressed) { scaleX = 0.99f; scaleY = 0.99f }
                }
                .then(
                    if (pressed) Modifier else Modifier
                        .dropShadow(shape, Shadow(radius = 14.dp, color = AcTokens.RedLo.copy(alpha = 0.35f), offset = DpOffset(0.dp, 8.dp)))
                        .drawBehind {
                            val r = 12.dp.toPx()
                            drawRoundRect(
                                color = AcTokens.RedLo,
                                topLeft = Offset(0f, skirt.toPx()),
                                size = Size(size.width, size.height),
                                cornerRadius = CornerRadius(r, r)
                            )
                        }
                )
                .clip(shape)
                .background(Brush.verticalGradient(0f to AcTokens.RedHi, 0.65f to AcTokens.Red, 1f to AcTokens.Red))
                .innerShadow(shape, Shadow(radius = 0.dp, color = Color.White.copy(alpha = 0.32f), offset = DpOffset(0.dp, 1.dp)))
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = AcTokens.DisplayInk, modifier = Modifier.size(20.dp))
            }
            Text(
                text = label,
                style = PrimaryLabelStyle.copy(color = AcTokens.DisplayInk),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// -----------------------------------------------------------------------------
// 3. AcMediaWell + AcMediaKey
// -----------------------------------------------------------------------------

@Composable
fun AcMediaWell(
    modifier: Modifier = Modifier,
    padding: Dp = 6.dp,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(6.dp),
    content: @Composable RowScope.() -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .dropShadow(shape, Shadow(radius = 0.dp, color = AcTokens.ChassisHi, offset = DpOffset(0.dp, 1.dp)))
            .clip(shape)
            .background(AcTokens.Well)
            .innerShadow(shape, Shadow(radius = 5.dp, color = AcTokens.Well.copy(alpha = 0.9f), offset = DpOffset(0.dp, 2.dp)))
            .padding(padding),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

private val MediaCaptionStyle: TextStyle
    get() = AcType.Caption.copy(fontSize = 8.5.sp, letterSpacing = 0.06.sp, color = AcTokens.OpGrey)

@Composable
private fun AcMediaKeyFace(
    modifier: Modifier,
    pressed: Boolean,
    size: Dp,
    concave: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .heightIn(min = size)
            .widthIn(min = size)
            .acSink(pressed, 2.dp)
            .then(
                if (pressed) Modifier else Modifier
                    .dropShadow(shape, Shadow(radius = 8.dp, color = AcTokens.Well.copy(alpha = 0.6f), offset = DpOffset(0.dp, 4.dp)))
                    .dropShadow(shape, Shadow(radius = 0.dp, color = AcTokens.MediaKeyLo, offset = DpOffset(0.dp, 3.dp)))
            )
            .clip(shape)
            .background(Brush.verticalGradient(0f to AcTokens.MediaKeyHi, 0.45f to AcTokens.MediaKey, 1f to AcTokens.MediaKey))
            .then(
                if (concave) {
                    Modifier.drawBehind {
                        val dishR = (minOf(this.size.width, this.size.height) * 0.36f).coerceAtLeast(16.dp.toPx())
                        val center = Offset(this.size.width / 2f, this.size.height * 0.42f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to AcTokens.Well.copy(alpha = 0.42f),
                                0.78f to AcTokens.MediaKeyLo.copy(alpha = 0.25f),
                                1f to Color.White.copy(alpha = 0.08f),
                                center = center,
                                radius = dishR
                            ),
                            radius = dishR,
                            center = center
                        )
                    }
                } else {
                    Modifier
                }
            )
            .innerShadow(shape, Shadow(radius = 0.dp, color = Color.White.copy(alpha = 0.14f), offset = DpOffset(0.dp, 1.dp))),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
private fun BoxScope.AcMediaKeyContent(
    icon: ImageVector?,
    label: String?,
    contentDescription: String?,
    active: Boolean,
    enabled: Boolean,
    toggle: Boolean?,
    caption: String?
) {
    val glyph = when {
        !enabled -> AcTokens.OpGrey
        active -> AcTokens.RedHi
        else -> AcTokens.DisplayInk
    }
    if (toggle != null) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(6.dp)
                .then(
                    if (toggle) Modifier.dropShadow(CircleShape, Shadow(radius = 6.dp, color = AcTokens.RedHi))
                    else Modifier
                )
                .clip(CircleShape)
                .background(if (toggle) AcTokens.RedHi else AcTokens.MediaKeyLo)
        )
    }
    Column(
        modifier = Modifier.padding(horizontal = if (label != null) 14.dp else 0.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = contentDescription, tint = glyph, modifier = Modifier.size(22.dp))
            }
            if (label != null) {
                Text(label, style = AcType.Label.copy(color = glyph, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (caption != null) {
            Text(caption, style = MediaCaptionStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun AcMediaKey(
    icon: ImageVector?,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    toggle: Boolean? = null,
    caption: String? = null,
    label: String? = null,
    size: Dp = 56.dp
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, enabled)
    AcMediaKeyFace(
        modifier = modifier
            .semantics { if (toggle != null) this.selected = toggle }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            ),
        pressed = pressed,
        size = size
    ) {
        AcMediaKeyContent(icon, label, contentDescription, active, enabled, toggle, caption)
    }
}

@Composable
fun AcMediaKey(
    icon: ImageVector?,
    contentDescription: String?,
    onPress: () -> Unit,
    onRelease: () -> Unit,
    held: Boolean,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    enabled: Boolean = true,
    caption: String? = null,
    label: String? = null,
    size: Dp = 56.dp,
    concave: Boolean = false,
    semanticsLabel: String? = null
) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val haptic = LocalHapticFeedback.current
    AcMediaKeyFace(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                this.role = Role.Button
                onClick(label = semanticsLabel ?: label ?: contentDescription) {
                    if (held) release() else press()
                    true
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectAcHoldGesture(
                    onPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                        press()
                    },
                    onRelease = { release() }
                )
            },
        pressed = held && enabled,
        size = size,
        concave = concave
    ) {
        AcMediaKeyContent(icon, label, contentDescription, active, enabled, null, caption)
    }
}

suspend fun PointerInputScope.detectAcHoldGesture(
    onPress: () -> Unit,
    onRelease: () -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        down.consume()
        onPress()
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val tracked = event.changes.firstOrNull { it.id == down.id }
                if (tracked == null || !tracked.pressed) {
                    tracked?.consume()
                    break
                }
                tracked.consume()
            }
        } finally {
            onRelease()
        }
    }
}

// -----------------------------------------------------------------------------
// 4. AcDisplay — black OP-1 OLED panel for media
// -----------------------------------------------------------------------------

@Composable
fun AcDisplay(
    modifier: Modifier = Modifier,
    radius: Dp = 12.dp,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(radius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(AcTokens.Display)
            .innerShadow(shape, Shadow(radius = 8.dp, color = AcTokens.Well.copy(alpha = 0.92f), offset = DpOffset(0.dp, 2.dp))),
        contentAlignment = contentAlignment,
        content = content
    )
}

// -----------------------------------------------------------------------------
// 5. AcCard & AcNotice (Recessed Pitch-Black OP-1 OLED Readout — Zero Candy Stripes!)
// -----------------------------------------------------------------------------

@Composable
fun AcCard(
    modifier: Modifier = Modifier,
    tag: String? = null,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(start = 14.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(6.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, onClick != null)
    Column(
        modifier = modifier
            .acSink(pressed, 1.dp)
            .then(if (pressed) Modifier else Modifier.acRaised(shape, soft = true))
            .clip(shape)
            .background(AcTokens.Ui)
            .border(0.75.dp, AcTokens.Hairline, shape)
            .then(if (pressed) Modifier.acInset(shape) else Modifier)
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(contentPadding),
        verticalArrangement = verticalArrangement
    ) {
        if (tag != null) {
            Text(tag.uppercase(), style = AcType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        content()
    }
}

enum class AcNoticeKind {
    ERROR, SUCCESS, INFO, BUSY;

    val indicator: Color
        get() = when (this) {
            ERROR -> AcTokens.OpRed
            SUCCESS -> AcTokens.OpGreen
            INFO -> AcTokens.OpBlue
            BUSY -> AcTokens.OpOrange
        }

    val tagLabel: String
        get() = when (this) {
            ERROR -> "ALERT"
            SUCCESS -> "SYNC"
            INFO -> "INFO"
            BUSY -> "LIVE"
        }
}

/**
 * TX-6 flush backlit technical LCD readout window (`v32-notice-opt-b`, approved by Ryan 2026-11-28):
 * Squared 6dp cool silver-grey backlit LCD glass set into a crisp 1.5dp dark instrument bezel.
 * Replaces diagonal candy stripes everywhere and never mimics Android OS notification pills.
 */
@Composable
fun AcNotice(
    kind: AcNoticeKind,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(6.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(6.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, onClick != null)
    Column(
        modifier = modifier
            .acSink(pressed, 1.dp)
            .dropShadow(shape, Shadow(radius = 0.dp, color = AcTokens.ChassisHi, offset = DpOffset(0.dp, 1.dp)))
            .clip(shape)
            .background(AcTokens.LcdBg)
            .border(1.5.dp, AcTokens.LcdBezel, shape)
            .innerShadow(shape, Shadow(radius = 4.dp, color = Color.Black.copy(alpha = if (AcTokens.isDark) 0.72f else 0.28f), offset = DpOffset(0.dp, 2.dp)))
            .then(
                if (onClick != null) {
                    Modifier.clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                }
            )
            .semantics { stateDescription = kind.name.lowercase() }
            .padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content
    )
}

/**
 * Picture tile key: raised `ui` tile holding a small [AcDisplay] picture over a Label.
 */
@Composable
fun AcTileKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    picture: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed = rememberAcPressed(interaction, enabled)
    val fg = when {
        !enabled -> AcTokens.Ink2
        selected -> AcTokens.DisplayInk
        else -> AcTokens.Ink
    }
    Column(
        modifier = modifier
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .acSink(pressed, 1.5.dp)
            .then(if (pressed) Modifier else Modifier.acRaised(shape, red = selected, soft = true))
            .clip(shape)
            .background(if (selected) AcTokens.Red else AcTokens.Ui)
            .border(0.75.dp, if (selected) AcTokens.RedLo else AcTokens.Hairline, shape)
            .padding(6.dp)
            .alpha(if (enabled) 1f else 0.5f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        AcDisplay(
            radius = 7.dp,
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp),
            content = picture
        )
        Text(label, style = AcType.Label.copy(color = fg, fontSize = 11.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Chassis-mounted recessed pin-hole LED. */
@Composable
fun AcLed(on: Boolean, modifier: Modifier = Modifier, size: Dp = 7.dp, activeColor: Color = AcTokens.KoOrange) {
    Box(
        modifier
            .size(size)
            .then(if (on) Modifier.dropShadow(CircleShape, Shadow(radius = 5.dp, color = activeColor)) else Modifier)
            .clip(CircleShape)
            .background(if (on) activeColor else AcTokens.MediaKeyLo)
    )
}

// -----------------------------------------------------------------------------
// 6. AcField — recessed text field
// -----------------------------------------------------------------------------

private val FieldTextStyle: TextStyle
    get() = AcType.Body.copy(fontSize = 16.sp, lineHeight = 22.sp)

@Composable
fun AcField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textStyle: TextStyle = FieldTextStyle,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    val shape = RoundedCornerShape(10.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        textStyle = textStyle.copy(color = if (enabled) AcTokens.Ink else AcTokens.Ink2),
        cursorBrush = SolidColor(AcTokens.Red),
        decorationBox = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .clip(shape)
                    .background(AcTokens.Chassis)
                    .border(1.dp, AcTokens.Hairline, shape)
                    .innerShadow(shape, Shadow(radius = 5.dp, color = AcTokens.RaiseShadow.copy(alpha = if (AcTokens.isDark) 0.7f else 0.28f), offset = DpOffset(1.5.dp, 2.dp)))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty() && placeholder != null) {
                        Text(placeholder, style = textStyle.copy(color = AcTokens.Ink2))
                    }
                    inner()
                }
                trailing?.invoke(this)
            }
        }
    )
}

@Composable
fun AcField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    textStyle: TextStyle = FieldTextStyle,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    val shape = RoundedCornerShape(10.dp)
    BasicTextField(
        state = state,
        modifier = modifier,
        enabled = enabled,
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minLines, maxLines),
        keyboardOptions = keyboardOptions,
        textStyle = textStyle.copy(color = if (enabled) AcTokens.Ink else AcTokens.Ink2),
        cursorBrush = SolidColor(AcTokens.Red),
        decorator = { inner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 46.dp)
                    .clip(shape)
                    .background(AcTokens.Chassis)
                    .border(1.dp, AcTokens.Hairline, shape)
                    .innerShadow(shape, Shadow(radius = 5.dp, color = AcTokens.RaiseShadow.copy(alpha = if (AcTokens.isDark) 0.7f else 0.28f), offset = DpOffset(1.5.dp, 2.dp)))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(Modifier.weight(1f)) {
                    if (state.text.isEmpty() && placeholder != null) {
                        Text(placeholder, style = textStyle.copy(color = AcTokens.Ink2))
                    }
                    inner()
                }
                trailing?.invoke(this)
            }
        }
    )
}

// -----------------------------------------------------------------------------
// 7. AcPanel — chassis grouping panel with machined 1dp seam
// -----------------------------------------------------------------------------

@Composable
fun AcPanel(
    modifier: Modifier = Modifier,
    raised: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(10.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(10.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    val seamColor = AcTokens.Seam
    Column(
        modifier = modifier
            .then(
                if (raised) Modifier.dropShadow(shape, Shadow(radius = 14.dp, color = AcTokens.RaiseShadow.copy(alpha = if (AcTokens.isDark) 0.65f else 0.22f), offset = DpOffset(0.dp, 6.dp)))
                else Modifier
            )
            .clip(shape)
            .background(AcTokens.Chassis)
            .drawBehind {
                val r = 16.dp.toPx()
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    color = seamColor,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(stroke)
                )
            }
            .innerShadow(shape, Shadow(radius = 0.dp, color = AcTokens.ChassisHi, offset = DpOffset(0.dp, 1.dp)))
            .innerShadow(shape, Shadow(radius = 0.dp, color = AcTokens.ChassisLo, offset = DpOffset(0.dp, (-1).dp)))
            .padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content
    )
}
