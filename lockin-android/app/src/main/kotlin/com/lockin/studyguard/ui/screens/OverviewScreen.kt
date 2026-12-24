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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.LaptopWindows
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.studyguard.data.DailyActivity
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.LockInState
import com.lockin.studyguard.data.SyncMode
import com.lockin.studyguard.ui.LockInTab
import com.lockin.studyguard.ui.PermissionSnapshot
import com.lockin.studyguard.ui.components.BentoCard
import com.lockin.studyguard.ui.components.KpiPastelTile
import com.lockin.studyguard.ui.components.PillBadge
import com.lockin.studyguard.ui.components.StatusDotPill
import com.lockin.studyguard.ui.theme.LocalLockInPalette
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun OverviewScreen(
    state: LockInState,
    nowSec: Long,
    isExpandedTablet: Boolean,
    isCompactPhone: Boolean = false,
    permissions: PermissionSnapshot,
    appLabelFor: (String) -> String,
    onNavigate: (LockInTab) -> Unit,
    onQuickStartAlFocus: (Int) -> Unit,
    onSyncNow: () -> Unit,
    onScanPcs: () -> Unit,
    onPausePaper: () -> Unit,
    onResumePaper: () -> Unit,
    onCancelPaper: () -> Unit,
) {
    if (isExpandedTablet) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(7f),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                ActivePaperBanner(state, nowSec, onNavigate, onPausePaper, onResumePaper, onCancelPaper)
                ActiveFocusSection(state, nowSec, isCompactPhone = false, onNavigate, onQuickStartAlFocus)
                StudyProgressSection(state, nowSec, permissions, onNavigate, onSyncNow, onScanPcs)
            }
            Column(
                modifier = Modifier.weight(5f),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                StudyScheduleSection(state, nowSec, appLabelFor, onNavigate)
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            ActivePaperBanner(state, nowSec, onNavigate, onPausePaper, onResumePaper, onCancelPaper)
            ActiveFocusSection(state, nowSec, isCompactPhone = isCompactPhone, onNavigate, onQuickStartAlFocus)
            StudyProgressSection(state, nowSec, permissions, onNavigate, onSyncNow, onScanPcs)
            StudyScheduleSection(state, nowSec, appLabelFor, onNavigate)
        }
    }
}

