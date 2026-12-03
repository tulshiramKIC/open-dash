package com.example.opendash.ui.components

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.ui.theme.AppFont
import kotlinx.coroutines.delay

/**
 * Top announcement bar for a few seconds when the internet drops ("No internet") and when it
 * comes back ("Back online"). Uses validated internet, so the dash WiFi (no internet) doesn't
 * count as online.
 */
@Composable
fun BoxScope.ConnectivityBanner() {
    val ctx = LocalContext.current
    var online by remember { mutableStateOf<Boolean?>(null) }   // null = not known yet (no banner at start)
    DisposableEffect(Unit) {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        fun now() = runCatching {
            @Suppress("DEPRECATION")
            cm.allNetworks.any { n ->
                cm.getNetworkCapabilities(n)?.let {
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                } == true
            }
        }.getOrDefault(true)
        online = now()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) { online = now() }
            override fun onLost(n: Network) { online = now() }
            override fun onAvailable(n: Network) { online = now() }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
        onDispose { runCatching { cm.unregisterNetworkCallback(cb) } }
    }

    var shown by remember { mutableStateOf<Boolean?>(null) }   // which message is on screen
    var visible by remember { mutableStateOf(false) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(online) {
        val o = online ?: return@LaunchedEffect
        if (first) { first = false; if (o) return@LaunchedEffect }   // app start online: stay quiet
        delay(if (o) 300 else 1500)   // ignore a blip while networks hand over
        shown = o; visible = true
        delay(if (o) 2500 else 4500)
        visible = false
    }

    // Google map source switched by itself (free images blocked → official tiles / OpenFreeMap, or back).
    val imagesBlocked by com.example.opendash.data.GoogleTiles.imagesBlocked.collectAsState()
    val googleOn by com.example.opendash.data.NavSettings.googleMaps.collectAsState()
    var srcMsg by remember { mutableStateOf<Pair<String, String>?>(null) }
    var srcFirst by remember { mutableStateOf(true) }
    LaunchedEffect(imagesBlocked) {
        if (srcFirst) { srcFirst = false; return@LaunchedEffect }
        if (!googleOn) return@LaunchedEffect
        val key = com.example.opendash.data.ApiKeys.googleMaps.isNotBlank()
        srcMsg = if (imagesBlocked) "Google map images blocked" to
                (if (key) "Using official Google tiles with your key" else "Showing OpenFreeMap until they're back")
            else "Google map images are back" to "Back to the free map images"
        delay(4500); srcMsg = null
    }
    AnimatedVisibility(
        visible = srcMsg != null && !visible,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp, start = 16.dp, end = 16.dp),
    ) {
        val m = srcMsg ?: ("" to "")
        BannerPill(com.example.opendash.ui.OpenDashIcons.Layers, BannerTone.INFO, m.first, m.second)
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp, start = 16.dp, end = 16.dp),
    ) {
        val ok = shown == true
        BannerPill(com.example.opendash.ui.OpenDashIcons.Wifi, if (ok) BannerTone.GOOD else BannerTone.BAD,
            if (ok) "Back online" else "No internet",
            if (ok) "Maps, routing and search are back" else "Using offline map areas")
    }
}

/**
 * Persistent dash-health banner (analog mode, no video…) shown while the issue lasts. Sits
 * below the timed internet banner's slot so the two never overlap.
 */
@Composable
fun BoxScope.DashHealthBanner() {
    val issue by com.example.opendash.data.ConnectionHealth.current.collectAsState()
    AnimatedVisibility(
        visible = issue != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 8.dp, start = 16.dp, end = 16.dp),
    ) {
        val i = issue ?: return@AnimatedVisibility
        BannerPill(com.example.opendash.ui.OpenDashIcons.Dash, BannerTone.WARN, i.title, i.detail)
    }
}

internal enum class BannerTone { GOOD, BAD, WARN, INFO }

/** One look for every top bar: app surface pill, icon in a round chip, two short lines. */
@Composable
internal fun BannerPill(icon: androidx.compose.ui.graphics.vector.ImageVector, tone: BannerTone, title: String, detail: String) {
    val cs = androidx.compose.material3.MaterialTheme.colorScheme
    val (chipBg, chipFg) = when (tone) {
        BannerTone.GOOD -> com.example.opendash.ui.theme.Lime to com.example.opendash.ui.theme.Ink
        BannerTone.BAD -> Color(0xFFE5484D) to Color.White
        BannerTone.WARN -> Color(0xFFFFB020) to com.example.opendash.ui.theme.Ink
        BannerTone.INFO -> cs.surfaceContainerHighest to cs.onSurface
    }
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .shadow(10.dp, androidx.compose.foundation.shape.CircleShape, clip = false)
            .clip(androidx.compose.foundation.shape.CircleShape).background(cs.surfaceContainerHigh)
            .padding(start = 6.dp, end = 18.dp, top = 6.dp, bottom = 6.dp)) {
        Box(contentAlignment = Alignment.Center,
            modifier = Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(chipBg)) {
            androidx.compose.material3.Icon(icon, null, tint = chipFg, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = cs.onSurface, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont, maxLines = 1)
            Text(detail, color = cs.onSurfaceVariant, fontSize = 12.5.sp, fontFamily = AppFont, maxLines = 2)
        }
    }
}
