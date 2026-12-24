package com.lockin.studyguard

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.SyncMode
import com.lockin.studyguard.ui.LockInTab
import com.lockin.studyguard.ui.LockInViewModel
import com.lockin.studyguard.ui.components.AppPickerDialog
import com.lockin.studyguard.ui.components.StatusDotPill
import com.lockin.studyguard.ui.screens.AnalyticsScreen
import com.lockin.studyguard.ui.screens.OverviewScreen
import com.lockin.studyguard.ui.screens.RulesScreen
import com.lockin.studyguard.ui.screens.SyncSettingsScreen
import com.lockin.studyguard.ui.theme.LocalLockInPalette
import com.lockin.studyguard.ui.theme.LockInBrandLogo
import com.lockin.studyguard.ui.theme.LockInTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val viewModel: LockInViewModel by viewModels()

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        setContent {
            val state by viewModel.state.collectAsState()
            LockInTheme(darkTheme = state.darkMode) {
                LockInRootShell(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed()
    }
}

@Composable
private fun LockInRootShell(viewModel: LockInViewModel) {
    val palette = LocalLockInPalette.current
    val context = LocalContext.current

    val state by viewModel.state.collectAsState()
    val nowSec by viewModel.nowSec.collectAsState()
    val installedApps by viewModel.installedApps.collectAsState()
    val permissions by viewModel.permissions.collectAsState()
    val discoveredPcs by viewModel.discoveredPcs.collectAsState()
    val scanningPcs by viewModel.scanningPcs.collectAsState()
    val toast by viewModel.toastMessage.collectAsState()
    val aiReviewText by viewModel.aiReviewText.collectAsState()
    val aiLoading by viewModel.aiLoading.collectAsState()

    var currentTab by remember { mutableStateOf(LockInTab.HOME) }
    var showQuickBlockDialog by remember { mutableStateOf(false) }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3200L)
            viewModel.clearToast()
        }
    }

    val connStatus = when {
        state.windowsSync.syncMode == SyncMode.STANDALONE || !state.windowsSync.enabled ->
            "Standalone" to palette.emerald
        state.windowsSnapshot.connected ->
            "PC · ${state.windowsSnapshot.hostname}" to palette.emerald
        else ->
            "PC Offline (Local Active)" to palette.amber
    }

    val mealBreakRem = LockEngine.mealBreakRemainingSecs(state, nowSec)
    val mealBreaksLeft = LockEngine.mealBreaksLeftToday(state)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        val isTabletRail = maxWidth >= 600.dp
        val isExpandedTablet = maxWidth >= 840.dp
        val isCompactPhone = maxWidth < 500.dp
        val outerPadding = if (isTabletRail) 16.dp else 0.dp

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(outerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 1280.dp)
                    .fillMaxSize(),
                shape = if (isTabletRail) RoundedCornerShape(32.dp) else RoundedCornerShape(0.dp),
                color = palette.shell,
                border = if (isTabletRail) BorderStroke(1.dp, palette.border) else null,
                shadowElevation = if (isTabletRail && !palette.isDark) 8.dp else 0.dp,
            ) {
                if (isTabletRail) {
                    // TABLET LAYOUT: Slim Left Icon Sidebar (84dp) + Scrollable Bento Main Area!
                    Row(modifier = Modifier.fillMaxSize()) {
                        TabletLeftSidebar(
                            currentTab = currentTab,
                            darkMode = state.darkMode,
                            statusDotColor = connStatus.second,
                            onSelectTab = { currentTab = it },
                            onToggleDark = { viewModel.toggleDarkMode() },
                        )

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 28.dp, vertical = 24.dp),
                        ) {
                            TopHeaderBar(
                                currentTab = currentTab,
                                isCompact = false,
                                connLabel = connStatus.first,
                                connColor = connStatus.second,
                                mealBreakRem = mealBreakRem,
                                mealBreaksLeft = mealBreaksLeft,
                                darkMode = state.darkMode,
                                onOpenQuickSearch = { showQuickBlockDialog = true },
                                onToggleMealBreak = { viewModel.toggleMealBreak() },
                                onToggleDark = { viewModel.toggleDarkMode() },
                                onClickSyncStatus = { currentTab = LockInTab.SYNC_SETTINGS },
                            )
                            Spacer(Modifier.height(22.dp))
                            ActiveTabContent(
                                currentTab = currentTab,
                                state = state,
                                nowSec = nowSec,
                                isExpandedTablet = isExpandedTablet,
                                isCompactPhone = false,
                                installedApps = installedApps,
                                permissions = permissions,
                                discoveredPcs = discoveredPcs,
                                scanningPcs = scanningPcs,
                                aiReviewText = aiReviewText,
                                aiLoading = aiLoading,
                                context = context,
                                viewModel = viewModel,
                                onNavigate = { currentTab = it },
                            )
                            Spacer(Modifier.height(28.dp))
                        }
                    }
                } else {
                    // PHONE LAYOUT: Top Header + Scrollable Content + Floating Bottom Nav Bar
                    Column(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 16.dp),
                        ) {
                            TopHeaderBar(
                                currentTab = currentTab,
                                isCompact = true,
                                connLabel = connStatus.first,
                                connColor = connStatus.second,
                                mealBreakRem = mealBreakRem,
                                mealBreaksLeft = mealBreaksLeft,
                                darkMode = state.darkMode,
                                onOpenQuickSearch = { showQuickBlockDialog = true },
                                onToggleMealBreak = { viewModel.toggleMealBreak() },
                                onToggleDark = { viewModel.toggleDarkMode() },
                                onClickSyncStatus = { currentTab = LockInTab.SYNC_SETTINGS },
                            )
                            Spacer(Modifier.height(18.dp))
                            ActiveTabContent(
                                currentTab = currentTab,
                                state = state,
                                nowSec = nowSec,
                                isExpandedTablet = false,
                                isCompactPhone = isCompactPhone,
                                installedApps = installedApps,
                                permissions = permissions,
                                discoveredPcs = discoveredPcs,
                                scanningPcs = scanningPcs,
                                aiReviewText = aiReviewText,
                                aiLoading = aiLoading,
                                context = context,
                                viewModel = viewModel,
                                onNavigate = { currentTab = it },
                            )
                            Spacer(Modifier.height(20.dp))
                        }

                        PhoneBottomNavBar(
                            currentTab = currentTab,
                            onSelectTab = { currentTab = it },
                        )
                    }
                }
            }

            // Floating Toast Pill (bottom-right)
            toast?.let { (msg, isErr) ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(24.dp)
                        .clip(CircleShape)
                        .background(if (isErr) palette.rose else palette.ink)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = msg,
                        color = if (isErr) Color.White else palette.inkInv,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }

    if (showQuickBlockDialog) {
        AppPickerDialog(
            title = "Quick Search Apps to Block",
            subtitle = "Add any installed app to your A/L Session Blocked Apps list.",
            apps = installedApps,
            multiSelect = true,
            initialSelected = state.focusBlockedApps.toSet(),
            onDismiss = { showQuickBlockDialog = false },
            onConfirm = { chosen, _ ->
                chosen.forEach { viewModel.addFocusBlockedApp(it.packageName) }
                showQuickBlockDialog = false
            },
        )
    }
}

