package com.example.ui.design

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Hardware finish palette for Aircheck design v3 (OP-1 Field, EP-133 K.O. II, SIGMA BF, TP-7, TX-6).
 * Light = bead-blasted aluminum, Dark = stealth anodized black (crisp specular rim, zero grey fog).
 */
data class AcPalette(
    val isDark: Boolean,
    val chassis: Color,
    val chassisHi: Color,
    val chassisLo: Color,
    val ui: Color,
    val tileCap: Color,
    val ink: Color,
    val ink2: Color,
    val hairline: Color,
    val seam: Color,
    val well: Color,
    val mediaKey: Color,
    val mediaKeyHi: Color,
    val mediaKeyLo: Color,
    val koAsh: Color,
    val koAshSkirt: Color,
    val koAshInk: Color,
    val koCharcoal: Color,
    val koCharcoalSkirt: Color,
    val pocketBg: Color,
    val pocketShadow: Color,
    val txPill: Color,
    val txPillSkirt: Color,
    val lcdBg: Color,
    val lcdInk: Color,
    val lcdBezel: Color,
    val raiseHighlight: Color,
    val raiseShadow: Color
)

val LightAcPalette = AcPalette(
    isDark = false,
    chassis = Color(0xFFD6D7D3),
    chassisHi = Color(0xFFF3F3F0),
    chassisLo = Color(0xFFA5A6A1),
    ui = Color(0xFFF4F4F1),
    tileCap = Color(0xFFF8F8F6),
    ink = Color(0xFF141414),
    ink2 = Color(0xFF565753),
    hairline = Color(0xFFB6B7B2),
    seam = Color(0xFF9E9F9A),
    well = Color(0xFF0B0B0D),
    mediaKey = Color(0xFF2D2D31),
    mediaKeyHi = Color(0xFF424248),
    mediaKeyLo = Color(0xFF141417),
    koAsh = Color(0xFF9B9D99),
    koAshSkirt = Color(0xFF676965),
    koAshInk = Color(0xFFF7F7F5),
    koCharcoal = Color(0xFF28282C),
    koCharcoalSkirt = Color(0xFF101013),
    pocketBg = Color(0xFFC2C3BE),
    pocketShadow = Color(0x52232421),
    txPill = Color(0xFFD9DAD6),
    txPillSkirt = Color(0xFF999A95),
    lcdBg = Color(0xFFDFE4E8),
    lcdInk = Color(0xFF111315),
    lcdBezel = Color(0xFF26282C),
    raiseHighlight = Color.White,
    raiseShadow = Color(0xFF52534F)
)

val DarkAcPalette = AcPalette(
    isDark = true,
    chassis = Color(0xFF18181B),
    chassisHi = Color(0xFF2B2B30),
    chassisLo = Color(0xFF09090B),
    ui = Color(0xFF232328),
    tileCap = Color(0xFF2B2B31),
    ink = Color(0xFFEDEDEB),
    ink2 = Color(0xFF9899A1),
    hairline = Color(0xFF2C2C33),
    seam = Color(0xFF09090B),
    well = Color(0xFF050507),
    mediaKey = Color(0xFF28282D),
    mediaKeyHi = Color(0xFF3A3A42),
    mediaKeyLo = Color(0xFF0E0E11),
    koAsh = Color(0xFF3B3C41),
    koAshSkirt = Color(0xFF17171B),
    koAshInk = Color(0xFFEDEDEB),
    koCharcoal = Color(0xFF212125),
    koCharcoalSkirt = Color(0xFF0A0A0D),
    pocketBg = Color(0xFF101013),
    pocketShadow = Color(0xCC000000),
    txPill = Color(0xFF26262B),
    txPillSkirt = Color(0xFF0C0C0F),
    lcdBg = Color(0xFF14171C),
    lcdInk = Color(0xFFF0F3F7),
    lcdBezel = Color(0xFF2C2E35),
    raiseHighlight = Color(0x22FFFFFF),
    raiseShadow = Color(0xFF000000)
)

/**
 * Aircheck design v3 color tokens (approved by Ryan 2026-11-28).
 */
object AcTokens {
    private var palette by mutableStateOf(LightAcPalette)

    val isDark: Boolean get() = palette.isDark

    fun setDark(dark: Boolean) {
        val target = if (dark) DarkAcPalette else LightAcPalette
        if (palette != target) palette = target
    }

    /** Screen background (device chassis). */
    val Chassis: Color get() = palette.chassis
    /** Panel bevel highlight. */
    val ChassisHi: Color get() = palette.chassisHi
    /** Panel bevel shade. */
    val ChassisLo: Color get() = palette.chassisLo

    /** App key and flush OP-1 tile surface. */
    val Ui: Color get() = palette.ui
    val TileCap: Color get() = palette.tileCap
    /** Always-light ink for glyphs/text on red keys, dark media keys, and black OLED displays. */
    val DisplayInk: Color = Color(0xFFF5F5F3)
    /** Text. */
    val Ink: Color get() = palette.ink
    /** Secondary text. */
    val Ink2: Color get() = palette.ink2
    /** Dividers and engraved hairlines. */
    val Hairline: Color get() = palette.hairline
    /** 1.5dp machined tile channel seam. */
    val Seam: Color get() = palette.seam

    /** K.O. II / SIGMA / TX-6 tactile material tokens. */
    val KoAsh: Color get() = palette.koAsh
    val KoAshSkirt: Color get() = palette.koAshSkirt
    val KoAshInk: Color get() = palette.koAshInk
    val KoCharcoal: Color get() = palette.koCharcoal
    val KoCharcoalSkirt: Color get() = palette.koCharcoalSkirt
    val KoOrange: Color = Color(0xFFEC4E20)
    val KoOrangeSkirt: Color = Color(0xFF9C2B0C)
    val PocketBg: Color get() = palette.pocketBg
    val PocketShadow: Color get() = palette.pocketShadow
    val TxPill: Color get() = palette.txPill
    val TxPillSkirt: Color get() = palette.txPillSkirt
    val LcdBg: Color get() = palette.lcdBg
    val LcdInk: Color get() = palette.lcdInk
    val LcdBezel: Color get() = palette.lcdBezel

    /** Highlight / cast shadow endpoints. */
    val RaiseHighlight: Color get() = palette.raiseHighlight
    val RaiseShadow: Color get() = palette.raiseShadow

    /** Primary, selected, active media icon, LED on. */
    val Red: Color = Color(0xFFD71921)
    val RedHi: Color = Color(0xFFFF4A3D)
    val RedLo: Color = Color(0xFF8E0F14)

    /** Media key well. */
    val Well: Color get() = palette.well
    /** Media key body. */
    val MediaKey: Color get() = palette.mediaKey
    val MediaKeyHi: Color get() = palette.mediaKeyHi
    val MediaKeyLo: Color get() = palette.mediaKeyLo

    /** OP-1 / recessed OLED display background. */
    val Display: Color = Color(0xFF08080A)

    // Thin-line & indicator graphics inside OLED displays and hardware pips.
    val OpBlue: Color = Color(0xFF5894E6)
    val OpOrange: Color = Color(0xFFEC4E20)
    val OpGrey: Color = Color(0xFF9E9FA4)
    val OpRed: Color = Color(0xFFEF4B30)
    val OpGreen: Color = Color(0xFF38C27B)
}