/**
 * Shown ONLY when the user has explicitly started a Paper Timer or Flip Paper session.
 * Lets them see live time, Pause/Resume, Open Stats to Finish, or Discard right from Home.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivePaperBanner(
    state: LockInState,
    nowSec: Long,
    onNavigate: (LockInTab) -> Unit,
    onPausePaper: () -> Unit,
    onResumePaper: () -> Unit,
    onCancelPaper: () -> Unit,
) {
    val active = state.activePaperSession ?: return
    val palette = LocalLockInPalette.current
    val remaining = active.remainingSecs(nowSec)
    val isUnflipped = active.unflippedAtEpochSec > 0L

    BentoCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = if (isUnflipped) palette.blush else palette.butter,
        cornerRadius = 24.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.EditNote, contentDescription = null, tint = palette.ink, modifier = Modifier.size(20.dp))
                Text(
                    text = when {
                        active.awaitingInitialFlip -> "Flip Paper Ready — Place Face-Down"
                        isUnflipped -> "Paper Unflipped · Penalty Active"
                        active.paused -> "Paper Timer Paused"
                        else -> "Paper Study Active"
                    },
                    color = palette.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            PillBadge(
                text = LockEngine.formatDuration(remaining),
                backgroundColor = palette.ink,
                textColor = palette.inkInv,
            )
        }

        Spacer(Modifier.height(10.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { onNavigate(LockInTab.ANALYTICS) },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
            ) {
                Text("Open Paper Timer", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = { if (active.paused) onResumePaper() else onPausePaper() },
                shape = CircleShape,
                border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.25f)),
            ) {
                Text(if (active.paused) "Start / Resume" else "Pause", color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onCancelPaper,
                shape = CircleShape,
                border = BorderStroke(1.dp, palette.rose.copy(alpha = 0.5f)),
            ) {
                Text("Stop & Discard", color = palette.rose, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ActiveFocusSection(
    state: LockInState,
    nowSec: Long,
    isCompactPhone: Boolean,
    onNavigate: (LockInTab) -> Unit,
    onQuickStartAlFocus: (Int) -> Unit,
) {
    val palette = LocalLockInPalette.current
    val alRem = LockEngine.effectiveAlFocusRemaining(state, nowSec)
    val appRem = LockEngine.effectiveAppFocusRemaining(state, nowSec)
    val activeCount = (if (alRem > 0L) 1 else 0) + (if (appRem > 0L) 1 else 0)

    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 12.dp),
        ) {
            Text(
                text = "Active focus",
                color = palette.ink,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "($activeCount)",
                color = palette.muted,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        // Card 1: A/L Study Mode — NO card-level jump to Settings! Only clean explicit quick-lock buttons.
        val alHeroCard: @Composable (Modifier) -> Unit = { mod ->
            BentoCard(
                modifier = mod.heightIn(min = 158.dp),
                containerColor = palette.mint,
                cornerRadius = 26.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDotPill(
                        text = if (alRem > 0L) "Active Lock" else if (state.alStudy.enabled) "Ready" else "Paused",
                        dotColor = if (alRem > 0L) palette.emerald else palette.muted,
                    )
                    PillBadge(
                        text = if (alRem > 0L) LockEngine.formatDuration(alRem)
                        else "${state.alStudy.durationMinutes / 60}h ${state.alStudy.durationMinutes % 60}m",
                        backgroundColor = palette.circleBtn,
                    )
                }

                Spacer(Modifier.height(14.dp))

                val sub = when {
                    alRem > 0L && state.windowsSnapshot.alFocusActive && state.windowsSnapshot.alFocusUntil > nowSec ->
                        "Synced · ${state.windowsSnapshot.alFocusSource.ifBlank { state.windowsSnapshot.hostname }}"
                    alRem > 0L -> state.locks.alFocusSource.ifBlank { "A/L Study Session" }
                    else -> "${state.focusBlockedApps.size} blocked apps ready"
                }
                Text(
                    text = sub,
                    color = palette.ink.copy(alpha = 0.68f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "A/L Study Mode",
                    color = palette.ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                )

                Spacer(Modifier.height(14.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30 to "+30m", 60 to "+1h", 120 to "+2h").forEach { (mins, lbl) ->
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.ink)
                                .clickable { onQuickStartAlFocus(mins) }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                        ) {
                            Text(lbl, color = palette.inkInv, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        val totalRules = state.appTriggers.size +
            if (state.windowsSync.syncMode != SyncMode.STANDALONE) state.windowsSnapshot.windowsRules.size else 0

        // Card 2: App Focus Lock — explicit Manage Rules button, no accidental full-card jump
        val appLockHeroCard: @Composable (Modifier) -> Unit = { mod ->
            BentoCard(
                modifier = mod.heightIn(min = 158.dp),
                containerColor = palette.blush,
                cornerRadius = 26.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDotPill(
                        text = if (appRem > 0L) "Blocking Now" else "Idle",
                        dotColor = if (appRem > 0L) palette.rose else palette.muted,
                    )
                    PillBadge(
                        text = if (appRem > 0L) LockEngine.formatDuration(appRem) else "$totalRules rules",
                        backgroundColor = palette.circleBtn,
                    )
                }

                Spacer(Modifier.height(14.dp))

                val sub = when {
                    appRem > 0L && state.windowsSnapshot.appFocusActive ->
                        "Windows · ${state.windowsSnapshot.appFocusSource.ifBlank { "App Rule" }}"
                    appRem > 0L ->
                        "Triggered by ${state.locks.appFocusSource.ifBlank { "Study App" }}"
                    state.appTriggers.isNotEmpty() ->
                        state.appTriggers.take(2).joinToString(", ") { it.triggerLabel }
                    else -> "No study app rules yet"
                }
                Text(
                    text = sub,
                    color = palette.ink.copy(alpha = 0.68f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "App Focus Lock",
                    color = palette.ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                )

                Spacer(Modifier.height(14.dp))

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(palette.circleBtn)
                        .clickable { onNavigate(LockInTab.RULES) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text("Manage Rules", color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (isCompactPhone) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                alHeroCard(Modifier.fillMaxWidth())
                appLockHeroCard(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                alHeroCard(Modifier.weight(1f))
                appLockHeroCard(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StudyProgressSection(
    state: LockInState,
    nowSec: Long,
    permissions: PermissionSnapshot,
    onNavigate: (LockInTab) -> Unit,
    onSyncNow: () -> Unit,
    onScanPcs: () -> Unit,
) {
    val palette = LocalLockInPalette.current
    val todayKey = LockEngine.todayDateKey()
    val todayAct = state.dailyActivity[todayKey] ?: DailyActivity()
    val todaySecs = todayAct.realWorkingSecs(state.deductDistractionTime)
    val daysLeft = LockEngine.daysUntilExam(state.examDate)

    val (weekTotalSecs, streakDays) = remember(state.dailyActivity, state.deductDistractionTime) {
        val today = LocalDate.now()
        var wTotal = 0L
        for (i in 0 until 7) {
            val k = today.minusDays(i.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE)
            val a = state.dailyActivity[k]
            if (a != null) wTotal += a.realWorkingSecs(state.deductDistractionTime)
        }
        var streak = 0
        for (i in 0 until 60) {
            val k = today.minusDays(i.toLong()).format(DateTimeFormatter.ISO_LOCAL_DATE)
            val a = state.dailyActivity[k]
            val s = a?.realWorkingSecs(state.deductDistractionTime) ?: 0L
            if (s >= 600L) streak++
            else if (i > 0) break
        }
        wTotal to streak
    }

    val weekTargetPct = ((weekTotalSecs.toFloat() / (28f * 3600f))).coerceIn(0f, 1f)

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = "Study progress",
            color = palette.ink,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )

        // 3 Clean Display KPI Tiles (no surprise tab jumps when tapping!)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KpiPastelTile(
                title = "Days to A/L",
                value = "$daysLeft",
                backgroundColor = palette.mint,
                modifier = Modifier.weight(1f),
            )
            KpiPastelTile(
                title = "Today",
                value = LockEngine.formatHm(todaySecs),
                backgroundColor = palette.butter,
                modifier = Modifier.weight(1f),
            )
            KpiPastelTile(
                title = "Blocked",
                value = "${todayAct.blockedAttempts}",
                backgroundColor = palette.lavender,
                modifier = Modifier.weight(1f),
            )
        }

        // Weekly Focus Progress Card (purely readable + explicit View Stats button)
        BentoCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = palette.butter,
            cornerRadius = 26.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(palette.circleBtn),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.BarChart, contentDescription = null, tint = palette.ink, modifier = Modifier.size(16.dp))
                    }
                    Column {
                        Text(
                            text = "Weekly Focus · ${streakDays}d streak",
                            color = palette.ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${LockEngine.formatHm(weekTotalSecs)} real work this week",
                            color = palette.ink.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(palette.circleBtn)
                        .clickable { onNavigate(LockInTab.ANALYTICS) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("Stats & Paper", color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(palette.ink.copy(alpha = 0.14f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(weekTargetPct.coerceAtLeast(0.03f))
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(palette.ink),
                )
            }
        }

        // Clean Windows PC Sync & Permissions Status Card (explicit action buttons, NO surprise jumps!)
        BentoCard(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 24.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(if (state.windowsSnapshot.connected) palette.mint else palette.shell),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.windowsSync.syncMode == SyncMode.STANDALONE) Icons.Rounded.TabletAndroid else Icons.Rounded.LaptopWindows,
                            contentDescription = null,
                            tint = palette.ink,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when {
                                state.windowsSync.syncMode == SyncMode.STANDALONE -> "Standalone Mode"
                                state.windowsSnapshot.connected -> "Connected · ${state.windowsSnapshot.hostname}"
                                state.windowsSync.savedHost.isNotBlank() -> "PC Offline (${state.windowsSync.savedHost})"
                                else -> "Windows PC Not Paired"
                            },
                            color = palette.ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when {
                                !permissions.accessibilityEnabled && !permissions.usageStatsGranted ->
                                    "Enable Accessibility in Connect tab to block apps"
                                LockEngine.isMealBreakActive(state, nowSec) ->
                                    "Meal Break active — locks paused"
                                state.windowsSnapshot.connected ->
                                    "${state.windowsSnapshot.windowsRules.size} PC rules synced · Wi-Fi OK"
                                state.windowsSync.syncMode == SyncMode.STANDALONE ->
                                    "Running independently on this device"
                                else ->
                                    "Keep PC & phone on the same Wi-Fi"
                            },
                            color = palette.muted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (state.windowsSync.syncMode != SyncMode.STANDALONE) {
                    if (state.windowsSnapshot.connected) {
                        OutlinedButton(onClick = onSyncNow, shape = CircleShape) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = palette.ink, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Sync", color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = onScanPcs,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                        ) {
                            Text("Find PC", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyScheduleSection(
    state: LockInState,
    nowSec: Long,
    appLabelFor: (String) -> String,
    onNavigate: (LockInTab) -> Unit,
) {
    val palette = LocalLockInPalette.current
    var currentMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDay by remember { mutableStateOf(LocalDate.now()) }

    val selectedKey = selectedDay.format(DateTimeFormatter.ISO_LOCAL_DATE)
    val selectedAct = state.dailyActivity[selectedKey]
    val selectedSummary = if (selectedAct != null && selectedAct.realWorkingSecs(state.deductDistractionTime) > 0L) {
        "${LockEngine.formatHm(selectedAct.realWorkingSecs(state.deductDistractionTime))} · ${selectedAct.blockedAttempts} blocked"
    } else {
        "No tracked study yet"
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = "Study calendar",
            color = palette.ink,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )

        BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${currentMonth.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${currentMonth.year}",
                    color = palette.ink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row {
                    IconButton(onClick = { currentMonth = currentMonth.minusMonths(1) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = "Prev", tint = palette.ink)
                    }
                    IconButton(onClick = { currentMonth = currentMonth.plusMonths(1) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.ChevronRight, contentDescription = "Next", tint = palette.ink)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").forEach { d ->
                    Text(
                        text = d,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        color = palette.muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            val firstOfMonth = currentMonth.atDay(1)
            val startOffset = (firstOfMonth.dayOfWeek.value - 1)
            val gridStart = firstOfMonth.minusDays(startOffset.toLong())
            val today = LocalDate.now()

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (week in 0 until 6) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        for (dow in 0 until 7) {
                            val date = gridStart.plusDays((week * 7 + dow).toLong())
                            val inMonth = date.month == currentMonth.month
                            val isToday = date == today
                            val isSelected = date == selectedDay
                            val dKey = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
                            val act = state.dailyActivity[dKey]
                            val hasStudy = act != null && act.realWorkingSecs(state.deductDistractionTime) >= 300L

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .padding(2.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isToday -> palette.ink
                                            hasStudy && inMonth -> palette.mint
                                            else -> androidx.compose.ui.graphics.Color.Transparent
                                        }
                                    )
                                    .then(
                                        if (isSelected && !isToday) Modifier.border(1.5.dp, palette.ink.copy(alpha = 0.5f), CircleShape)
                                        else Modifier
                                    )
                                    .clickable { selectedDay = date },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${date.dayOfMonth}",
                                    color = when {
                                        isToday -> palette.inkInv
                                        !inMonth -> palette.muted.copy(alpha = 0.35f)
                                        else -> palette.ink
                                    },
                                    fontSize = 12.sp,
                                    fontWeight = if (isToday || hasStudy) FontWeight.Bold else FontWeight.Medium,
                                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = palette.border)
            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(selectedKey, color = palette.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(selectedSummary, color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Watched Today strip (clean display only)
        val todayVids = state.dailyActivity[LockEngine.todayDateKey()]?.videosWatched.orEmpty()
        todayVids.takeLast(2).reversed().forEach { vid ->
            BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 22.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(palette.butter),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = palette.ink)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text("WATCHED TODAY", color = palette.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(vid, color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
