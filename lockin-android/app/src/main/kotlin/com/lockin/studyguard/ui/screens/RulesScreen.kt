package com.lockin.studyguard.ui.screens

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LaptopWindows
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.studyguard.data.ALL_OTHER_APPS_TOKEN
import com.lockin.studyguard.data.InstalledAppInfo
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.LockInState
import com.lockin.studyguard.data.SyncMode
import com.lockin.studyguard.ui.components.AppPickerDialog
import com.lockin.studyguard.ui.components.BentoCard
import com.lockin.studyguard.ui.components.PillBadge
import com.lockin.studyguard.ui.theme.LocalLockInPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RulesScreen(
    state: LockInState,
    nowSec: Long,
    isExpandedTablet: Boolean,
    installedApps: List<InstalledAppInfo>,
    appLabelFor: (String) -> String,
    onRefreshApps: () -> Unit,
    onSaveRule: (String, String, Int, List<String>, Boolean) -> Unit,
    onRemoveRule: (String) -> Unit,
    onAddFocusBlockedApp: (String) -> Unit,
    onRequestRemoveFocusApp: (String) -> Unit,
    onCancelRemoveFocusApp: (String) -> Unit,
    onConfirmRemoveFocusApp: (String) -> Unit,
    onAddStrictApp: (String, String, Int) -> Unit,
    onRemoveStrictApp: (String) -> Unit,
    onMapWindowsRuleApp: (String, List<String>) -> Unit,
) {
    val palette = LocalLockInPalette.current

    // Draft rule state
    var draftTriggerPkg by remember { mutableStateOf("") }
    var draftTriggerLabel by remember { mutableStateOf("") }
    var draftBlockedApps by remember { mutableStateOf<List<String>>(emptyList()) }
    var draftIncludeGlobal by remember { mutableStateOf(true) }
    var draftHours by remember { mutableStateOf("0") }
    var draftMins by remember { mutableStateOf("45") }

    // Dialog triggers
    var showTriggerPicker by remember { mutableStateOf(false) }
    var showRuleBlockedPicker by remember { mutableStateOf(false) }
    var showAlBlockedPicker by remember { mutableStateOf(false) }
    var showStrictPicker by remember { mutableStateOf(false) }
    var strictSelectedHours by remember { mutableIntStateOf(72) }
    var mappingWinRuleTarget by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {

        // ============================================================
        // CARD 1: App-Specific Lock Rule Builder ("If focused on X -> block Y")
        // ============================================================
        BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("App-Specific Lock Rule", color = palette.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "When a chosen study app opens on this tablet, automatically block selected apps while it runs & for a cooldown after closing.",
                        color = palette.muted,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.width(10.dp))
                OutlinedButton(
                    onClick = onRefreshApps,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, palette.border),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.ink)
                    Spacer(Modifier.width(6.dp))
                    Text("Apps (${installedApps.size})", color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(16.dp))

            // 2-Column Picker Row on Tablet
            if (isExpandedTablet) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    PickerTriggerBox(
                        label = "1. Trigger Study App (When this opens)",
                        valueText = draftTriggerLabel.ifBlank { "Tap to search installed study apps..." },
                        isPlaceholder = draftTriggerLabel.isBlank(),
                        onClick = { showTriggerPicker = true },
                        modifier = Modifier.weight(1f),
                    )
                    PickerTriggerBox(
                        label = "2. Apps to Block (Can pick multiple or All Other)",
                        valueText = if (draftBlockedApps.isEmpty()) "Tap to pick distracting apps to block..."
                        else "${draftBlockedApps.size} target(s) selected",
                        isPlaceholder = draftBlockedApps.isEmpty(),
                        onClick = { showRuleBlockedPicker = true },
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PickerTriggerBox(
                        label = "1. Trigger Study App (When this opens)",
                        valueText = draftTriggerLabel.ifBlank { "Tap to search installed study apps..." },
                        isPlaceholder = draftTriggerLabel.isBlank(),
                        onClick = { showTriggerPicker = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PickerTriggerBox(
                        label = "2. Apps to Block",
                        valueText = if (draftBlockedApps.isEmpty()) "Tap to pick distracting apps to block..."
                        else "${draftBlockedApps.size} target(s) selected",
                        isPlaceholder = draftBlockedApps.isEmpty(),
                        onClick = { showRuleBlockedPicker = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (draftBlockedApps.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    draftBlockedApps.forEach { target ->
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.blush)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(appLabelFor(target), color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Remove",
                                tint = palette.ink.copy(alpha = 0.7f),
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { draftBlockedApps = draftBlockedApps - target },
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Duration + Global Toggle + Save Row
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.shell)
                        .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("After close:", color = palette.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = draftHours,
                        onValueChange = { draftHours = it.filter { c -> c.isDigit() }.take(2) },
                        modifier = Modifier.width(56.dp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = palette.card,
                            unfocusedContainerColor = palette.card,
                            focusedTextColor = palette.ink,
                            unfocusedTextColor = palette.ink,
                        ),
                    )
                    Text("h", color = palette.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = draftMins,
                        onValueChange = { draftMins = it.filter { c -> c.isDigit() }.take(2) },
                        modifier = Modifier.width(56.dp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = palette.card,
                            unfocusedContainerColor = palette.card,
                            focusedTextColor = palette.ink,
                            unfocusedTextColor = palette.ink,
                        ),
                    )
                    Text("m", color = palette.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { draftIncludeGlobal = !draftIncludeGlobal },
                ) {
                    Checkbox(checked = draftIncludeGlobal, onCheckedChange = { draftIncludeGlobal = it })
                    Text("Also include A/L Blocked Apps", color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }

                Button(
                    onClick = {
                        val totalMins = ((draftHours.toIntOrNull() ?: 0) * 60 + (draftMins.toIntOrNull() ?: 45)).coerceAtLeast(1)
                        onSaveRule(draftTriggerPkg, draftTriggerLabel, totalMins, draftBlockedApps, draftIncludeGlobal)
                        draftTriggerPkg = ""
                        draftTriggerLabel = ""
                        draftBlockedApps = emptyList()
                    },
                    enabled = draftTriggerPkg.isNotBlank(),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.ink,
                        contentColor = palette.inkInv,
                    ),
                ) {
                    Text("Save Rule", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(16.dp))

            // Saved Tablet Rules List
            if (state.appTriggers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.shell)
                        .padding(14.dp),
                ) {
                    Text(
                        "No tablet rules yet. Example: When Samsung Notes or PDF Reader opens → block Instagram, TikTok & Games for 45m after close.",
                        color = palette.muted,
                        fontSize = 12.sp,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    state.appTriggers.forEach { rule ->
                        val activeRem = (rule.activeUntil - nowSec).coerceAtLeast(0L)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .background(palette.shell)
                                .border(1.dp, palette.border, RoundedCornerShape(20.dp))
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(rule.triggerLabel, color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    PillBadge(
                                        text = "${rule.durationMinutes / 60}h ${rule.durationMinutes % 60}m",
                                        backgroundColor = palette.card,
                                        textColor = palette.muted,
                                    )
                                    PillBadge(
                                        text = if (activeRem > 0L) "ACTIVE ${LockEngine.formatDuration(activeRem)}" else "IDLE",
                                        backgroundColor = if (activeRem > 0L) palette.blush else palette.mint,
                                        textColor = palette.ink,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                val targets = if (rule.blockedApps.isNotEmpty()) {
                                    rule.blockedApps.joinToString(", ") { appLabelFor(it) }
                                } else {
                                    "All A/L blocked apps"
                                }
                                Text("Blocks: $targets", color = palette.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(10.dp))
                            OutlinedButton(
                                onClick = { onRemoveRule(rule.triggerApp) },
                                enabled = activeRem == 0L,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, palette.rose.copy(alpha = 0.55f)),
                            ) {
                                Text("Remove", color = palette.rose, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // ============================================================
        // CARD 2: Synced Windows Scripts / Rules (Cross-Device!)
        // ============================================================
        if (state.windowsSync.syncMode != SyncMode.STANDALONE) {
            BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(palette.lavender),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.LaptopWindows, contentDescription = null, tint = palette.ink, modifier = Modifier.size(18.dp))
                        }
                        Column {
                            Text("Synced Windows Focus Rules", color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (state.windowsSnapshot.connected)
                                    "Live from ${state.windowsSnapshot.hostname} — when these trigger on PC, matching apps lock on this tablet."
                                else
                                    "Connect to LockIn Windows on Wi-Fi to mirror PC scripts automatically.",
                                color = palette.muted,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    PillBadge(
                        text = if (state.windowsSnapshot.connected) "LIVE" else "OFFLINE",
                        backgroundColor = if (state.windowsSnapshot.connected) palette.mint else palette.shell,
                        textColor = palette.ink,
                    )
                }

                Spacer(Modifier.height(14.dp))

                if (state.windowsSnapshot.windowsRules.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.shell)
                            .padding(14.dp),
                    ) {
                        Text(
                            "No Windows rules synced yet. Any App-Specific Lock Rules created in LockIn Windows appear here automatically.",
                            color = palette.muted,
                            fontSize = 12.sp,
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.windowsSnapshot.windowsRules.forEach { wRule ->
                            val rem = (wRule.activeUntil - nowSec).coerceAtLeast(0L)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(palette.shell)
                                    .border(1.dp, palette.border, RoundedCornerShape(20.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(wRule.processName, color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        PillBadge(
                                            text = if (rem > 0L) "ACTIVE ${LockEngine.formatDuration(rem)}" else "IDLE",
                                            backgroundColor = if (rem > 0L) palette.blush else palette.mint,
                                        )
                                    }
                                    Text("${wRule.durationMinutes}m cooldown", color = palette.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }

                                val appsToShow = wRule.blockedApps.ifEmpty { listOf("Global A/L Blocked Apps") }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    appsToShow.forEach { winApp ->
                                        val customMapped = state.windowsSync.customWinAppMap[winApp.trim().lowercase()]
                                        val badgeLabel = if (!customMapped.isNullOrEmpty()) {
                                            "$winApp → ${customMapped.joinToString { appLabelFor(it) }}"
                                        } else {
                                            "$winApp (auto-match)"
                                        }
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(palette.card)
                                                .border(1.dp, palette.border, CircleShape)
                                                .clickable {
                                                    if (winApp != "Global A/L Blocked Apps") {
                                                        mappingWinRuleTarget = winApp
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(Icons.Rounded.Link, contentDescription = null, tint = palette.muted, modifier = Modifier.size(13.dp))
                                            Text(badgeLabel, color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ============================================================
        // 2-COLUMN GRID ON TABLET: A/L Session Blocked Apps (5m cooldown!) + Strict Multi-Day Blocker
        // ============================================================
        val alBlockedCard: @Composable (Modifier) -> Unit = { mod ->
            BentoCard(modifier = mod, cornerRadius = 28.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("A/L Session Blocked Apps", color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text("Locked during A/L Study Mode & synced focus. 5-minute cooldown to remove.", color = palette.muted, fontSize = 12.sp)
                    }
                    Button(
                        onClick = { showAlBlockedPicker = true },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (state.focusBlockedApps.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.shell)
                            .padding(14.dp),
                    ) {
                        Text("No blocked apps added yet. Add Instagram, TikTok, Games, YouTube, etc.", color = palette.muted, fontSize = 12.sp)
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.focusBlockedApps.forEach { pkg ->
                            val unlockAt = state.pendingAppRemovals[pkg]
                            val rem = if (unlockAt != null) (unlockAt - nowSec).coerceAtLeast(0L) else 0L
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(palette.shell)
                                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(appLabelFor(pkg), color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                    if (unlockAt != null && rem > 0L) {
                                        Text(
                                            "Unlocks in ${LockEngine.formatDuration(rem)}",
                                            color = palette.amber,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    when {
                                        unlockAt == null -> {
                                            OutlinedButton(
                                                onClick = { onRequestRemoveFocusApp(pkg) },
                                                shape = CircleShape,
                                                border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.65f)),
                                            ) {
                                                Text("Remove (5m)", color = palette.amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        rem > 0L -> {
                                            OutlinedButton(
                                                onClick = { onCancelRemoveFocusApp(pkg) },
                                                shape = CircleShape,
                                                border = BorderStroke(1.dp, palette.border),
                                            ) {
                                                Text("Cancel", color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        else -> {
                                            Button(
                                                onClick = { onConfirmRemoveFocusApp(pkg) },
                                                shape = CircleShape,
                                                colors = ButtonDefaults.buttonColors(containerColor = palette.rose, contentColor = androidx.compose.ui.graphics.Color.White),
                                            ) {
                                                Text("Confirm", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = { onCancelRemoveFocusApp(pkg) },
                                                shape = CircleShape,
                                            ) {
                                                Text("Cancel", color = palette.ink, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val strictCard: @Composable (Modifier) -> Unit = { mod ->
            BentoCard(modifier = mod, cornerRadius = 28.dp) {
                Text("Strict Multi-Day App Blocker", color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Always locked. Cannot be removed until the multi-day countdown finishes.", color = palette.muted, fontSize = 12.sp)

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(24 to "1 Day", 72 to "3 Days", 168 to "7 Days").forEach { (hrs, lbl) ->
                        val selected = strictSelectedHours == hrs
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (selected) palette.ink else palette.shell)
                                .border(1.dp, palette.border, CircleShape)
                                .clickable { strictSelectedHours = hrs }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = lbl,
                                color = if (selected) palette.inkInv else palette.ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { showStrictPicker = true },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                    ) {
                        Text("Lock App", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (state.strictBlockedApps.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.shell)
                            .padding(14.dp),
                    ) {
                        Text("No strict multi-day locked apps yet.", color = palette.muted, fontSize = 12.sp)
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.strictBlockedApps.forEach { item ->
                            val rem = (item.lockedUntil - nowSec).coerceAtLeast(0L)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(palette.shell)
                                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(item.label, color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        PillBadge(
                                            text = if (rem > 0L) "LOCKED" else "OPEN",
                                            backgroundColor = if (rem > 0L) palette.blush else palette.mint,
                                        )
                                    }
                                    Text(
                                        text = if (rem > 0L) "Unlocks in ${LockEngine.formatDuration(rem)}" else "Expired — can remove",
                                        color = palette.muted,
                                        fontSize = 11.sp,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onRemoveStrictApp(item.packageName) },
                                    enabled = rem == 0L,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, palette.rose.copy(alpha = 0.55f)),
                                ) {
                                    Text("Remove", color = palette.rose, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isExpandedTablet) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                alBlockedCard(Modifier.weight(1f))
                strictCard(Modifier.weight(1f))
            }
        } else {
            alBlockedCard(Modifier.fillMaxWidth())
            strictCard(Modifier.fillMaxWidth())
        }
    }

    // ---- App Picker Dialogs ----
    if (showTriggerPicker) {
        AppPickerDialog(
            title = "Select Trigger Study App",
            subtitle = "Opening this app automatically activates your focus lock.",
            apps = installedApps,
            multiSelect = false,
            initialSelected = setOf(draftTriggerPkg),
            onDismiss = { showTriggerPicker = false },
            onConfirm = { chosen, _ ->
                chosen.firstOrNull()?.let {
                    draftTriggerPkg = it.packageName
                    draftTriggerLabel = it.label
                }
                showTriggerPicker = false
            },
        )
    }

    if (showRuleBlockedPicker) {
        AppPickerDialog(
            title = "Select Apps to Block",
            subtitle = "Choose distracting apps (or All Other Apps) to lock when the study app runs.",
            apps = installedApps.filterNot { it.packageName == draftTriggerPkg },
            multiSelect = true,
            includeAllOtherAppsOption = true,
            initialSelected = draftBlockedApps.toSet(),
            onDismiss = { showRuleBlockedPicker = false },
            onConfirm = { chosen, allOther ->
                val list = mutableListOf<String>()
                if (allOther) list.add(ALL_OTHER_APPS_TOKEN)
                list.addAll(chosen.map { it.packageName })
                draftBlockedApps = list.distinct()
                showRuleBlockedPicker = false
            },
        )
    }

    if (showAlBlockedPicker) {
        AppPickerDialog(
            title = "Add A/L Session Blocked Apps",
            subtitle = "Locked during A/L Study Mode & synced Windows locks (5m cooldown to remove).",
            apps = installedApps,
            multiSelect = true,
            initialSelected = state.focusBlockedApps.toSet(),
            onDismiss = { showAlBlockedPicker = false },
            onConfirm = { chosen, _ ->
                chosen.forEach { onAddFocusBlockedApp(it.packageName) }
                showAlBlockedPicker = false
            },
        )
    }

    if (showStrictPicker) {
        AppPickerDialog(
            title = "Lock App for ${strictSelectedHours / 24} Day(s)",
            subtitle = "Cannot be removed until the countdown ends.",
            apps = installedApps,
            multiSelect = false,
            onDismiss = { showStrictPicker = false },
            onConfirm = { chosen, _ ->
                chosen.firstOrNull()?.let { onAddStrictApp(it.packageName, it.label, strictSelectedHours) }
                showStrictPicker = false
            },
        )
    }

    mappingWinRuleTarget?.let { winTarget ->
        val existing = state.windowsSync.customWinAppMap[winTarget.trim().lowercase()].orEmpty().toSet()
        AppPickerDialog(
            title = "Map \"$winTarget\" to Tablet Apps",
            subtitle = "When Windows blocks \"$winTarget\", lock these selected Android apps.",
            apps = installedApps,
            multiSelect = true,
            initialSelected = existing,
            onDismiss = { mappingWinRuleTarget = null },
            onConfirm = { chosen, _ ->
                onMapWindowsRuleApp(winTarget, chosen.map { it.packageName })
                mappingWinRuleTarget = null
            },
        )
    }
}

@Composable
private fun PickerTriggerBox(
    label: String,
    valueText: String,
    isPlaceholder: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLockInPalette.current
    Column(modifier = modifier) {
        Text(label, color = palette.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(palette.shell)
                .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.muted, modifier = Modifier.size(18.dp))
            Text(
                text = valueText,
                color = if (isPlaceholder) palette.muted else palette.ink,
                fontSize = 13.sp,
                fontWeight = if (isPlaceholder) FontWeight.Normal else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
