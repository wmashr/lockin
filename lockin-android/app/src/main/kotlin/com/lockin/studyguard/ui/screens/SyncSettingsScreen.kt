package com.lockin.studyguard.ui.screens

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.LaptopWindows
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.studyguard.blocker.PermissionsHelper
import com.lockin.studyguard.data.AlStudyConfig
import com.lockin.studyguard.data.DiscoveredWindowsPc
import com.lockin.studyguard.data.LockInState
import com.lockin.studyguard.data.SyncMode
import com.lockin.studyguard.ui.PermissionSnapshot
import com.lockin.studyguard.ui.components.BentoCard
import com.lockin.studyguard.ui.components.PillBadge
import com.lockin.studyguard.ui.components.StatusDotPill
import com.lockin.studyguard.ui.theme.LocalLockInPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncSettingsScreen(
    context: Context,
    state: LockInState,
    isExpandedTablet: Boolean,
    permissions: PermissionSnapshot,
    discoveredPcs: List<DiscoveredWindowsPc>,
    scanningPcs: Boolean,
    onSetSyncMode: (SyncMode) -> Unit,
    onScanPcs: () -> Unit,
    onConnectHost: (String) -> Unit,
    onSyncNow: () -> Unit,
    onUpdateSyncToggle: (Boolean?, Boolean?, Boolean?, Boolean?) -> Unit,
    onSaveAlConfig: (AlStudyConfig) -> Unit,
    onSaveQuotes: (String) -> Unit,
    onToggleDarkMode: () -> Unit,
) {
    val palette = LocalLockInPalette.current

    var manualIp by remember(state.windowsSync.savedHost) {
        mutableStateOf(
            if (state.windowsSync.savedHost.isNotBlank()) "${state.windowsSync.savedHost}:${state.windowsSync.savedPort}"
            else ""
        )
    }

    var alEnabled by remember(state.alStudy.enabled) { mutableStateOf(state.alStudy.enabled) }
    var blockShorts by remember(state.alStudy.blockShorts) { mutableStateOf(state.alStudy.blockShorts) }
    var detectYtAl by remember(state.alStudy.detectYoutubeAlVideos) { mutableStateOf(state.alStudy.detectYoutubeAlVideos) }
    var alDurationStr by remember(state.alStudy.durationMinutes) { mutableStateOf(state.alStudy.durationMinutes.toString()) }
    var geminiKey by remember(state.alStudy.geminiApiKey) { mutableStateOf(state.alStudy.geminiApiKey) }
    var quotesDraft by remember(state.customQuotes) { mutableStateOf(state.customQuotes.joinToString("\n")) }

    val windowsSyncCard: @Composable (Modifier) -> Unit = { mod ->
        BentoCard(modifier = mod, cornerRadius = 28.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(palette.mint),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (state.windowsSync.syncMode == SyncMode.STANDALONE) Icons.Rounded.TabletAndroid
                            else Icons.Rounded.LaptopWindows,
                            contentDescription = null,
                            tint = palette.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text("Windows Companion & Auto-Connect", color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Auto-connect over local Wi-Fi to mirror Windows LockIn scripts, or run standalone.",
                            color = palette.muted,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Simple 3-Step Visual Guide: How Windows <-> Phone/Tablet Connection Works
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.mint.copy(alpha = 0.55f))
                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text("How Connection Works (3 Simple Steps)", color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                Text("1. Connect your Windows PC and Phone/Tablet to the same Wi-Fi (or hotspot).", color = palette.ink.copy(alpha = 0.82f), fontSize = 11.sp)
                Text("2. Tap \"Auto-Find PC\" below — or enter the IP shown in Windows LockIn → Settings.", color = palette.ink.copy(alpha = 0.82f), fontSize = 11.sp)
                Text("3. Once green, Windows locks & rules automatically guard this device, and your Line Graph, Paper Work & Meal Breaks sync both ways.", color = palette.ink.copy(alpha = 0.82f), fontSize = 11.sp)
            }

            Spacer(Modifier.height(14.dp))

            // Mode Selector Pills: Mirror Windows / Bidirectional / Standalone Tablet
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(
                    Triple(SyncMode.MIRROR_WINDOWS, "Mirror Windows", "PC rules lock this tablet"),
                    Triple(SyncMode.BIDIRECTIONAL, "Two-Way Sync", "PC ↔ Tablet lock together"),
                    Triple(SyncMode.STANDALONE, "Standalone Tablet", "100% independent mode"),
                ).forEach { (mode, title, desc) ->
                    val selected = state.windowsSync.syncMode == mode
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (selected) palette.ink else palette.shell)
                            .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                            .clickable { onSetSyncMode(mode) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = title,
                            color = if (selected) palette.inkInv else palette.ink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = desc,
                            color = if (selected) palette.inkInv.copy(alpha = 0.72f) else palette.muted,
                            fontSize = 10.sp,
                        )
                    }
                }
            }

            if (state.windowsSync.syncMode != SyncMode.STANDALONE) {
                Spacer(Modifier.height(14.dp))

                // Connection status bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (state.windowsSnapshot.connected) palette.mint else palette.shell)
                        .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusDotPill(
                            text = if (state.windowsSnapshot.connected)
                                "Connected · ${state.windowsSnapshot.hostname}"
                            else if (state.windowsSync.savedHost.isNotBlank())
                                "Waiting for ${state.windowsSync.savedHostname.ifBlank { state.windowsSync.savedHost }}"
                            else "Not paired yet",
                            dotColor = if (state.windowsSnapshot.connected) palette.emerald else palette.amber,
                            backgroundColor = palette.card,
                        )
                        if (state.windowsSync.savedHost.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "LAN Endpoint: http://${state.windowsSync.savedHost}:${state.windowsSync.savedPort}",
                                color = palette.ink.copy(alpha = 0.7f),
                                fontSize = 11.sp,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = onSyncNow, shape = CircleShape) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.ink)
                            Spacer(Modifier.width(4.dp))
                            Text("Sync", color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = onScanPcs,
                            enabled = !scanningPcs,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (scanningPcs) "Scanning..." else "Auto-Find PC", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Discovered Windows PCs on Wi-Fi
                if (discoveredPcs.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Discovered LockIn Windows PCs:", color = palette.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        discoveredPcs.forEach { pc ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(palette.shell)
                                    .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                                    .clickable { onConnectHost("${pc.ip}:${pc.port}") }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(pc.hostname, color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text("${pc.ip}:${pc.port} · v${pc.version}", color = palette.muted, fontSize = 11.sp)
                                }
                                PillBadge(
                                    text = if (pc.ip == state.windowsSync.savedHost && state.windowsSnapshot.connected) "Connected" else "Tap to Connect",
                                    backgroundColor = palette.mint,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // Manual IP Fallback
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = manualIp,
                        onValueChange = { manualIp = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Manual PC IP (e.g. 192.168.1.12:47831)", fontSize = 12.sp, color = palette.muted) },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = palette.shell,
                            unfocusedContainerColor = palette.shell,
                            focusedTextColor = palette.ink,
                            unfocusedTextColor = palette.ink,
                        ),
                    )
                    Button(
                        onClick = { onConnectHost(manualIp) },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                    ) {
                        Text("Connect", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Sync toggles
                SyncSwitchRow(
                    title = "Auto-Connect on Wi-Fi",
                    subtitle = "Automatically rediscover & reconnect to Windows PC on LAN",
                    checked = state.windowsSync.autoConnect,
                    onCheckedChange = { onUpdateSyncToggle(it, null, null, null) },
                )
                SyncSwitchRow(
                    title = "Enforce Windows Focus Scripts",
                    subtitle = "When a rule triggers on Windows, block matching apps on this tablet",
                    checked = state.windowsSync.enforceWindowsRules,
                    onCheckedChange = { onUpdateSyncToggle(null, it, null, null) },
                )
                SyncSwitchRow(
                    title = "Sync 20-Minute Meal Breaks",
                    subtitle = "Pausing for a meal break on either device unlocks both",
                    checked = state.windowsSync.syncMealBreaks,
                    onCheckedChange = { onUpdateSyncToggle(null, null, it, null) },
                )
                SyncSwitchRow(
                    title = "Sync Exam Date & Focus Quotes",
                    subtitle = "Pull your A/L date & custom motivation quotes from Windows",
                    checked = state.windowsSync.syncQuotesAndExamDate,
                    onCheckedChange = { onUpdateSyncToggle(null, null, null, it) },
                )
            }
        }
    }

    val permissionsCard: @Composable (Modifier) -> Unit = { mod ->
        BentoCard(modifier = mod, cornerRadius = 28.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.blush),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = palette.ink, modifier = Modifier.size(20.dp))
                }
                Column {
                    Text("Tablet Blocking Engine & Reboot Guard", color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("Grant these once so blocking is instant and survives restarts.", color = palette.muted, fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PermissionRow(
                    title = "Accessibility Service (Recommended)",
                    desc = "Instant app blocking, Study App auto-trigger & YouTube A/L detection.",
                    granted = permissions.accessibilityEnabled,
                    onGrant = { PermissionsHelper.openAccessibilitySettings(context) },
                )
                PermissionRow(
                    title = "Usage Access (Fallback & Timer Anchor)",
                    desc = "Keeps post-close study timers accurate & monitors foreground apps.",
                    granted = permissions.usageStatsGranted,
                    onGrant = { PermissionsHelper.openUsageAccessSettings(context) },
                )
                PermissionRow(
                    title = "Display Over Other Apps",
                    desc = "Allows LockIn shield overlay to appear reliably over blocked apps.",
                    granted = permissions.overlayGranted,
                    onGrant = { PermissionsHelper.openOverlaySettings(context) },
                )
                PermissionRow(
                    title = "Unrestricted Battery (Reboot-Safe)",
                    desc = "Prevents Android from pausing LockIn or Wi-Fi sync in the background.",
                    granted = permissions.batteryIgnored,
                    onGrant = { PermissionsHelper.openBatteryOptimizationSettings(context) },
                )
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (isExpandedTablet) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                windowsSyncCard(Modifier.weight(1f))
                permissionsCard(Modifier.weight(1f))
            }
        } else {
            windowsSyncCard(Modifier.fillMaxWidth())
            permissionsCard(Modifier.fillMaxWidth())
        }

        // A/L Study Mode & Gemini Settings
        BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("A/L Study Mode & Theme", color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("Combined Maths, Physics & ICT smart YouTube filter & Gemini coach.", color = palette.muted, fontSize = 12.sp)
                }
                OutlinedButton(onClick = onToggleDarkMode, shape = CircleShape) {
                    Text(
                        if (state.darkMode) "Theme: Dark" else "Theme: Light",
                        color = palette.ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            SyncSwitchRow(
                title = "Enable A/L Study Mode",
                subtitle = "Lock distracting apps when watching A/L study videos or in Focus Mode",
                checked = alEnabled,
                onCheckedChange = { alEnabled = it },
            )
            SyncSwitchRow(
                title = "Block YouTube Shorts during A/L Lock",
                subtitle = "Automatically backs out of YouTube Shorts when A/L Study Lock is active",
                checked = blockShorts,
                onCheckedChange = { blockShorts = it },
            )
            SyncSwitchRow(
                title = "Auto-Detect A/L Videos on YouTube App",
                subtitle = "Starts A/L focus lock automatically when watching Combined Maths, Physics, or ICT",
                checked = detectYtAl,
                onCheckedChange = { detectYtAl = it },
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = alDurationStr,
                    onValueChange = { alDurationStr = it.filter { c -> c.isDigit() }.take(3) },
                    modifier = Modifier.width(130.dp),
                    label = { Text("A/L Lock (mins)", fontSize = 11.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                )
                OutlinedTextField(
                    value = geminiKey,
                    onValueChange = { geminiKey = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Optional Gemini API Key (for AI Review)", fontSize = 11.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                )
                Button(
                    onClick = {
                        onSaveAlConfig(
                            state.alStudy.copy(
                                enabled = alEnabled,
                                blockShorts = blockShorts,
                                detectYoutubeAlVideos = detectYtAl,
                                durationMinutes = (alDurationStr.toIntOrNull() ?: 120).coerceIn(5, 1440),
                                geminiApiKey = geminiKey.trim(),
                            )
                        )
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                ) {
                    Text("Save", fontWeight = FontWeight.Bold)
                }
            }
        }

        // Custom Motivation Quotes
        BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Custom Motivation Quotes", color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("Shown inside the LockIn blur shield when you try to open a blocked app. One quote per line.", color = palette.muted, fontSize = 12.sp)
                }
                PillBadge(text = "${state.customQuotes.size} saved", backgroundColor = palette.shell, textColor = palette.muted)
            }

            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = quotesDraft,
                onValueChange = { quotesDraft = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(130.dp),
                shape = RoundedCornerShape(18.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = palette.shell,
                    unfocusedContainerColor = palette.shell,
                    focusedTextColor = palette.ink,
                    unfocusedTextColor = palette.ink,
                ),
            )

            Spacer(Modifier.height(10.dp))

            Button(
                onClick = { onSaveQuotes(quotesDraft) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
            ) {
                Text("Save Quotes", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SyncSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val palette = LocalLockInPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = palette.muted, fontSize = 11.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PermissionRow(
    title: String,
    desc: String,
    granted: Boolean,
    onGrant: () -> Unit,
) {
    val palette = LocalLockInPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (granted) palette.mint.copy(alpha = 0.55f) else palette.shell)
            .border(1.dp, palette.border, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                contentDescription = null,
                tint = if (granted) palette.emerald else palette.amber,
                modifier = Modifier.size(20.dp),
            )
            Column {
                Text(title, color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(desc, color = palette.muted, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        if (granted) {
            PillBadge(text = "Enabled", backgroundColor = palette.card, textColor = palette.emerald)
        } else {
            Button(
                onClick = onGrant,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
            ) {
                Text("Enable", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
