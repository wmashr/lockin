package com.lockin.studyguard.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.LaptopWindows
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.lockin.studyguard.ui.components.CircleArrowBadge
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
) {
    if (isExpandedTablet) {
        // True 7:5 Bento Grid matching LockIn Windows Dashboard!
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(7f),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                ActiveFocusSection(state, nowSec, isCompactPhone = false, onNavigate, onQuickStartAlFocus)
                StudyProgressSection(state, nowSec, permissions, onNavigate)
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
            ActiveFocusSection(state, nowSec, isCompactPhone = isCompactPhone, onNavigate, onQuickStartAlFocus)
            StudyProgressSection(state, nowSec, permissions, onNavigate)
            StudyScheduleSection(state, nowSec, appLabelFor, onNavigate)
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
                text = "Active focus today",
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

        val alHeroCard: @Composable (Modifier) -> Unit = { mod ->
            BentoCard(
                modifier = mod.heightIn(min = 166.dp),
                containerColor = palette.mint,
                cornerRadius = 26.dp,
                onClick = { onNavigate(LockInTab.SYNC_SETTINGS) },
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val sub = when {
                            alRem > 0L && state.windowsSnapshot.alFocusActive && state.windowsSnapshot.alFocusUntil > nowSec ->
                                "Synced · ${state.windowsSnapshot.alFocusSource.ifBlank { state.windowsSnapshot.hostname }}"
                            alRem > 0L -> state.locks.alFocusSource.ifBlank { "A/L Study Session" }
                            else -> "${state.focusBlockedApps.size} apps guarded"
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
                    }
                    CircleArrowBadge()
                }

                Spacer(Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(30 to "+30m", 60 to "+1h", 120 to "+2h").forEach { (mins, lbl) ->
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.circleBtn)
                                .clickable { onQuickStartAlFocus(mins) }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(lbl, color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        val totalRules = state.appTriggers.size +
            if (state.windowsSync.syncMode != SyncMode.STANDALONE) state.windowsSnapshot.windowsRules.size else 0

        val appLockHeroCard: @Composable (Modifier) -> Unit = { mod ->
            BentoCard(
                modifier = mod.heightIn(min = 166.dp),
                containerColor = palette.blush,
                cornerRadius = 26.dp,
                onClick = { onNavigate(LockInTab.RULES) },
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

                Spacer(Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val sub = when {
                            appRem > 0L && state.windowsSnapshot.appFocusActive ->
                                "Windows · ${state.windowsSnapshot.appFocusSource.ifBlank { "App Rule" }}"
                            appRem > 0L ->
                                "Triggered by ${state.locks.appFocusSource.ifBlank { "Study App" }}"
                            state.appTriggers.isNotEmpty() ->
                                state.appTriggers.take(2).joinToString(", ") { it.triggerLabel }
                            else -> "Add an app trigger rule"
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
                    }
                    CircleArrowBadge()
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
) {
    val palette = LocalLockInPalette.current
    val todayKey = LockEngine.todayDateKey()
    val todayAct = state.dailyActivity[todayKey] ?: DailyActivity()
    val todaySecs = todayAct.realWorkingSecs(state.deductDistractionTime)
    val daysLeft = LockEngine.daysUntilExam(state.examDate)

    // Compute 7-day total & streak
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

        // 3 Pastel KPI Tiles
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KpiPastelTile(
                title = "Days to A/L",
                value = "${daysLeft}",
                backgroundColor = palette.mint,
                onClick = { onNavigate(LockInTab.ANALYTICS) },
                modifier = Modifier.weight(1f),
            )
            KpiPastelTile(
                title = "Today",
                value = LockEngine.formatHm(todaySecs),
                backgroundColor = palette.butter,
                onClick = { onNavigate(LockInTab.ANALYTICS) },
                modifier = Modifier.weight(1f),
            )
            KpiPastelTile(
                title = "Blocked",
                value = "${todayAct.blockedAttempts}",
                backgroundColor = palette.lavender,
                onClick = { onNavigate(LockInTab.RULES) },
                modifier = Modifier.weight(1f),
            )
        }

        // Wide Butter Card: Weekly Focus Target
        BentoCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = palette.butter,
            cornerRadius = 26.dp,
            onClick = { onNavigate(LockInTab.ANALYTICS) },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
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
                        Text(
                            text = "7-Day Study Streak · ${streakDays}d streak",
                            color = palette.ink.copy(alpha = 0.76f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "${LockEngine.formatHm(weekTotalSecs)} tracked this week · Combined Maths, Physics & ICT",
                        color = palette.ink.copy(alpha = 0.68f),
                        fontSize = 12.sp,
                    )
                    Text(
                        text = "Weekly Focus Target",
                        color = palette.ink,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                CircleArrowBadge()
            }
            Spacer(Modifier.height(14.dp))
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

        // Wide Blush Card: Active Protection & Windows Companion Strip
        val protectionLine = when {
            !permissions.accessibilityEnabled && !permissions.usageStatsGranted ->
                "Tap to enable Accessibility / Usage guard on this tablet"
            LockEngine.isMealBreakActive(state, nowSec) ->
                "Meal Break active (${LockEngine.formatDuration(LockEngine.mealBreakRemainingSecs(state, nowSec))}) — locks paused"
            state.windowsSync.syncMode == SyncMode.STANDALONE ->
                "Standalone Tablet Mode · ${state.appTriggers.size} rules · ${state.focusBlockedApps.size} A/L blocked apps"
            state.windowsSnapshot.connected ->
                "Auto-synced with ${state.windowsSnapshot.hostname} · ${state.windowsSnapshot.windowsRules.size} Windows scripts + ${state.appTriggers.size} tablet rules"
            else ->
                "Guarding locally (${state.appTriggers.size} rules) · Searching Wi-Fi for Windows PC"
        }

        BentoCard(
            modifier = Modifier.fillMaxWidth(),
            containerColor = palette.blush,
            cornerRadius = 26.dp,
            onClick = {
                if (!permissions.accessibilityEnabled) onNavigate(LockInTab.SYNC_SETTINGS)
                else onNavigate(LockInTab.RULES)
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(palette.circleBtn),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, tint = palette.ink, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            text = "Active Protection",
                            color = palette.ink.copy(alpha = 0.76f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = protectionLine,
                        color = palette.ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                CircleArrowBadge()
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
            text = "Study schedule",
            color = palette.ink,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )

        // Interactive Monthly Calendar Card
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
            val startOffset = (firstOfMonth.dayOfWeek.value - 1) // MON=0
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

        // Active Rules Feed (Tablet rules + Synced Windows rules!)
        state.appTriggers.take(3).forEach { rule ->
            val activeRem = (rule.activeUntil - nowSec).coerceAtLeast(0L)
            BentoCard(
                modifier = Modifier.fillMaxWidth(),
                containerColor = palette.mint,
                cornerRadius = 22.dp,
                onClick = { onNavigate(LockInTab.RULES) },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(palette.circleBtn),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.TabletAndroid, contentDescription = null, tint = palette.ink, modifier = Modifier.size(18.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = rule.triggerLabel,
                                color = palette.ink,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (activeRem > 0L) {
                                PillBadge(
                                    text = LockEngine.formatDuration(activeRem),
                                    backgroundColor = palette.ink,
                                    textColor = palette.inkInv,
                                )
                            }
                        }
                        val blockedSummary = if (rule.blockedApps.isNotEmpty()) {
                            rule.blockedApps.joinToString(", ") { appLabelFor(it) }
                        } else {
                            "All A/L blocked apps"
                        }
                        Text(
                            text = "Blocks: $blockedSummary",
                            color = palette.ink.copy(alpha = 0.68f),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (state.windowsSync.syncMode != SyncMode.STANDALONE && state.windowsSnapshot.windowsRules.isNotEmpty()) {
            state.windowsSnapshot.windowsRules.take(2).forEach { wRule ->
                val rem = (wRule.activeUntil - nowSec).coerceAtLeast(0L)
                BentoCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = palette.lavender,
                    cornerRadius = 22.dp,
                    onClick = { onNavigate(LockInTab.RULES) },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(palette.circleBtn),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.LaptopWindows, contentDescription = null, tint = palette.ink, modifier = Modifier.size(18.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = wRule.processName,
                                    color = palette.ink,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                PillBadge(
                                    text = if (rem > 0L) LockEngine.formatDuration(rem) else "Windows",
                                    backgroundColor = if (rem > 0L) palette.ink else palette.circleBtn,
                                    textColor = if (rem > 0L) palette.inkInv else palette.ink,
                                )
                            }
                            Text(
                                text = "Synced script · Blocks: ${wRule.blockedApps.joinToString(", ").ifBlank { "Global A/L apps" }}",
                                color = palette.ink.copy(alpha = 0.68f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (state.appTriggers.isEmpty() && state.windowsSnapshot.windowsRules.isEmpty()) {
            BentoCard(
                modifier = Modifier.fillMaxWidth(),
                containerColor = palette.mint,
                cornerRadius = 22.dp,
                onClick = { onNavigate(LockInTab.RULES) },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(palette.circleBtn),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = palette.ink)
                    }
                    Column {
                        Text("Add your first app rule", color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Pick a study app to auto-lock distracting apps on this tablet.", color = palette.ink.copy(alpha = 0.68f), fontSize = 12.sp)
                    }
                }
            }
        }

        // Watched Today videos strip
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
