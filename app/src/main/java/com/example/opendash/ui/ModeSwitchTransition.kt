package com.example.opendash.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.TwoWheeler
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.aa.StreamMode
import com.example.opendash.ui.theme.AppFont
import com.example.opendash.ui.theme.Ink
import com.example.opendash.ui.theme.Lime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Shows [content] for the current mode, and plays a "launch" when the mode changes:
 * a lime disc bursts out of the centre and covers the app, an ink core opens inside it,
 * the bike streaks across on speed lines with the new mode's name, the mode swaps underneath,
 * and the disc pulls back into a dot to reveal it. About 1.6 s.
 */
@Composable
fun ModeSwitchHost(mode: StreamMode, content: @Composable (StreamMode) -> Unit) {
    var shown by remember { mutableStateOf(mode) }
    var target by remember { mutableStateOf<StreamMode?>(null) }
    val cover = remember { Animatable(0f) }     // 0 → 1 lime disc grows; 1 → 0 shrinks back
    val core = remember { Animatable(0f) }      // ink disc inside the lime
    val ride = remember { Animatable(0f) }      // bike + speed lines sweep, 0..1
    val text = remember { Animatable(0f) }      // label pop

    LaunchedEffect(mode) {
        if (mode == shown) return@LaunchedEffect
        target = mode
        cover.snapTo(0f); core.snapTo(0f); ride.snapTo(0f); text.snapTo(0f)
        cover.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
        launch { core.animateTo(1f, tween(380, easing = LinearOutSlowInEasing)) }
        launch { ride.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
        delay(160)
        text.animateTo(1f, tween(260, easing = FastOutSlowInEasing))
        shown = mode                                   // swap the app underneath
        delay(420)
        launch { text.animateTo(0f, tween(180)) }
        core.animateTo(0f, tween(220))
        cover.animateTo(0f, tween(380, easing = FastOutSlowInEasing))
        target = null
    }

    Box(Modifier.fillMaxSize()) {
        content(shown)
        val t = target ?: return@Box
        val cfg = LocalConfiguration.current
        val maxR = hypot(cfg.screenWidthDp.toFloat(), cfg.screenHeightDp.toFloat()) / 2f + 24f
        val streaks = remember { List(14) { Triple(Random.nextFloat(), 0.25f + Random.nextFloat() * 0.5f, 2f + Random.nextFloat() * 6f) } }

        // Swallow touches while the launch plays.
        Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {})

        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = maxR.dp.toPx()
            drawCircle(Lime, radius = r * cover.value, center = c)
            drawCircle(Ink, radius = r * 0.92f * core.value * cover.value, center = c)
            // Speed lines streaking right-to-left past the bike.
            if (core.value > 0.3f) streaks.forEach { (y, len, w) ->
                val x0 = size.width * (1.2f - ride.value * 1.6f) + y * size.width * 0.5f
                val yy = size.height * (0.38f + y * 0.24f)
                drawLine(Lime.copy(alpha = 0.55f * core.value), Offset(x0, yy), Offset(x0 + size.width * len, yy),
                    strokeWidth = w, cap = StrokeCap.Round)
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.align(Alignment.Center).alpha(core.value),
        ) {
            val bikeX = (-220f + ride.value * 440f) * (1f - text.value * 0.98f)
            Box(contentAlignment = Alignment.Center,
                modifier = Modifier.offset(x = bikeX.dp).size(96.dp).clip(CircleShape).background(Lime)) {
                Icon(if (t == StreamMode.ANDROID_AUTO) Icons.Rounded.TwoWheeler else Icons.Rounded.Map, null,
                    tint = Ink, modifier = Modifier.size(54.dp))
            }
            Text(
                if (t == StreamMode.ANDROID_AUTO) "Android Auto" else "OpenDash map",
                color = Lime, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = AppFont,
                modifier = Modifier.padding(top = 22.dp).scale(0.6f + 0.4f * text.value).alpha(text.value),
            )
            Text(
                if (t == StreamMode.ANDROID_AUTO) "Your phone's Android Auto on the dash" else "OpenDash draws the map",
                color = Lime.copy(alpha = 0.7f), fontSize = 15.sp, fontFamily = AppFont,
                modifier = Modifier.padding(top = 6.dp).alpha(text.value),
            )
        }
    }
}
