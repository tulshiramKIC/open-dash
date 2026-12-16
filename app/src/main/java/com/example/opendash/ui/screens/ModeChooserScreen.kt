package com.example.opendash.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.aa.StreamMode
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.AppFont
import com.example.opendash.ui.theme.Ink

/**
 * Shown when the app opens: pick what the dash shows this time, OpenDash's own map (the legacy
 * streaming) or Android Auto. The two modes keep separate settings; "Remember my choice" skips
 * this screen next time (change it any time in Settings → Streaming mode).
 */
@Composable
fun ModeChooserScreen(
    current: StreamMode,
    onPick: (mode: StreamMode, remember: Boolean) -> Unit,
) {
    var rememberChoice by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("How do you want to ride?", color = MaterialTheme.colorScheme.onSurface, fontSize = 28.sp,
            fontWeight = FontWeight.Bold, fontFamily = AppFont)
        Text("Choose what the dash shows this time.", color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 4.dp, bottom = 20.dp))
        ModeCard(
            icon = OpenDashIcons.Dash,
            title = "OpenDash map",
            body = "OpenDash draws the map and your route on the dash, with the phone screen off. The original streaming.",
            selected = current == StreamMode.LEGACY,
        ) { onPick(StreamMode.LEGACY, rememberChoice) }
        Spacer(Modifier.height(12.dp))
        ModeCard(
            icon = OpenDashIcons.Navi,
            title = "Android Auto",
            body = "Google Maps, Waze, music and calls from Android Auto, fitted to the round dash. Needs Android Auto's head unit server.",
            selected = current == StreamMode.ANDROID_AUTO,
        ) { onPick(StreamMode.ANDROID_AUTO, rememberChoice) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 16.dp).clip(CircleShape).clickable { rememberChoice = !rememberChoice }
                .padding(end = 12.dp),
        ) {
            Checkbox(checked = rememberChoice, onCheckedChange = { rememberChoice = it })
            Text("Remember my choice", color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontFamily = AppFont)
        }
        Text("You can switch modes later in Settings → Streaming mode.", color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.5.sp, fontFamily = AppFont, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun ModeCard(icon: ImageVector, title: String, body: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(if (selected) Modifier.border(2.dp, Ink, RoundedCornerShape(24.dp)) else Modifier)
            .clickable(onClick = onClick).padding(16.dp),
    ) {
        Box(contentAlignment = Alignment.Center,
            modifier = Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
            Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, fontFamily = AppFont,
                lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp))
            if (selected) Text("Last used", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                fontWeight = FontWeight.Medium, fontFamily = AppFont, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
