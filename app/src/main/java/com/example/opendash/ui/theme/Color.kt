package com.example.opendash.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

// ── Brand tokens ────────────────────────────────────────────────────────────
/** The one accent. Fill only, always with [Ink] content on top. */
val Lime = Color(0xFFE4F222)
/** Near-black used for text on lime, dark cards and the dock. */
val Ink = Color(0xFF111114)
/** Dark card used in both themes (dock, live bars, vehicle card). */
val InkCard = Color(0xFF17171A)
val InkCardHi = Color(0xFF242428)
val OnInk = Color(0xFFF2F2F3)
val OnInkMuted = Color(0xFF9C9CA3)

/** Urgency scale for due items: fine, getting close, due/overdue. */
val UrgOk: Color @Composable get() = if (LocalIsDark.current) Color(0xFF4ADE80) else Color(0xFF16A34A)
val UrgSoon: Color @Composable get() = if (LocalIsDark.current) Color(0xFFFBBF24) else Color(0xFFD97706)
val UrgDue: Color @Composable get() = if (LocalIsDark.current) Color(0xFFF87171) else Color(0xFFDC2626)

/**
 * Legacy palette names, bridged onto Material theme roles so every screen that
 * still references them follows the active light/dark scheme automatically.
 */
private val scheme
    @Composable get() = MaterialTheme.colorScheme

// Backgrounds and surfaces
val Bg0: Color @Composable get() = scheme.background
val Bg1: Color @Composable get() = scheme.surface
val Surf1: Color @Composable get() = scheme.surfaceContainer
val Surf2: Color @Composable get() = scheme.surfaceContainerHigh
val Surf3: Color @Composable get() = scheme.surfaceContainerHighest
val MapBase: Color @Composable get() = scheme.surfaceContainerLow

// Accent. Light: ink text, lime fills. Dark: lime text, faint lime tints.
val Gold: Color @Composable get() = scheme.primary
val GoldBright: Color @Composable get() = scheme.primary
val GoldDeep: Color @Composable get() = lerp(scheme.primary, scheme.onSurface, 0.35f)
val GoldTint: Color @Composable get() = if (LocalIsDark.current) Lime.copy(alpha = 0.16f) else Lime
val GoldTint2: Color @Composable get() = Lime.copy(alpha = if (LocalIsDark.current) 0.10f else 0.35f)
val GoldGlow: Color @Composable get() = Lime.copy(alpha = 0.35f)
val OnGold: Color @Composable get() = scheme.onPrimary

// Text
val TextHi: Color @Composable get() = scheme.onSurface
val TextMid: Color @Composable get() = scheme.onSurfaceVariant
val TextLo: Color @Composable get() = scheme.outline

// Hairlines / dividers
val Line: Color @Composable get() = scheme.outlineVariant
val Line2: Color @Composable get() = scheme.outlineVariant
val Line3: Color @Composable get() = scheme.outlineVariant.copy(alpha = 0.6f)

// Status
val Offline: Color @Composable get() = scheme.outline
val Alert: Color @Composable get() = scheme.error
val Danger: Color @Composable get() = scheme.error
val Warn: Color @Composable get() = scheme.tertiary
val Ok: Color @Composable get() = UrgOk

/** Google Maps route colours, shared by the phone map and the dash renderers. */
object RouteColors {
    const val ACTIVE = "#440DFA"     // selected / active route
    const val ALTERNATE = "#B4C1F8"  // other route options
    const val STROKE = "#7077F9"     // outline around both
}