@Composable
private fun ActiveTabContent(
    currentTab: LockInTab,
    state: com.lockin.studyguard.data.LockInState,
    nowSec: Long,
    isExpandedTablet: Boolean,
    isCompactPhone: Boolean,
    installedApps: List<com.lockin.studyguard.data.InstalledAppInfo>,
    permissions: com.lockin.studyguard.ui.PermissionSnapshot,
    discoveredPcs: List<com.lockin.studyguard.data.DiscoveredWindowsPc>,
    scanningPcs: Boolean,
    aiReviewText: String,
    aiLoading: Boolean,
    context: android.content.Context,
    viewModel: LockInViewModel,
    onNavigate: (LockInTab) -> Unit,
) {
    when (currentTab) {
        LockInTab.HOME -> OverviewScreen(
            state = state,
            nowSec = nowSec,
            isExpandedTablet = isExpandedTablet,
            isCompactPhone = isCompactPhone,
            permissions = permissions,
            appLabelFor = { viewModel.appLabelFor(it) },
            onNavigate = onNavigate,
            onQuickStartAlFocus = { mins -> viewModel.startQuickAlFocus(mins) },
            onSyncNow = { viewModel.syncWindowsNow() },
            onScanPcs = { viewModel.scanWindowsPcs() },
            onPausePaper = { viewModel.pausePaperSession() },
            onResumePaper = { viewModel.resumePaperSession() },
            onCancelPaper = { viewModel.cancelPaperSession() },
        )
        LockInTab.RULES -> RulesScreen(
            state = state,
            nowSec = nowSec,
            isExpandedTablet = isExpandedTablet,
            installedApps = installedApps,
            appLabelFor = { viewModel.appLabelFor(it) },
            onRefreshApps = { viewModel.refreshInstalledApps(true) },
            onSaveRule = { pkg, lbl, mins, blocked, incGlobal ->
                viewModel.saveAppRule(pkg, lbl, mins, blocked, incGlobal)
            },
            onRemoveRule = { viewModel.removeAppRule(it) },
            onAddFocusBlockedApp = { viewModel.addFocusBlockedApp(it) },
            onRequestRemoveFocusApp = { viewModel.requestRemoveFocusApp(it) },
            onCancelRemoveFocusApp = { viewModel.cancelRemoveFocusApp(it) },
            onConfirmRemoveFocusApp = { viewModel.confirmRemoveFocusApp(it) },
            onAddStrictApp = { pkg, lbl, hrs -> viewModel.addStrictBlockedApp(pkg, lbl, hrs) },
            onRemoveStrictApp = { viewModel.removeStrictBlockedApp(it) },
            onMapWindowsRuleApp = { winRule, pkgs -> viewModel.setWindowsAppMapping(winRule, pkgs) },
        )
        LockInTab.ANALYTICS -> AnalyticsScreen(
            state = state,
            nowSec = nowSec,
            isExpandedTablet = isExpandedTablet,
            aiReviewText = aiReviewText,
            aiLoading = aiLoading,
            onSaveExamDate = { viewModel.saveExamDate(it) },
            onRunAiReview = { viewModel.runAiReview(it) },
            onToggleDeductDistractions = { viewModel.setDeductDistractionTime(it) },
            onUpdatePaperModes = { viewModel.updatePaperModes(it) },
            onStartPaperTimer = { subj, note, mins -> viewModel.startPaperSession(subj, note, mins, flipMode = false) },
            onStartFlipPaperTimer = { subj, note, mins -> viewModel.startPaperSession(subj, note, mins, flipMode = true) },
            onPausePaperTimer = { viewModel.pausePaperSession() },
            onResumePaperTimer = { viewModel.resumePaperSession() },
            onCheckInPaperTimer = { viewModel.checkInPaperSession() },
            onFinishPaperTimer = { score, bmp -> viewModel.finishPaperSession(score, bmp) },
            onCancelPaperTimer = { viewModel.cancelPaperSession() },
            onLogQuickPaper = { subj, mins, note -> viewModel.logQuickPaperWork(subj, mins, note) },
        )
        LockInTab.SYNC_SETTINGS -> SyncSettingsScreen(
            context = context,
            state = state,
            isExpandedTablet = isExpandedTablet,
            permissions = permissions,
            discoveredPcs = discoveredPcs,
            scanningPcs = scanningPcs,
            onSetSyncMode = { viewModel.setSyncMode(it) },
            onScanPcs = { viewModel.scanWindowsPcs() },
            onConnectHost = { viewModel.connectWindowsHost(it) },
            onSyncNow = { viewModel.syncWindowsNow() },
            onUpdateSyncToggle = { auto, enf, meal, q ->
                viewModel.updateSyncToggle(auto, enf, meal, q)
            },
            onSaveAlConfig = { viewModel.saveAlConfig(it) },
            onSaveQuotes = { viewModel.saveQuotes(it) },
            onToggleDarkMode = { viewModel.toggleDarkMode() },
        )
    }
}

