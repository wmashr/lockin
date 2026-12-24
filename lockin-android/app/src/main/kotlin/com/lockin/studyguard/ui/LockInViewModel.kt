package com.lockin.studyguard.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lockin.studyguard.LockInApplication
import com.lockin.studyguard.blocker.LockInMonitorService
import com.lockin.studyguard.blocker.PermissionsHelper
import com.lockin.studyguard.data.AlStudyConfig
import com.lockin.studyguard.data.DiscoveredWindowsPc
import com.lockin.studyguard.data.InstalledAppInfo
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.LockInState
import com.lockin.studyguard.data.PaperModesConfig
import com.lockin.studyguard.data.SyncMode
import com.lockin.studyguard.data.WINDOWS_SERVICE_PORT
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class LockInTab { HOME, RULES, ANALYTICS, SYNC_SETTINGS }

data class PermissionSnapshot(
    val accessibilityEnabled: Boolean = false,
    val usageStatsGranted: Boolean = false,
    val overlayGranted: Boolean = false,
    val batteryIgnored: Boolean = false,
)

class LockInViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as LockInApplication
    private val repo = app.repository
    private val installedRepo = app.installedApps
    private val syncClient = app.windowsSyncClient

    val state: StateFlow<LockInState> = repo.state
    val discoveredPcs: StateFlow<List<DiscoveredWindowsPc>> = syncClient.discoveredPcs
    val scanningPcs: StateFlow<Boolean> = syncClient.scanning

    private val _nowSec = MutableStateFlow(LockEngine.nowEpochSec())
    val nowSec: StateFlow<Long> = _nowSec.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _permissions = MutableStateFlow(PermissionSnapshot())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _toastMessage = MutableStateFlow<Pair<String, Boolean>?>(null)
    val toastMessage: StateFlow<Pair<String, Boolean>?> = _toastMessage.asStateFlow()

    private val _aiReviewText = MutableStateFlow(
        "Tap \"Analyze My Work\" to evaluate today's and this week's tracked A/L study activity."
    )
    val aiReviewText: StateFlow<String> = _aiReviewText.asStateFlow()

    private val _aiLoading = MutableStateFlow(false)
    val aiLoading: StateFlow<Boolean> = _aiLoading.asStateFlow()

    init {
        LockInMonitorService.ensureRunning(app)
        refreshPermissions()
        refreshInstalledApps(false)

        viewModelScope.launch {
            repo.ensureLoaded()
            // Kick off an immediate background LAN discovery + sync if enabled
            val cfg = repo.state.value.windowsSync
            if (cfg.enabled && cfg.syncMode != SyncMode.STANDALONE) {
                syncClient.syncOnce(allowDiscoveryFallback = true)
            }
        }

        // 1-second live UI ticker
        viewModelScope.launch {
            while (true) {
                _nowSec.value = LockEngine.nowEpochSec()
                delay(1000L)
            }
        }
    }

    fun showToast(message: String, isError: Boolean = false) {
        _toastMessage.value = message to isError
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun refreshPermissions() {
        _permissions.value = PermissionSnapshot(
            accessibilityEnabled = PermissionsHelper.isAccessibilityEnabled(app),
            usageStatsGranted = PermissionsHelper.isUsageStatsGranted(app),
            overlayGranted = PermissionsHelper.isOverlayGranted(app),
            batteryIgnored = PermissionsHelper.isIgnoringBatteryOptimizations(app),
        )
    }

    fun onAppResumed() {
        refreshPermissions()
        viewModelScope.launch {
            repo.ensureLoaded()
            val cfg = repo.state.value.windowsSync
            if (cfg.enabled && cfg.syncMode != SyncMode.STANDALONE) {
                syncClient.syncOnce(allowDiscoveryFallback = !repo.state.value.windowsSnapshot.connected)
            }
        }
    }

    fun refreshInstalledApps(force: Boolean = true) {
        viewModelScope.launch {
            _installedApps.value = installedRepo.loadLaunchableApps(forceRefresh = force)
        }
    }

    fun appLabelFor(packageName: String): String = installedRepo.getAppLabel(packageName)

    fun toggleDarkMode() = viewModelScope.launch { repo.toggleDarkMode() }

    fun saveExamDate(dateStr: String) = viewModelScope.launch {
        repo.setExamDate(dateStr)
            .onSuccess { showToast("Exam date saved ($dateStr)") }
            .onFailure { showToast(it.message ?: "Invalid date", true) }
    }

    fun startQuickAlFocus(minutes: Int, label: String = "Manual A/L Study Session") = viewModelScope.launch {
        repo.startAlStudyFocus(label, minutes)
        showToast("A/L Study Mode locked for ${minutes}m")
        if (state.value.windowsSync.syncMode == SyncMode.BIDIRECTIONAL) {
            syncClient.syncOnce(allowDiscoveryFallback = false)
        }
    }

    fun toggleMealBreak() = viewModelScope.launch {
        val now = LockEngine.nowEpochSec()
        if (LockEngine.isMealBreakActive(state.value, now)) {
            repo.endMealBreakEarly()
            syncClient.syncMealBreakToWindows(start = false)
            showToast("Meal break ended. Protection resumed.")
        } else {
            repo.startMealBreak()
                .onSuccess {
                    syncClient.syncMealBreakToWindows(start = true)
                    showToast("20-minute meal break started.")
                }
                .onFailure { showToast(it.message ?: "Cannot start break", true) }
        }
    }

    fun saveAppRule(
        triggerPackage: String,
        triggerLabel: String,
        durationMinutes: Int,
        blockedApps: List<String>,
        includeGlobal: Boolean,
    ) = viewModelScope.launch {
        repo.upsertAppRule(triggerPackage, triggerLabel, durationMinutes, blockedApps, includeGlobal)
            .onSuccess { showToast("Rule saved for $triggerLabel") }
            .onFailure { showToast(it.message ?: "Could not save rule", true) }
    }

    fun removeAppRule(triggerPackage: String) = viewModelScope.launch {
        repo.removeAppRule(triggerPackage)
            .onSuccess { showToast("Rule removed") }
            .onFailure { showToast(it.message ?: "Rule is currently active", true) }
    }

    fun addFocusBlockedApp(packageName: String) = viewModelScope.launch {
        val label = appLabelFor(packageName)
        repo.addFocusBlockedApp(packageName)
            .onSuccess { showToast("$label added to A/L Session Blocked Apps") }
            .onFailure { showToast(it.message ?: "Failed", true) }
    }

    fun requestRemoveFocusApp(packageName: String) = viewModelScope.launch {
        repo.requestRemoveFocusBlockedApp(packageName)
            .onSuccess { showToast("5-minute cooldown started before removal unlocks.") }
            .onFailure { showToast(it.message ?: "Failed", true) }
    }

    fun cancelRemoveFocusApp(packageName: String) = viewModelScope.launch {
        repo.cancelRemoveFocusBlockedApp(packageName)
        showToast("Removal cancelled")
    }

    fun confirmRemoveFocusApp(packageName: String) = viewModelScope.launch {
        repo.confirmRemoveFocusBlockedApp(packageName)
            .onSuccess { showToast("Removed from A/L Session Blocked Apps") }
            .onFailure { showToast(it.message ?: "Cooldown active", true) }
    }

    fun addStrictBlockedApp(packageName: String, label: String, hours: Int) = viewModelScope.launch {
        repo.addStrictBlockedApp(packageName, label, hours)
            .onSuccess { showToast("$label strictly locked for ${hours / 24} day(s)") }
            .onFailure { showToast(it.message ?: "Failed", true) }
    }

    fun removeStrictBlockedApp(packageName: String) = viewModelScope.launch {
        repo.removeStrictBlockedApp(packageName)
            .onSuccess { showToast("Strict lock removed") }
            .onFailure { showToast(it.message ?: "Still locked", true) }
    }

    fun scanWindowsPcs() = viewModelScope.launch {
        val found = syncClient.discoverWindowsPcs(timeoutMs = 2400L)
        if (found.isEmpty()) {
            showToast("No LockIn Windows PC found on Wi-Fi. Make sure LockIn is running on your PC or enter IP.", true)
        } else {
            showToast("Found ${found.size} Windows PC(s): ${found.first().hostname}")
            if (state.value.windowsSync.autoConnect && state.value.windowsSync.savedHost.isBlank()) {
                connectWindowsHost(found.first().ip, found.first().port)
            }
        }
    }

    fun connectWindowsHost(host: String, port: Int = WINDOWS_SERVICE_PORT) = viewModelScope.launch {
        syncClient.connectToHost(host, port)
            .onSuccess { name -> showToast("Connected to Windows PC: $name") }
            .onFailure { showToast("Could not connect to $host: ${it.message}", true) }
    }

    fun syncWindowsNow() = viewModelScope.launch {
        val ok = syncClient.syncOnce(allowDiscoveryFallback = true)
        if (ok) showToast("Synced with Windows LockIn")
        else showToast("Windows PC unreachable on local Wi-Fi", true)
    }

    fun setSyncMode(mode: SyncMode) = viewModelScope.launch {
        repo.updateWindowsSyncConfig {
            it.copy(
                syncMode = mode,
                enabled = mode != SyncMode.STANDALONE,
            )
        }
        if (mode != SyncMode.STANDALONE) {
            syncClient.syncOnce(allowDiscoveryFallback = true)
            showToast(
                if (mode == SyncMode.BIDIRECTIONAL) "Bidirectional Windows + Tablet sync enabled"
                else "Mirror Windows rules mode enabled"
            )
        } else {
            showToast("Standalone Tablet Mode enabled (works 100% independently)")
        }
    }

    fun updateSyncToggle(
        autoConnect: Boolean? = null,
        enforceWindowsRules: Boolean? = null,
        syncMealBreaks: Boolean? = null,
        syncQuotesAndExamDate: Boolean? = null,
    ) = viewModelScope.launch {
        repo.updateWindowsSyncConfig { cfg ->
            cfg.copy(
                autoConnect = autoConnect ?: cfg.autoConnect,
                enforceWindowsRules = enforceWindowsRules ?: cfg.enforceWindowsRules,
                syncMealBreaks = syncMealBreaks ?: cfg.syncMealBreaks,
                syncQuotesAndExamDate = syncQuotesAndExamDate ?: cfg.syncQuotesAndExamDate,
            )
        }
    }

    fun setWindowsAppMapping(winRuleName: String, androidPackages: List<String>) = viewModelScope.launch {
        repo.setCustomWindowsAppMapping(winRuleName, androidPackages)
        showToast("Updated Android mapping for $winRuleName")
    }

    fun saveAlConfig(config: AlStudyConfig) = viewModelScope.launch {
        repo.updateAlStudyConfig(config)
        showToast("A/L Study Mode settings saved")
    }

    fun saveQuotes(quotesText: String) = viewModelScope.launch {
        val list = quotesText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        repo.updateQuotes(list)
        showToast("Saved ${list.size} focus quotes")
    }

    fun setDeductDistractionTime(enabled: Boolean) = viewModelScope.launch {
        repo.setDeductDistractionTime(enabled)
        syncClient.syncOnce(allowDiscoveryFallback = false)
        showToast(if (enabled) "Distraction time deduction ON" else "Distraction time deduction OFF")
    }

    fun updatePaperModes(transform: (PaperModesConfig) -> PaperModesConfig) = viewModelScope.launch {
        repo.updatePaperModes(transform)
    }

    fun startPaperSession(
        subject: String,
        note: String,
        durationMinutes: Int = state.value.paperModes.defaultPaperDurationMinutes,
        alsoLockApps: Boolean = true,
        flipMode: Boolean = false,
    ) = viewModelScope.launch {
        val mins = durationMinutes.coerceIn(5, 600)
        repo.updatePaperModes { it.copy(defaultPaperDurationMinutes = mins, flipToFocusEnabled = false) }
        repo.startPaperSession(
            subject = subject,
            note = note,
            alsoLockApps = alsoLockApps,
            startedByFlip = flipMode,
            fixedDurationSecs = mins * 60L,
        )
        if (flipMode) {
            showToast("Flip Paper armed (${LockEngine.formatHm(mins * 60L)}) — place face-down to start")
        } else {
            showToast("Paper Timer started (${LockEngine.formatHm(mins * 60L)} · $subject)")
        }
    }

    fun pausePaperSession() = viewModelScope.launch {
        repo.pausePaperSession("Paused manually")
    }

    fun resumePaperSession() = viewModelScope.launch {
        repo.resumePaperSession()
    }

    fun checkInPaperSession() = viewModelScope.launch {
        repo.checkInPaperSession()
        showToast("Checked in — still counting paper work!")
    }

    fun finishPaperSession(scoreOrProofNote: String = "", proofPhoto: Bitmap? = null) = viewModelScope.launch {
        var extra = scoreOrProofNote.trim()
        if (proofPhoto != null) {
            runCatching {
                val dir = File(app.filesDir, "paper_proofs").apply { mkdirs() }
                val file = File(dir, "proof_${System.currentTimeMillis()}.jpg")
                FileOutputStream(file).use { out ->
                    proofPhoto.compress(Bitmap.CompressFormat.JPEG, 82, out)
                }
                extra = if (extra.isBlank()) "Photo proof saved" else "$extra · Photo proof"
            }
        }
        val res = repo.finishPaperSession(extra)
        if (res != null) {
            val (subject, secs, note) = res
            syncClient.pushPaperStudyToWindows(subject, secs, note)
            syncClient.syncOnce(allowDiscoveryFallback = false)
            showToast("Logged ${LockEngine.formatHm(secs)} of Paper Study!")
        }
    }

    fun cancelPaperSession() = viewModelScope.launch {
        repo.cancelPaperSession()
        showToast("Paper timer discarded")
    }

    fun logQuickPaperWork(subject: String, minutes: Int, note: String) = viewModelScope.launch {
        val secs = (minutes.coerceIn(1, 720)) * 60L
        repo.recordPaperStudy(subject, secs, note)
        syncClient.pushPaperStudyToWindows(subject, secs, note)
        syncClient.syncOnce(allowDiscoveryFallback = false)
        showToast("Logged ${LockEngine.formatHm(secs)} paper work!")
    }

    fun runAiReview(tone: String) = viewModelScope.launch {
        _aiLoading.value = true
        repo.runGeminiDailyReview(tone)
            .onSuccess { _aiReviewText.value = it }
            .onFailure { _aiReviewText.value = "Error running AI Review: ${it.message}" }
        _aiLoading.value = false
    }
}
