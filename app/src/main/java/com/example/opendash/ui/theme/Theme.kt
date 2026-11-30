package com.example.opendash.ui.theme

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Light / dark selection. SYSTEM follows the OS, TIME goes dark from 19:00 to 06:00. */
enum class ThemeMode(val label: String, val short: String) {
    SYSTEM("Follow system", "Auto"),
    TIME("Dark after sunset", "Time"),
    LIGHT("Light", "Light"),
    DARK("Dark", "Dark"),
}

/** Persisted appearance settings: theme mode + Material You dynamic color. */
object OpenDashThemeController {
    private const val PREFS = "appearance"
    private const val KEY_MODE = "theme_mode"
    private const val KEY_DYNAMIC = "dynamic_color"

    private val _mode = MutableStateFlow(ThemeMode.SYSTEM)
    val mode = _mode.asStateFlow()

    private val _dynamic = MutableStateFlow(false)
    val dynamic = _dynamic.asStateFlow()

    fun init(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _mode.value = runCatching {
            ThemeMode.valueOf(p.getString(KEY_MODE, ThemeMode.SYSTEM.name)!!)
        }.getOrDefault(ThemeMode.SYSTEM)
        _dynamic.value = p.getBoolean(KEY_DYNAMIC, false)
    }

    fun setMode(context: Context, mode: ThemeMode) {
        _mode.value = mode
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, mode.name).apply()
    }

    fun setDynamic(context: Context, enabled: Boolean) {
        _dynamic.value = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DYNAMIC, enabled).apply()
    }
}

// Brand color scheme
// Neutral greys + one lime accent. Lime is only ever a fill with ink text on it
// (never lime text on a light surface). In light mode primary is ink, so filled
// buttons are black pills; in dark mode primary is lime.

private val LightScheme: ColorScheme = lightColorScheme(
    primary = Ink,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Lime,
    onPrimaryContainer = Ink,
    secondary = Color(0xFF55565C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE4E4E7),
    onSecondaryContainer = Ink,
    tertiary = Color(0xFFB45309),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFDE7C7),
    onTertiaryContainer = Color(0xFF3B1D00),
    error = Color(0xFFC62828),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFBE0DE),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFECECEE),
    onBackground = Ink,
    surface = Color(0xFFF7F7F8),
    onSurface = Ink,
    surfaceDim = Color(0xFFDCDCDF),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F7F8),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF1F1F3),
    surfaceContainerHighest = Color(0xFFE6E6E9),
    surfaceVariant = Color(0xFFE6E6E9),
    onSurfaceVariant = Color(0xFF6A6B72),
    outline = Color(0xFF9A9BA2),
    outlineVariant = Color(0xFFDDDDE1),
    scrim = Color(0xFF000000),
    inverseSurface = Ink,
    inverseOnSurface = Color(0xFFF2F2F3),
    inversePrimary = Lime,
)

private val DarkScheme: ColorScheme = darkColorScheme(
    primary = Lime,
    onPrimary = Ink,
    primaryContainer = Lime,
    onPrimaryContainer = Ink,
    secondary = Color(0xFFB9BAC0),
    onSecondary = Ink,
    secondaryContainer = Color(0xFF2A2A2E),
    onSecondaryContainer = Color(0xFFEDEDEF),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF2B1A00),
    tertiaryContainer = Color(0xFF4A3000),
    onTertiaryContainer = Color(0xFFFDE7C7),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF5C1512),
    onErrorContainer = Color(0xFFFBE0DE),
    background = Color(0xFF0A0A0B),
    onBackground = Color(0xFFEDEDEF),
    surface = Color(0xFF111113),
    onSurface = Color(0xFFEDEDEF),
    surfaceDim = Color(0xFF0A0A0B),
    surfaceBright = Color(0xFF34343A),
    surfaceContainerLowest = Color(0xFF070708),
    surfaceContainerLow = Color(0xFF111113),
    surfaceContainer = Color(0xFF18181B),
    surfaceContainerHigh = Color(0xFF212125),
    surfaceContainerHighest = Color(0xFF2B2B30),
    surfaceVariant = Color(0xFF2B2B30),
    onSurfaceVariant = Color(0xFF9D9EA5),
    outline = Color(0xFF6E6F76),
    outlineVariant = Color(0xFF2A2A2F),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFEDEDEF),
    inverseOnSurface = Ink,
    inversePrimary = Ink,
)

/** True while the app is rendering its dark scheme. */
val LocalIsDark = staticCompositionLocalOf { false }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OpenDashTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    remember(context) {
        OpenDashThemeController.init(context)
        true
    }
    val mode by OpenDashThemeController.mode.collectAsState()
    val dynamic by OpenDashThemeController.dynamic.collectAsState()
    val nightByClock by produceState(initialValue = isNightNow(), mode) {
        while (mode == ThemeMode.TIME) {
            value = isNightNow()
            delay(60_000)
        }
    }
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.TIME -> nightByClock
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkScheme
        else -> LightScheme
    }

    // Status/navigation bar icons must flip with the theme, not the OS setting.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            (view.context as? Activity)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }

    CompositionLocalProvider(LocalIsDark provides dark) {
        MaterialExpressiveTheme(
            colorScheme = colorScheme,
            typography = Typography,
            motionScheme = MotionScheme.expressive(),
            content = content,
        )
    }
}

private fun isNightNow(): Boolean {
    val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return h >= 19 || h < 6
}