@Composable
private fun TabletLeftSidebar(
    currentTab: LockInTab,
    darkMode: Boolean,
    statusDotColor: Color,
    onSelectTab: (LockInTab) -> Unit,
    onToggleDark: () -> Unit,
) {
    val palette = LocalLockInPalette.current
    Column(
        modifier = Modifier
            .width(84.dp)
            .fillMaxHeight()
            .background(palette.card)
            .border(BorderStroke(1.dp, palette.border))
            .padding(vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(modifier = Modifier.clickable { onSelectTab(LockInTab.HOME) }) {
            LockInBrandLogo(size = 44.dp)
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RailIconBtn(Icons.Rounded.GridView, "Overview", currentTab == LockInTab.HOME) { onSelectTab(LockInTab.HOME) }
            RailIconBtn(Icons.Rounded.Shield, "Rules", currentTab == LockInTab.RULES) { onSelectTab(LockInTab.RULES) }
            RailIconBtn(Icons.Rounded.CalendarMonth, "Analytics", currentTab == LockInTab.ANALYTICS) { onSelectTab(LockInTab.ANALYTICS) }
            RailIconBtn(Icons.Rounded.Settings, "Sync & Settings", currentTab == LockInTab.SYNC_SETTINGS) { onSelectTab(LockInTab.SYNC_SETTINGS) }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(palette.shell)
                    .border(1.dp, palette.border, CircleShape)
                    .clickable(onClick = onToggleDark),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (darkMode) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = "Toggle Theme",
                    tint = palette.ink,
                    modifier = Modifier.size(18.dp),
                )
            }
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(statusDotColor),
            )
        }
    }
}

