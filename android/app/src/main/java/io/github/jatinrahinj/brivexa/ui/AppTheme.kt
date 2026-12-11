package io.github.jatinrahinj.brivexa.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * Mobile palette shared by every screen. The colours are snapshot state so a
 * theme switch repaints the whole app without recreating the activity.
 *
 * They stay top-level values (instead of CompositionLocals) so the existing
 * controller canvas drawing code can keep reading them directly.
 */
private data class BrivexaPalette(
    val background: Color,
    val surface: Color,
    val elevated: Color,
    val crimson: Color,
    val cyan: Color,
    val text: Color,
    val muted: Color,
    val light: Boolean,
)

private val DarkPalette = BrivexaPalette(
    background = Color(0xFF090B0F),
    surface = Color(0xFF141821),
    elevated = Color(0xFF1C222E),
    crimson = Color(0xFFE11D48),
    cyan = Color(0xFF22D3EE),
    text = Color(0xFFF1F5F9),
    muted = Color(0xFF8B9AB0),
    light = false,
)

private val LightPalette = BrivexaPalette(
    background = Color(0xFFF4F6FB),
    surface = Color(0xFFFFFFFF),
    elevated = Color(0xFFE8EDF6),
    crimson = Color(0xFFDB1B47),
    cyan = Color(0xFF0E7490),
    text = Color(0xFF0F172A),
    muted = Color(0xFF5A6B82),
    light = true,
)

var BrivexaBg by mutableStateOf(DarkPalette.background)
    private set
var BrivexaSurface by mutableStateOf(DarkPalette.surface)
    private set
var BrivexaElevated by mutableStateOf(DarkPalette.elevated)
    private set
var BrivexaCrimson by mutableStateOf(DarkPalette.crimson)
    private set
var BrivexaCyan by mutableStateOf(DarkPalette.cyan)
    private set
var BrivexaText by mutableStateOf(DarkPalette.text)
    private set
var BrivexaMuted by mutableStateOf(DarkPalette.muted)
    private set

private var brivexaLightMode by mutableStateOf(false)

/** True when the light palette is active. */
val BrivexaIsLight: Boolean get() = brivexaLightMode

/** Applies the palette for [mode], falling back to the device setting for System. */
fun applyBrivexaTheme(mode: ThemeMode, systemDark: Boolean) {
    val palette = if (resolveDarkTheme(mode, systemDark)) DarkPalette else LightPalette
    BrivexaBg = palette.background
    BrivexaSurface = palette.surface
    BrivexaElevated = palette.elevated
    BrivexaCrimson = palette.crimson
    BrivexaCyan = palette.cyan
    BrivexaText = palette.text
    BrivexaMuted = palette.muted
    brivexaLightMode = palette.light
}

/** Reads whether the phone's system UI is currently in dark mode. */
fun systemDarkTheme(context: Context): Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

/**
 * Structural lines, borders and preview glyphs. White tints are used on the
 * dark palette and the equivalent dark tint is used on the light palette.
 */
fun brivexaLine(alpha: Float): Color =
    if (brivexaLightMode) Color(0xFF0F172A).copy(alpha = alpha) else Color.White.copy(alpha = alpha)

/** Analogue stick cap colours that stay readable on both palettes. */
fun brivexaStickCap(): Color =
    if (brivexaLightMode) Color(0xFFD6DDE9) else Color(0xFF1D222D)

fun brivexaStickCapInner(): Color =
    if (brivexaLightMode) Color(0xFFB7C2D3) else Color(0xFF13161F)

/** Colour behind the (inset) app surface, used for the system bars. */
fun themeSystemBarColor(dark: Boolean): Int =
    if (dark) 0xFF090B0F.toInt() else 0xFFF4F6FB.toInt()

/** Persists the user's appearance choice. */
object ThemeModeStore {
    private const val PREFS = "brivexa_appearance"
    private const val KEY = "theme_mode"

    fun load(context: Context): ThemeMode {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return ThemeMode.fromKey(prefs.getString(KEY, null))
    }

    fun save(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, mode.key)
            .apply()
    }
}
