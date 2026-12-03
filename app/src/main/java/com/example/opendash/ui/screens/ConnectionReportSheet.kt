package com.example.opendash.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.opendash.data.ConnectionReports
import com.example.opendash.ui.OpenDashIcons
import com.example.opendash.ui.theme.AppFont

/** "Having trouble connecting?" card: shown after repeated connection failures, or from the
 *  Settings footer. Close, or send a report (phone, versions, failed step, log) to the developer. */
@Composable
fun ConnectionReportHost() {
    val step by ConnectionReports.prompt.collectAsState()
    val s = step ?: return
    val ctx = LocalContext.current

    OSheet({ ConnectionReports.dismiss() }) {
        OSheetHead("Having trouble connecting?", null) { ConnectionReports.dismiss() }
        Text(if (s.isBlank()) "Send a report and the developer gets what's needed to fix it."
            else "Connecting to the dash failed a few times in a row.",
            color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, lineHeight = 20.sp, fontFamily = AppFont,
            modifier = Modifier.padding(top = 10.dp))
        if (s.isNotBlank()) {
            Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp)) {
                Text("Last error", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = AppFont)
                Text(s, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    fontFamily = AppFont, modifier = Modifier.padding(top = 2.dp))
                Text(ConnectionReports.hint(s), color = MaterialTheme.colorScheme.onSurface, fontSize = 13.5.sp,
                    lineHeight = 19.sp, fontFamily = AppFont, modifier = Modifier.padding(top = 8.dp))
            }
        }
        Text("Send copies a report (phone model, Android and app versions, dash firmware, recent app log) " +
            "and opens a short form. Paste it there. Bike identity (VIN, serial) and keys are removed.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = AppFont,
            modifier = Modifier.padding(top = 14.dp))
        Spacer(Modifier.height(16.dp))
        LimePill("Send to developer", OpenDashIcons.Share, Modifier.fillMaxWidth(), fill = true) {
            ConnectionReports.send(ctx)
            ConnectionReports.dismiss()
        }
        Spacer(Modifier.height(8.dp))
    }
}
