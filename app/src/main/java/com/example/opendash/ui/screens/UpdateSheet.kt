package com.example.opendash.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.BuildConfig
import com.example.opendash.data.AppUpdate
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.AppFont
import com.example.opendash.ui.theme.Lime
import kotlinx.coroutines.launch

/** "Update available" sheet: what's new, download with progress, then Android's installer. */
@Composable
fun UpdateSheetHost() {
    val show by AppUpdate.showSheet.collectAsState()
    if (!show) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by AppUpdate.state.collectAsState()
    LaunchedEffect(Unit) {
        if (st is AppUpdate.State.Idle || st is AppUpdate.State.Failed || st is AppUpdate.State.UpToDate) AppUpdate.check(ctx)
    }
    val close = { AppUpdate.dismiss(ctx, skipThisVersion = st is AppUpdate.State.Available) }

    OSheet(close) {
        val rel = when (val s = st) {
            is AppUpdate.State.Available -> s.release
            is AppUpdate.State.Downloading -> s.release
            is AppUpdate.State.Ready -> s.release
            is AppUpdate.State.Failed -> s.release
            else -> null
        }
        OSheetHead(
            when (st) {
                is AppUpdate.State.Checking, AppUpdate.State.Idle -> "Checking for updates…"
                is AppUpdate.State.UpToDate -> "You're up to date"
                is AppUpdate.State.Failed -> if (rel != null) "Update available" else "Couldn't check"
                else -> "Update available"
            },
            if (rel != null) "OpenDash ${rel.version} · you have ${BuildConfig.VERSION_NAME}"
            else "OpenDash ${BuildConfig.VERSION_NAME}",
            close,
        )

        if (rel != null && rel.notes.isNotBlank()) {
            Column(Modifier.padding(top = 14.dp).fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer).verticalScroll(rememberScrollState()).padding(14.dp)) {
                Text("What's new", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = AppFont)
                Text(rel.notes.replace(Regex("[#*`]"), "").trim(), color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.5.sp, lineHeight = 19.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 4.dp))
            }
        }

        if (BuildConfig.DEBUG && rel != null) {
            Text("This is a developer build. Android won't install a release over it, so uninstall it first (your data will be cleared).",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.5.sp, lineHeight = 17.sp, fontFamily = AppFont,
                modifier = Modifier.padding(top = 12.dp))
        }

        (st as? AppUpdate.State.Failed)?.let {
            Text(it.message, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, fontFamily = AppFont,
                modifier = Modifier.padding(top = 12.dp))
        }

        Spacer(Modifier.height(16.dp))
        when (val s = st) {
            is AppUpdate.State.Available, is AppUpdate.State.Failed -> if (rel != null) {
                val mb = if (rel.sizeBytes > 0) " · %.0f MB".format(rel.sizeBytes / 1_048_576.0) else ""
                LimePill("Download update$mb", OpenDashIcons.Download, Modifier.fillMaxWidth(), fill = true) {
                    scope.launch { AppUpdate.download(ctx, rel) }
                }
            }
            is AppUpdate.State.Downloading -> {
                Text("Downloading… ${(s.progress * 100).toInt()}%", color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = AppFont)
                Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                    Box(Modifier.fillMaxWidth(s.progress).fillMaxHeight().clip(CircleShape).background(Lime))
                }
            }
            is AppUpdate.State.Ready -> {
                if (!AppUpdate.canInstall(ctx)) {
                    Text("Allow OpenDash to install apps once, then come back and tap Install.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp,
                        fontFamily = AppFont, modifier = Modifier.padding(bottom = 10.dp))
                    LimePill("Allow installs", OpenDashIcons.ShieldCheck, Modifier.fillMaxWidth(), fill = true) {
                        AppUpdate.openInstallPermission(ctx)
                    }
                    Spacer(Modifier.height(8.dp))
                }
                LimePill("Install", OpenDashIcons.Check, Modifier.fillMaxWidth(), fill = true) { AppUpdate.install(ctx, s.file) }
                Text("If Play Protect warns about an unknown app, choose Install anyway.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp,
                    fontFamily = AppFont, modifier = Modifier.padding(top = 10.dp))
            }
            else -> {}
        }
        Spacer(Modifier.height(10.dp))
    }
}
