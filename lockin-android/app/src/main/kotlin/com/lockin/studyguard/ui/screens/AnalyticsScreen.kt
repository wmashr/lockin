package com.lockin.studyguard.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.lockin.studyguard.data.DailyActivity
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.LockInState
import com.lockin.studyguard.data.PaperModesConfig
import com.lockin.studyguard.ui.components.BentoCard
import com.lockin.studyguard.ui.components.PillBadge
import com.lockin.studyguard.ui.theme.LocalLockInPalette
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private data class DayChartPoint(
    val dateKey: String,
    val dayLabel: String,
    val totalSecs: Long,
    val screenSecs: Long,
    val videoSecs: Long,
    val paperSecs: Long,
    val distractionSecs: Long,
    val isToday: Boolean,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnalyticsScreen(
    state: LockInState,
    nowSec: Long,
    isExpandedTablet: Boolean,
    aiReviewText: String,
    aiLoading: Boolean,
    onSaveExamDate: (String) -> Unit,
    onRunAiReview: (String) -> Unit,
    onToggleDeductDistractions: (Boolean) -> Unit,
    onUpdatePaperModes: ((PaperModesConfig) -> PaperModesConfig) -> Unit,
    onStartPaperTimer: (String, String, Int) -> Unit,
    onStartFlipPaperTimer: (String, String, Int) -> Unit,
    onPausePaperTimer: () -> Unit,
    onResumePaperTimer: () -> Unit,
    onCheckInPaperTimer: () -> Unit,
    onFinishPaperTimer: (String, Bitmap?) -> Unit,
    onCancelPaperTimer: () -> Unit,
    onLogQuickPaper: (String, Int, String) -> Unit,
) {
    val palette = LocalLockInPalette.current
    val context = LocalContext.current
    var examDraft by remember(state.examDate) { mutableStateOf(state.examDate) }
    var aiTone by remember { mutableStateOf("singlish") }

    // Paper Work controls (variable customizable paper duration!)
    var paperSubject by remember { mutableStateOf("physics") }
    var paperNote by remember { mutableStateOf("") }
    var paperHoursText by remember(state.paperModes.defaultPaperDurationMinutes) {
        mutableStateOf((state.paperModes.defaultPaperDurationMinutes / 60).toString())
    }
    var paperMinsText by remember(state.paperModes.defaultPaperDurationMinutes) {
        mutableStateOf((state.paperModes.defaultPaperDurationMinutes % 60).toString())
    }
    var selectedSeries by remember { mutableStateOf("total") } // total | screen | video | paper

    // Finish & Proof-of-Work dialog state
    var showProofDialog by remember { mutableStateOf(false) }
    var proofScoreNote by remember { mutableStateOf("") }
    var proofBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onUpdatePaperModes { it.copy(deskCameraPresenceEnabled = true) }
        }
    }

    val snapProofLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        if (bmp != null) proofBitmap = bmp
    }

    val deduct = state.deductDistractionTime
    val today = LocalDate.now()
    val fmt = DateTimeFormatter.ISO_LOCAL_DATE
    val todayKey = today.format(fmt)
    val todayAct = state.dailyActivity[todayKey] ?: DailyActivity()
    val todayRealSecs = todayAct.realWorkingSecs(deduct)
    val daysLeft = LockEngine.daysUntilExam(state.examDate)

    // 7-day totals & subjects
    val weekStats = remember(state.dailyActivity, deduct) {
        var total = 0L
        var screenTotal = 0L
        var videoTotal = 0L
        var paperTotal = 0L
        var maths = 0L
        var physics = 0L
        var ict = 0L
        var general = 0L
        val hourly = LongArray(24)
        for (i in 0 until 7) {
            val k = today.minusDays(i.toLong()).format(fmt)
            val a = state.dailyActivity[k] ?: continue
            total += a.realWorkingSecs(deduct)
            screenTotal += a.studyAppSecs
            videoTotal += a.alVideoSecs
            paperTotal += a.paperSecs
            maths += a.subjects.combinedMaths
            physics += a.subjects.physics
            ict += a.subjects.ict
            general += a.subjects.generalAl
            a.hourlyFocusSecs.forEachIndexed { hr, v ->
                if (hr in 0..23) hourly[hr] += v
            }
        }
        var streak = 0
        for (i in 0 until 60) {
            val k = today.minusDays(i.toLong()).format(fmt)
            val a = state.dailyActivity[k]
            if ((a?.realWorkingSecs(deduct) ?: 0L) >= 600L) streak++
            else if (i > 0) break
        }
        listOf(total, screenTotal, videoTotal, paperTotal, streak.toLong(), maths, physics, ict, general) to hourly
    }

    val weekTotal = weekStats.first[0]
    val weekScreen = weekStats.first[1]
    val weekVideo = weekStats.first[2]
    val weekPaper = weekStats.first[3]
    val streakDays = weekStats.first[4].toInt()
    val subjectVals = listOf(weekStats.first[5], weekStats.first[6], weekStats.first[7], weekStats.first[8])
    val hourlyTotals = weekStats.second

    // 14-day points for smooth Line Graph
    val points14 = remember(state.dailyActivity, deduct) {
        (13 downTo 0).map { offset ->
            val d = today.minusDays(offset.toLong())
            val k = d.format(fmt)
            val a = state.dailyActivity[k] ?: DailyActivity()
            DayChartPoint(
                dateKey = k,
                dayLabel = d.dayOfMonth.toString(),
                totalSecs = a.realWorkingSecs(deduct),
                screenSecs = a.studyAppSecs,
                videoSecs = a.alVideoSecs,
                paperSecs = a.paperSecs,
                distractionSecs = a.distractionSecs,
                isToday = offset == 0,
            )
        }
    }

    var selectedDayIndex by remember { mutableIntStateOf(13) }
    val activePoint = points14[selectedDayIndex.coerceIn(0, 13)]

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {

        // ============================================================
        // 1. 2nd Shy Progress + Optional Distraction Deduction Toggle
        // ============================================================
        BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Real Working Time", color = palette.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Active PDF/app scroll + YT playing + Paper work · Streak ${streakDays}d",
                            color = palette.muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Responsive row: Simple Optional Distraction Deduction switch + Exam Date
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.shell)
                            .border(1.dp, palette.border, CircleShape)
                            .clickable { onToggleDeductDistractions(!deduct) }
                            .padding(start = 14.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column {
                            Text("Deduct Distractions", color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(
                                text = if (todayAct.distractionSecs > 0L)
                                    "WhatsApp/non-study today: ${LockEngine.formatHm(todayAct.distractionSecs)}"
                                else "Optional: subtract WhatsApp/IG/Games",
                                color = palette.muted,
                                fontSize = 10.sp,
                            )
                        }
                        Switch(checked = deduct, onCheckedChange = onToggleDeductDistractions)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = examDraft,
                            onValueChange = { examDraft = it },
                            modifier = Modifier.width(126.dp),
                            singleLine = true,
                            placeholder = { Text("YYYY-MM-DD", fontSize = 11.sp) },
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = palette.shell,
                                unfocusedContainerColor = palette.shell,
                                focusedTextColor = palette.ink,
                                unfocusedTextColor = palette.ink,
                            ),
                        )
                        Button(
                            onClick = { onSaveExamDate(examDraft) },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                        ) {
                            Text("Exam Date", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                val kpis = listOf(
                    Triple("DAYS LEFT", "${daysLeft}d", palette.mint),
                    Triple(
                        "REAL WORK TODAY",
                        LockEngine.formatHm(todayRealSecs),
                        palette.butter,
                    ),
                    Triple("7-DAY REAL WORK", LockEngine.formatHm(weekTotal), palette.blush),
                    Triple("BLOCKED TODAY", "${todayAct.blockedAttempts}", palette.lavender),
                )

                if (isExpandedTablet) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        kpis.forEachIndexed { idx, (label, value, bg) ->
                            val sub = if (idx == 1 && todayAct.distractionSecs > 0L) {
                                "${if (deduct) "−" else ""}${LockEngine.formatHm(todayAct.distractionSecs)} distraction"
                            } else null
                            AnalyticsKpiBox(label, value, sub, bg, Modifier.weight(1f))
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AnalyticsKpiBox(kpis[0].first, kpis[0].second, null, kpis[0].third, Modifier.weight(1f))
                            val sub = if (todayAct.distractionSecs > 0L) {
                                "${if (deduct) "−" else ""}${LockEngine.formatHm(todayAct.distractionSecs)} distraction"
                            } else null
                            AnalyticsKpiBox(kpis[1].first, kpis[1].second, sub, kpis[1].third, Modifier.weight(1f))
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            AnalyticsKpiBox(kpis[2].first, kpis[2].second, null, kpis[2].third, Modifier.weight(1f))
                            AnalyticsKpiBox(kpis[3].first, kpis[3].second, null, kpis[3].third, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // ============================================================
        // 2. 14-DAY REAL WORKING TIME LINE GRAPH
        // ============================================================
        BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
            Text("Real Working Time Trend (14 Days)", color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "${activePoint.dateKey}: Net ${LockEngine.formatHm(activePoint.totalSecs)} · Screen ${LockEngine.formatHm(activePoint.screenSecs)} · YT ${LockEngine.formatHm(activePoint.videoSecs)} · Paper ${LockEngine.formatHm(activePoint.paperSecs)}" +
                    if (activePoint.distractionSecs > 0L) " · Non-study ${LockEngine.formatHm(activePoint.distractionSecs)}" else "",
                color = palette.muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Spacer(Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    Triple("total", "Net (${LockEngine.formatHm(weekTotal)})", Color(0xFFFF5212)),
                    Triple("screen", "Screen (${LockEngine.formatHm(weekScreen)})", Color(0xFF10B981)),
                    Triple("video", "YT (${LockEngine.formatHm(weekVideo)})", Color(0xFF6366F1)),
                    Triple("paper", "Paper (${LockEngine.formatHm(weekPaper)})", Color(0xFFF59E0B)),
                ).forEach { (id, label, color) ->
                    val active = selectedSeries == id
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (active) palette.ink else palette.shell)
                            .border(1.dp, palette.border, CircleShape)
                            .clickable { selectedSeries = id }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
                        Text(label, color = if (active) palette.inkInv else palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            val lineColor = when (selectedSeries) {
                "screen" -> Color(0xFF10B981)
                "video" -> Color(0xFF6366F1)
                "paper" -> Color(0xFFF59E0B)
                else -> Color(0xFFFF5212)
            }
            val valuesSecs = points14.map {
                when (selectedSeries) {
                    "screen" -> it.screenSecs
                    "video" -> it.videoSecs
                    "paper" -> it.paperSecs
                    else -> it.totalSecs
                }
            }
            val maxSecs = (valuesSecs.maxOrNull() ?: 0L).coerceAtLeast(3600L)
            val maxHoursLabel = String.format("%.1fh", maxSecs / 3600.0)
            val midHoursLabel = String.format("%.1fh", (maxSecs / 2.0) / 3600.0)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(185.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .width(34.dp)
                        .fillMaxHeight()
                        .padding(bottom = 22.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(maxHoursLabel, color = palette.muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Text(midHoursLabel, color = palette.muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Text("0h", color = palette.muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    val gridColor = palette.border
                    val dotBg = palette.card
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                    ) {
                        val w = size.width
                        val h = size.height
                        if (w <= 0f || h <= 0f) return@Canvas

                        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                        listOf(0f, 0.5f, 1f).forEach { frac ->
                            val y = h * frac
                            drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1.5f, pathEffect = dash)
                        }

                        val stepX = if (valuesSecs.size > 1) w / (valuesSecs.size - 1) else w
                        val coords = valuesSecs.mapIndexed { idx, secs ->
                            val x = idx * stepX
                            val norm = (secs.toFloat() / maxSecs.toFloat()).coerceIn(0f, 1f)
                            Offset(x, h - (norm * h))
                        }

                        val linePath = Path().apply {
                            moveTo(coords.first().x, coords.first().y)
                            for (i in 0 until coords.size - 1) {
                                val p0 = coords[i]
                                val p1 = coords[i + 1]
                                val cx = (p0.x + p1.x) / 2f
                                cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                            }
                        }
                        val fillPath = Path().apply {
                            addPath(linePath)
                            lineTo(coords.last().x, h)
                            lineTo(coords.first().x, h)
                            close()
                        }

                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)),
                                startY = 0f,
                                endY = h,
                            ),
                        )
                        drawPath(
                            path = linePath,
                            color = lineColor,
                            style = Stroke(width = 4.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )

                        coords.forEachIndexed { idx, pt ->
                            val isSel = idx == selectedDayIndex
                            if (isSel) {
                                drawCircle(lineColor.copy(alpha = 0.22f), radius = 11f, center = pt)
                            }
                            drawCircle(dotBg, radius = if (isSel) 6f else 4f, center = pt)
                            drawCircle(lineColor, radius = if (isSel) 6f else 4f, center = pt, style = Stroke(if (isSel) 3f else 2.2f))
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth()) {
                        points14.forEachIndexed { idx, pt ->
                            val isSel = idx == selectedDayIndex
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(if (isSel) palette.ink else Color.Transparent)
                                    .clickable { selectedDayIndex = idx }
                                    .padding(vertical = 3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = pt.dayLabel,
                                    color = if (isSel) palette.inkInv else palette.muted,
                                    fontSize = 9.sp,
                                    fontWeight = if (isSel || pt.isToday) FontWeight.ExtraBold else FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }

        // ============================================================
        // 3. ALL 4 PAPER WORK / DESK STUDY MODES + SUBJECT SPLIT
        // ============================================================
        val paperCard: @Composable (Modifier) -> Unit = { mod ->
            val activePaper = state.activePaperSession
            val modes = state.paperModes

            BentoCard(modifier = mod, cornerRadius = 28.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier.size(36.dp).clip(CircleShape).background(palette.butter),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.EditNote, contentDescription = null, tint = palette.ink, modifier = Modifier.size(19.dp))
                        }
                        Column {
                            Text("Paper Work / Desk Study", color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("All 4 real paper-work modes (syncs to Windows).", color = palette.muted, fontSize = 11.sp)
                        }
                    }
                    PillBadge(text = "Today ${LockEngine.formatHm(todayAct.paperSecs)}", backgroundColor = palette.butter)
                }

                Spacer(Modifier.height(14.dp))

                if (activePaper != null) {
                    val liveTail = if (!activePaper.paused && activePaper.unflippedAtEpochSec == 0L) {
                        (nowSec - activePaper.lastTickEpochSec).coerceIn(0L, 60L)
                    } else 0L
                    val verifiedElapsed = (activePaper.accumulatedSecs + liveTail).coerceAtLeast(0L)
                    val remaining = activePaper.remainingSecs(nowSec)
                    val liveUnflipSecs = if (activePaper.unflippedAtEpochSec > 0L) {
                        (nowSec - activePaper.unflippedAtEpochSec).coerceAtLeast(0L)
                    } else 0L
                    val totalPenalty = activePaper.penaltySecs + liveUnflipSecs
                    val isUnflippedNow = activePaper.unflippedAtEpochSec > 0L

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                when {
                                    isUnflippedNow -> palette.blush
                                    activePaper.checkInPendingSince > 0L -> palette.butter
                                    else -> palette.mint
                                }
                            )
                            .border(1.dp, palette.border, RoundedCornerShape(20.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = when {
                                    activePaper.awaitingInitialFlip -> "FLIP PAPER ARMED · PLACE FACE-DOWN"
                                    isUnflippedNow -> "UNFLIPPED · PENALTY RUNNING"
                                    activePaper.paused -> "PAUSED · ${LockEngine.formatHm(activePaper.targetDurationSecs).uppercase()} PAPER"
                                    else -> "${LockEngine.formatHm(activePaper.targetDurationSecs).uppercase()} PAPER LIVE · ${activePaper.subject.replace("_", " ").uppercase()}"
                                },
                                color = palette.ink.copy(alpha = 0.78f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            PillBadge(
                                text = "Done ${LockEngine.formatHm(verifiedElapsed)}",
                                backgroundColor = palette.circleBtn,
                            )
                        }

                        // Remaining countdown for Variable Paper (+ unflipped time + 5m penalty)
                        val targetLbl = LockEngine.formatHm(activePaper.targetDurationSecs)
                        Column {
                            Text(
                                text = if (remaining == 0L) "$targetLbl Paper Complete!" else LockEngine.formatDuration(remaining),
                                color = palette.ink,
                                fontSize = 30.sp,
                                fontWeight = FontWeight.ExtraBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            Text(
                                text = when {
                                    activePaper.awaitingInitialFlip ->
                                        "Flip your device face-down on your desk to start the $targetLbl countdown (or tap Start Now)."
                                    totalPenalty > 0L ->
                                        "Remaining ($targetLbl + ${LockEngine.formatDuration(totalPenalty)} unflip penalty · ${activePaper.unflipCount} unflip${if (activePaper.unflipCount == 1) "" else "s"})"
                                    activePaper.startedByFlip ->
                                        "Remaining out of $targetLbl Flip Paper · Unflipping adds unflipped time + 5m"
                                    else ->
                                        "Remaining out of $targetLbl Paper Timer · Distracting apps locked"
                                },
                                color = palette.ink.copy(alpha = 0.72f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        if (isUnflippedNow) {
                            Text(
                                text = "Device picked up! Unflipped time (${LockEngine.formatDuration(liveUnflipSecs)}) + 5m penalty is added. Flip back face-down to resume.",
                                color = palette.rose,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        } else if (activePaper.pauseReason.isNotBlank()) {
                            Text(activePaper.pauseReason, color = palette.rose, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (activePaper.checkInPendingSince > 0L) {
                            Button(
                                onClick = onCheckInPaperTimer,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Still Writing! Tap Check-In", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    proofScoreNote = ""
                                    proofBitmap = null
                                    showProofDialog = true
                                },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                            ) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Finish & Proof", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { if (activePaper.paused) onResumePaperTimer() else onPausePaperTimer() },
                                shape = CircleShape,
                            ) {
                                Icon(
                                    if (activePaper.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                    contentDescription = null,
                                    tint = palette.ink,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (activePaper.paused) "Resume" else "Pause", color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(onClick = onCancelPaperTimer, shape = CircleShape) {
                                Text("Discard", color = palette.rose, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                } else {
                    // Subject picker chips
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "combined_maths" to "Combined Maths",
                            "physics" to "Physics",
                            "ict" to "ICT",
                            "general_al" to "General A/L",
                        ).forEach { (id, lbl) ->
                            val sel = paperSubject == id
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (sel) palette.ink else palette.shell)
                                    .border(1.dp, palette.border, CircleShape)
                                    .clickable { paperSubject = id }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Text(lbl, color = if (sel) palette.inkInv else palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    OutlinedTextField(
                        value = paperNote,
                        onValueChange = { paperNote = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("e.g. 2023 Physics Essay Q1–Q3", fontSize = 12.sp, color = palette.muted) },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = palette.shell,
                            unfocusedContainerColor = palette.shell,
                            focusedTextColor = palette.ink,
                            unfocusedTextColor = palette.ink,
                        ),
                    )

                    Spacer(Modifier.height(10.dp))

                    // Variable Paper Duration Presets + Custom Hours/Mins
                    val chosenMins = ((paperHoursText.toIntOrNull() ?: 0) * 60 + (paperMinsText.toIntOrNull() ?: 0)).coerceIn(5, 600)
                    Text("Paper duration (variable — also used for Flip-to-Focus):", color = palette.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(30 to "30m", 60 to "1h", 90 to "1.5h", 120 to "2h", 180 to "3h").forEach { (mins, lbl) ->
                            val sel = chosenMins == mins
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (sel) palette.ink else palette.shell)
                                    .border(1.dp, palette.border, CircleShape)
                                    .clickable {
                                        paperHoursText = (mins / 60).toString()
                                        paperMinsText = (mins % 60).toString()
                                        onUpdatePaperModes { it.copy(defaultPaperDurationMinutes = mins) }
                                    }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Text(lbl, color = if (sel) palette.inkInv else palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = paperHoursText,
                            onValueChange = { v ->
                                paperHoursText = v.filter { it.isDigit() }.take(2)
                                val m = ((paperHoursText.toIntOrNull() ?: 0) * 60 + (paperMinsText.toIntOrNull() ?: 0)).coerceIn(5, 600)
                                onUpdatePaperModes { it.copy(defaultPaperDurationMinutes = m) }
                            },
                            modifier = Modifier.width(62.dp),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = palette.shell,
                                unfocusedContainerColor = palette.shell,
                                focusedTextColor = palette.ink,
                                unfocusedTextColor = palette.ink,
                            ),
                        )
                        Text("h", color = palette.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        OutlinedTextField(
                            value = paperMinsText,
                            onValueChange = { v ->
                                paperMinsText = v.filter { it.isDigit() }.take(2)
                                val m = ((paperHoursText.toIntOrNull() ?: 0) * 60 + (paperMinsText.toIntOrNull() ?: 0)).coerceIn(5, 600)
                                onUpdatePaperModes { it.copy(defaultPaperDurationMinutes = m) }
                            },
                            modifier = Modifier.width(62.dp),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = palette.shell,
                                unfocusedContainerColor = palette.shell,
                                focusedTextColor = palette.ink,
                                unfocusedTextColor = palette.ink,
                            ),
                        )
                        Text("m", color = palette.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }

                    Spacer(Modifier.height(10.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                onStartPaperTimer(paperSubject, paperNote, chosenMins)
                                paperNote = ""
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Start Timer (${LockEngine.formatHm(chosenMins * 60L)})", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                onStartFlipPaperTimer(paperSubject, paperNote, chosenMins)
                                paperNote = ""
                            },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.35f)),
                        ) {
                            Text("Start Flip Paper", color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("Or log completed paper work:", color = palette.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(30 to "+30m", 60 to "+1h", 90 to "+1.5h", 120 to "+2h", 180 to "+3h").forEach { (mins, lbl) ->
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(palette.shell)
                                    .border(1.dp, palette.border, CircleShape)
                                    .clickable {
                                        onLogQuickPaper(paperSubject, mins, paperNote)
                                        paperNote = ""
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(lbl, color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Optional Paper Session Guards (ONLY active when you explicitly start a Paper session!)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.shell)
                        .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CompactModeSwitch(
                        title = "30m Honest Check-In Chime",
                        subtitle = "Gentle chime every 30m during an active paper; pauses if missed",
                        checked = modes.honestCheckInEnabled,
                        onCheckedChange = { v -> onUpdatePaperModes { it.copy(honestCheckInEnabled = v) } },
                    )
                    CompactModeSwitch(
                        title = "On-Device Desk Camera Presence",
                        subtitle = "Optional local face check during active paper (0 video saved)",
                        checked = modes.deskCameraPresenceEnabled,
                        onCheckedChange = { want ->
                            if (want) {
                                val hasCam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (hasCam) {
                                    onUpdatePaperModes { it.copy(deskCameraPresenceEnabled = true) }
                                } else {
                                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                }
                            } else {
                                onUpdatePaperModes { it.copy(deskCameraPresenceEnabled = false) }
                            }
                        },
                    )
                }
            }
        }

        val subjectCard: @Composable (Modifier) -> Unit = { mod ->
            val subTotal = subjectVals.sum().coerceAtLeast(1L)
            val rows = listOf(
                Triple("Combined Maths", subjectVals[0], Color(0xFF10B981)),
                Triple("Physics", subjectVals[1], Color(0xFFF59E0B)),
                Triple("ICT", subjectVals[2], Color(0xFF6366F1)),
                Triple("General A/L", subjectVals[3], Color(0xFFEC4899)),
            )
            BentoCard(modifier = mod, cornerRadius = 28.dp) {
                Text("Subject Split (7 Days)", color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    rows.forEach { (name, secs, color) ->
                        val pct = ((secs * 100L) / subTotal).toInt()
                        Column {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(name, color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("${LockEngine.formatHm(secs)} ($pct%)", color = palette.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(6.dp))
                            Box(modifier = Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(palette.shell)) {
                                Box(modifier = Modifier.fillMaxWidth((pct / 100f).coerceIn(0.02f, 1f)).height(10.dp).clip(CircleShape).background(color))
                            }
                        }
                    }
                }
            }
        }

        if (isExpandedTablet) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                paperCard(Modifier.weight(1f))
                subjectCard(Modifier.weight(1f))
            }
        } else {
            paperCard(Modifier.fillMaxWidth())
            subjectCard(Modifier.fillMaxWidth())
        }

        // ============================================================
        // 4. Peak Study Hours (24h)
        // ============================================================
        val maxHr = hourlyTotals.maxOrNull()?.coerceAtLeast(600L) ?: 600L
        BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
            Text("Peak Study Hours (24h)", color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth().height(110.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                for (hr in 0 until 24) {
                    val secs = hourlyTotals[hr]
                    val frac = if (secs > 0L) (secs.toFloat() / maxHr.toFloat()).coerceIn(0.14f, 1f) else 0.08f
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.76f)
                                .fillMaxHeight(frac * 0.8f)
                                .clip(CircleShape)
                                .background(if (secs > 0L) palette.ink else palette.barEmpty),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (hr % 4 == 0) String.format("%02d", hr) else "",
                            color = palette.muted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        // ============================================================
        // 5. AI Daily Work Review
        // ============================================================
        BentoCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 28.dp) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("AI Daily Work Review", color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("singlish" to "Singlish", "english" to "English").forEach { (id, lbl) ->
                        val active = aiTone == id
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (active) palette.mint else palette.shell)
                                .border(1.dp, palette.border, CircleShape)
                                .clickable { aiTone = id }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text(lbl, color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Button(
                        onClick = { onRunAiReview(aiTone) },
                        enabled = !aiLoading,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                    ) {
                        Text(if (aiLoading) "Analyzing..." else "Analyze", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.shell)
                    .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                    .padding(14.dp),
            ) {
                Text(aiReviewText, color = palette.ink.copy(alpha = 0.9f), fontSize = 13.sp, lineHeight = 20.sp)
            }
        }
    }

    // Proof-of-Work Finish Dialog (Optional MCQ Score + Quick Photo Snap!)
    if (showProofDialog) {
        Dialog(onDismissRequest = { showProofDialog = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                color = palette.card,
                border = BorderStroke(1.dp, palette.border),
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Finish & Proof of Work", color = palette.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Optionally log your score or snap a quick photo of your completed past paper page.",
                        color = palette.muted,
                        fontSize = 12.sp,
                    )

                    OutlinedTextField(
                        value = proofScoreNote,
                        onValueChange = { proofScoreNote = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("e.g. Score 38/50 or Solved Q1–Q4", fontSize = 12.sp) },
                        shape = RoundedCornerShape(16.dp),
                    )

                    proofBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Paper proof",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .clip(RoundedCornerShape(16.dp)),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { snapProofLauncher.launch(null) },
                            shape = CircleShape,
                        ) {
                            Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.ink)
                            Spacer(Modifier.width(6.dp))
                            Text(if (proofBitmap == null) "Snap Paper" else "Retake", color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = {
                                onFinishPaperTimer(proofScoreNote, proofBitmap)
                                showProofDialog = false
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.inkInv),
                        ) {
                            Text("Save & Log", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactModeSwitch(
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
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = palette.muted, fontSize = 10.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AnalyticsKpiBox(
    label: String,
    value: String,
    subtitle: String?,
    backgroundColor: Color,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLockInPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(backgroundColor)
            .border(BorderStroke(1.dp, palette.border), RoundedCornerShape(22.dp))
            .padding(14.dp),
    ) {
        Text(label, color = palette.ink.copy(alpha = 0.65f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            color = palette.ink,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = palette.rose, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}
