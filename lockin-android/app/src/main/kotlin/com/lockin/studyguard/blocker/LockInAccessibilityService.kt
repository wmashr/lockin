package com.lockin.studyguard.blocker

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.lockin.studyguard.LockInApplication
import com.lockin.studyguard.data.LockEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Instant, zero-latency foreground app monitor & study rule trigger.
 * - Detects when any configured Trigger Study App opens (anchoring its post-close cooldown timer).
 * - Detects YouTube A/L study videos & guards against YouTube Shorts during A/L Study Mode.
 * - Immediately intercepts blocked apps (from Tablet rules, A/L Study Mode, Strict Locks, OR synced Windows rules!)
 *   and displays the LockIn frosted-glass BlockOverlayActivity.
 */
class LockInAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastShieldLaunchMs = 0L
    private var lastYoutubeScanMs = 0L
    private var lastYoutubeShortBlockMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        LockInMonitorService.ensureRunning(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val ev = event ?: return
        val pkg = ev.packageName?.toString() ?: return
        if (pkg.isBlank() || pkg == packageName) return

        val app = application as? LockInApplication ?: return
        val repo = app.repository
        val installedRepo = app.installedApps
        val state = repo.state.value
        val now = LockEngine.nowEpochSec()

        when (ev.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                ActiveEngagementTracker.markForeground(pkg)
                handleForegroundPackage(pkg, app, now)
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> {
                ActiveEngagementTracker.markUserInteraction(pkg)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                if (pkg == "com.google.android.youtube" && state.alStudy.enabled) {
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastYoutubeScanMs >= 2500L) {
                        lastYoutubeScanMs = nowMs
                        inspectYoutubeWindow(app, now)
                    }
                }
            }
        }
    }

    private fun handleForegroundPackage(pkg: String, app: LockInApplication, now: Long) {
        val repo = app.repository
        val installedRepo = app.installedApps
        val state = repo.state.value
        val launchers = installedRepo.getLauncherPackages()

        if (LockEngine.isProtectedPackage(pkg, packageName, launchers)) return

        // 1. Check if this is a configured Trigger Study App on Android
        val matchingTrigger = state.appTriggers.firstOrNull {
            it.enabled && it.triggerApp.equals(pkg, ignoreCase = true)
        }
        if (matchingTrigger != null) {
            scope.launch {
                repo.triggerLocalAppFocus(pkg, now)
            }
            return
        }

        // 2. Evaluate all active blocking rules (Tablet rules + Strict locks + A/L Study + Synced Windows rules!)
        val label = installedRepo.getAppLabel(pkg)
        val decision = LockEngine.computeActiveBlockForPackage(
            state = state,
            packageName = pkg,
            appLabel = label,
            now = now,
            selfPackage = packageName,
            launcherPackages = launchers,
        )

        if (decision.blocked) {
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastShieldLaunchMs >= 700L) {
                lastShieldLaunchMs = nowMs
                scope.launch { repo.recordBlockedAttempt() }
                launchShield(
                    blockedPackage = pkg,
                    appLabel = decision.blockedAppLabel,
                    lockLabel = decision.lockLabel,
                    reasonDetail = decision.reasonDetail,
                    untilEpochSec = decision.untilEpochSec,
                    fromWindows = decision.fromWindows,
                )
            }
        }
    }

    private fun inspectYoutubeWindow(app: LockInApplication, now: Long) {
        val root = rootInActiveWindow ?: return
        val state = app.repository.state.value
        val alActive = LockEngine.effectiveAlFocusRemaining(state, now) > 0L
        val mealActive = LockEngine.isMealBreakActive(state, now)

        val collectedText = StringBuilder()
        var isShortsVisible = false

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 8) return
            val id = node.viewIdResourceName.orEmpty().lowercase()
            if (id.contains("reel_player") || id.contains("shorts_player") || id.contains("reel_recycler")) {
                isShortsVisible = true
            }
            val txt = node.text?.toString().orEmpty()
            if (txt.length in 4..140) {
                collectedText.append(' ').append(txt)
            }
            val desc = node.contentDescription?.toString().orEmpty()
            if (desc.length in 4..140 && !desc.equals(txt, ignoreCase = true)) {
                collectedText.append(' ').append(desc)
            }
            val count = node.childCount.coerceAtMost(20)
            for (i in 0 until count) {
                walk(node.getChild(i), depth + 1)
            }
        }

        try {
            walk(root, 0)
        } catch (_: Exception) {
            return
        }

        // Guard YouTube Shorts during active A/L Study Lock
        if (isShortsVisible && alActive && state.alStudy.blockShorts && !mealActive) {
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastYoutubeShortBlockMs >= 1500L) {
                lastYoutubeShortBlockMs = nowMs
                performGlobalAction(GLOBAL_ACTION_BACK)
                scope.launch { app.repository.recordBlockedAttempt() }
                launchShield(
                    blockedPackage = "com.google.android.youtube",
                    appLabel = "YouTube Shorts",
                    lockLabel = "A/L STUDY LOCK",
                    reasonDetail = "YouTube Shorts are blocked during A/L Study Mode.",
                    untilEpochSec = now + LockEngine.effectiveAlFocusRemaining(state, now),
                    fromWindows = false,
                )
            }
            return
        }

        // Auto-trigger A/L Study Mode if watching an A/L video on YouTube
        // (Time is only counted in LockInMonitorService while audio/video is genuinely PLAYING!)
        if (state.alStudy.detectYoutubeAlVideos && !isShortsVisible) {
            val textBlob = collectedText.toString()
            if (LockEngine.matchesAlStudyText(textBlob, state.alStudy)) {
                val snippet = textBlob.trim().take(80)
                ActiveEngagementTracker.markAlVideoConfirmed(snippet)
                scope.launch {
                    app.repository.startAlStudyFocus("YouTube A/L Video")
                }
            }
        }
    }

    private fun launchShield(
        blockedPackage: String,
        appLabel: String,
        lockLabel: String,
        reasonDetail: String,
        untilEpochSec: Long,
        fromWindows: Boolean,
    ) {
        val intent = Intent(this, BlockOverlayActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            putExtra(BlockOverlayActivity.EXTRA_PACKAGE, blockedPackage)
            putExtra(BlockOverlayActivity.EXTRA_APP_LABEL, appLabel)
            putExtra(BlockOverlayActivity.EXTRA_LOCK_LABEL, lockLabel)
            putExtra(BlockOverlayActivity.EXTRA_REASON, reasonDetail)
            putExtra(BlockOverlayActivity.EXTRA_UNTIL_SEC, untilEpochSec)
            putExtra(BlockOverlayActivity.EXTRA_FROM_WINDOWS, fromWindows)
        }
        runCatching { startActivity(intent) }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