@Composable
private fun RailIconBtn(
    icon: ImageVector,
    contentDesc: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLockInPalette.current
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (selected) palette.ink else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDesc,
            tint = if (selected) palette.inkInv else palette.muted,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun TopHeaderBar(
    currentTab: LockInTab,
    isCompact: Boolean,
    connLabel: String,
    connColor: Color,
    mealBreakRem: Long,
    mealBreaksLeft: Int,
    darkMode: Boolean,
    onOpenQuickSearch: () -> Unit,
    onToggleMealBreak: () -> Unit,
    onToggleDark: () -> Unit,
    onClickSyncStatus: () -> Unit,
) {
    val palette = LocalLockInPalette.current
    val title = when (currentTab) {
        LockInTab.HOME -> "Welcome back"
        LockInTab.RULES -> "Rules & Blocking"
        LockInTab.ANALYTICS -> "Study Analytics"
        LockInTab.SYNC_SETTINGS -> "Sync & Settings"
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                if (isCompact) {
                    LockInBrandLogo(size = 32.dp)
                }
                Text(
                    text = title,
                    color = palette.ink,
                    fontSize = if (isCompact) 20.sp else 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.4).sp,
                    maxLines = 1,
                )
                if (!isCompact) {
                    Box(modifier = Modifier.clickable(onClick = onClickSyncStatus)) {
                        StatusDotPill(
                            text = connLabel,
                            dotColor = connColor,
                            backgroundColor = palette.card,
                            textColor = palette.muted,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isCompact) {
                    // Quick App Search pill
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.card)
                            .border(1.dp, palette.border, CircleShape)
                            .clickable(onClick = onOpenQuickSearch)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.muted, modifier = Modifier.size(16.dp))
                        Text("Search apps to block...", color = palette.muted, fontSize = 12.sp)
                    }

                    // Meal Break Pill (Tablet row)
                    val mealEnabled = mealBreakRem > 0L || mealBreaksLeft > 0
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (mealBreakRem > 0L) palette.emerald else palette.card)
                            .border(1.dp, palette.border, CircleShape)
                            .clickable(enabled = mealEnabled, onClick = onToggleMealBreak)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                    ) {
                        Text(
                            text = when {
                                mealBreakRem > 0L -> "Break ${LockEngine.formatDuration(mealBreakRem)} · End"
                                mealBreaksLeft > 0 -> "Meal Break 20m ($mealBreaksLeft/3)"
                                else -> "Breaks Used (0/3)"
                            },
                            color = if (mealBreakRem > 0L) Color.White else palette.ink,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                // Theme Pill
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(palette.card)
                        .border(1.dp, palette.border, CircleShape)
                        .clickable(onClick = onToggleDark)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = if (darkMode) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        contentDescription = null,
                        tint = palette.ink,
                        modifier = Modifier.size(15.dp),
                    )
                    if (!isCompact) {
                        Text(if (darkMode) "Light" else "Dark", color = palette.ink, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Clean compact second row on phones: Connection status + Meal Break (never squished!)
        if (isCompact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.clickable(onClick = onClickSyncStatus)) {
                    StatusDotPill(
                        text = connLabel,
                        dotColor = connColor,
                        backgroundColor = palette.card,
                        textColor = palette.ink,
                    )
                }

                val mealEnabled = mealBreakRem > 0L || mealBreaksLeft > 0
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (mealBreakRem > 0L) palette.emerald else palette.card)
                        .border(1.dp, palette.border, CircleShape)
                        .clickable(enabled = mealEnabled, onClick = onToggleMealBreak)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = when {
                            mealBreakRem > 0L -> "Break ${LockEngine.formatDuration(mealBreakRem)} · End"
                            mealBreaksLeft > 0 -> "Break 20m ($mealBreaksLeft/3)"
                            else -> "0/3 Breaks"
                        },
                        color = if (mealBreakRem > 0L) Color.White else palette.ink,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneBottomNavBar(
    currentTab: LockInTab,
    onSelectTab: (LockInTab) -> Unit,
) {
    val palette = LocalLockInPalette.current
    val items = listOf(
        Triple(LockInTab.HOME, "Home", Icons.Rounded.GridView),
        Triple(LockInTab.RULES, "Rules", Icons.Rounded.Shield),
        Triple(LockInTab.ANALYTICS, "Stats", Icons.Rounded.CalendarMonth),
        Triple(LockInTab.SYNC_SETTINGS, "Connect", Icons.Rounded.Settings),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.card)
            .border(BorderStroke(1.dp, palette.border))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { (tab, label, icon) ->
            val selected = currentTab == tab
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selected) palette.ink else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) palette.inkInv else palette.muted,
                    modifier = Modifier.size(19.dp),
                )
                Text(
                    text = label,
                    color = if (selected) palette.inkInv else palette.muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
