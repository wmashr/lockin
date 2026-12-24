package com.lockin.studyguard.blocker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.lockin.studyguard.LockInApplication
import com.lockin.studyguard.MainActivity
import com.lockin.studyguard.R
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.SyncMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Persistent Foreground Service that ensures:
 *  1. Active locks, trigger timers & Windows LAN Auto-Connect survive tablet reboots and background idle.
 *  2. UsageStatsManager fallback detects foreground apps even if Accessibility is momentarily off.
 *  3. Study analytics ticks (every 15s) and live lock countdown notification stay accurate.
 */
class LockInMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var lastBlockedOverlayMs = 0L
    private var flipController: FlipToFocusController? = null
    private var deskCameraMonitor: CameraDeskPresenceMonitor? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("LockIn Focus Guard active"))
        initPaperSensors()
        startMonitorLoop()
    }

    private fun initPaperSensors() {
        val app = application as LockInApplication
        deskCameraMonitor = CameraDeskPresenceMonitor(this)
        flipController = FlipToFocusController(
            context = this,
            onFlippedFaceDown = {
                scope.launch {
                    val st = app.repository.state.value
                    if (!st.paperModes.flipToFocusEnabled) return@launch
                    val active = st.activePaperSession
                    if (active == null) {
                        val durSecs = (st.paperModes.defaultPaperDurationMinutes.coerceIn(5, 600)) * 60L
                        app.repository.startPaperSession(
                            subject = "physics",
                            note = "Flip Paper (${LockEngine.formatHm(durSecs)})",
                            alsoLockApps = true,
                            startedByFlip = true,
                            fixedDurationSecs = durSecs,
                        )
                    } else if (active.paused || active.unflippedAtEpochSec > 0L) {
                        // Flipping back down resumes and locks in (unflipped time + 5m) penalty!
                        app.repository.resumePaperFromUnflip()
                    }
                }
            },
            onPickedUpFaceUp = {
                scope.launch {
                    val st = app.repository.state.value
                    val active = st.activePaperSession ?: return@launch
                    if (st.paperModes.flipToFocusEnabled && active.unflippedAtEpochSec == 0L) {
                        // Unflipping adds +5m penalty immediately + starts counting unflipped time!
                        app.repository.markPaperUnflipped()
                    }
                }
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startMonitorLoop() {
        val app = application as LockInApplication
        val repo = app.repository
        val installedRepo = app.installedApps
        val syncClient = app.windowsSyncClient

        scope.launch {
            repo.ensureLoaded()
            var tick = 0L

            while (isActive) {
                val now = LockEngine.nowEpochSec()
                val state = repo.state.value

                // 0. Manage Flip-to-Focus & Optional On-Device Desk Presence Camera
                if (state.paperModes.flipToFocusEnabled) {
                    flipController?.start()
                } else {
                    flipController?.stop()
                }

                val paperRunning = state.activePaperSession != null && !state.activePaperSession.paused
                if (paperRunning && state.paperModes.deskCameraPresenceEnabled) {
                    deskCameraMonitor?.start()
                } else if (state.activePaperSession == null || !state.paperModes.deskCameraPresenceEnabled) {
                    deskCameraMonitor?.stop()
                }

                // Tick active Paper Study timer + 30-min Honest Check-In chime
                if (state.activePaperSession != null) {
                    val present = deskCameraMonitor?.studentPresent?.value ?: true
                    val fireChime = repo.tickActivePaperSession(now, deskPresenceOk = present)
                    if (fireChime) {
                        fireHonestCheckInChime()
                    }
                }

                // 1. Periodic Windows LAN Auto-Sync (every ~4.5s when enabled & not Standalone)
                if (state.windowsSync.enabled && state.windowsSync.syncMode != SyncMode.STANDALONE) {
                    if (tick % 3L == 0L) {
                        val allowDiscovery = tick % 12L == 0L
                        runCatching { syncClient.syncOnce(allowDiscoveryFallback = allowDiscovery) }
                    }
                }

                // 2. Check current foreground app (UsageStats + Accessibility)
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                val screenOn = pm?.isInteractive ?: true
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val audioPlaying = audioManager?.isMusicActive ?: false

                var fgPkg: String? = null
                if (PermissionsHelper.isUsageStatsGranted(this@LockInMonitorService)) {
                    fgPkg = queryForegroundPackage()
                }
                if (fgPkg.isNullOrBlank()) {
                    fgPkg = ActiveEngagementTracker.lastForegroundPackage.ifBlank { null }
                }

                var engagedStudyLabel: String? = null
                var playingYoutubeAlTitle: String? = null
                var inDistractionApp = false

                if (screenOn && !fgPkg.isNullOrBlank() && fgPkg != packageName) {
                    val label = installedRepo.getAppLabel(fgPkg)
                    val triggerRule = state.appTriggers.firstOrNull {
                        it.enabled && it.triggerApp.equals(fgPkg, ignoreCase = true)
                    }

                    // Anchor post-close lock timer when a trigger study app is open
                    if (triggerRule != null) {
                        repo.triggerLocalAppFocus(fgPkg, now)
                    }

                    // Check if YouTube is ACTUALLY PLAYING (audio active + foreground + confirmed A/L video/live stream)
                    val isYoutube = fgPkg == "com.google.android.youtube" || fgPkg == "app.revanced.android.youtube"
                    if (isYoutube && audioPlaying) {
                        val alModeActive = LockEngine.effectiveAlFocusRemaining(state, now) > 0L
                        if (ActiveEngagementTracker.hasRecentAlVideo(windowMs = 600_000L) || alModeActive || triggerRule != null) {
                            playingYoutubeAlTitle = ActiveEngagementTracker.lastConfirmedAlVideoTitle
                                .ifBlank { state.locks.alFocusSource }
                                .ifBlank { "A/L Study Video" }
                            // Keep A/L Study lock anchored while playing so full duration counts down AFTER closing YouTube
                            repo.startAlStudyFocus(playingYoutubeAlTitle)
                        }
                    } else if (triggerRule != null || ActiveEngagementTracker.isLikelyPdfOrStudyReader(fgPkg, label)) {
                        // Count PDF / Study app ONLY if the user genuinely scrolled, tapped, or wrote within the last 60s!
                        if (ActiveEngagementTracker.wasRecentlyInteracting(fgPkg, windowMs = 60_000L)) {
                            engagedStudyLabel = triggerRule?.triggerLabel ?: label
                        }
                    } else {
                        // Check if user is actively using a non-study / distraction app (WhatsApp, IG, TikTok, Games, etc.)
                        val isInBlocked = state.focusBlockedApps.any { it.equals(fgPkg, ignoreCase = true) }
                        val lower = "$fgPkg $label".lowercase()
                        val commonDistraction = listOf(
                            "whatsapp", "instagram", "musically", "tiktok", "facebook", "orca",
                            "snapchat", "discord", "telegram", "reddit", "netflix", "twitch",
                            "twitter", "roblox", "pubg", "freefire", "callofduty", "clash",
                        ).any { lower.contains(it) }
                        if (isInBlocked || commonDistraction) {
                            inDistractionApp = true
                        }
                    }

                    // Fallback app blocking check when not a trigger app
                    if (triggerRule == null) {
                        val launchers = installedRepo.getLauncherPackages()
                        val decision = LockEngine.computeActiveBlockForPackage(
                            state = state,
                            packageName = fgPkg,
                            appLabel = label,
                            now = now,
                            selfPackage = packageName,
                            launcherPackages = launchers,
                        )
                        if (decision.blocked) {
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastBlockedOverlayMs >= 1500L) {
                                lastBlockedOverlayMs = nowMs
                                repo.recordBlockedAttempt()
                                val shield = Intent(this@LockInMonitorService, BlockOverlayActivity::class.java).apply {
                                    addFlags(
                                        Intent.FLAG_ACTIVITY_NEW_TASK or
                                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                                    )
                                    putExtra(BlockOverlayActivity.EXTRA_PACKAGE, fgPkg)
                                    putExtra(BlockOverlayActivity.EXTRA_APP_LABEL, decision.blockedAppLabel)
                                    putExtra(BlockOverlayActivity.EXTRA_LOCK_LABEL, decision.lockLabel)
                                    putExtra(BlockOverlayActivity.EXTRA_REASON, decision.reasonDetail)
                                    putExtra(BlockOverlayActivity.EXTRA_UNTIL_SEC, decision.untilEpochSec)
                                    putExtra(BlockOverlayActivity.EXTRA_FROM_WINDOWS, decision.fromWindows)
                                }
                                runCatching { startActivity(shield) }
                            }
                        }
                    }
                }

                // 3. Record REAL verified study analytics every 10 ticks (~15s):
                //    - YouTube ONLY when audio/video is actively playing
                //    - PDF / Study apps ONLY when user actively scrolled/tapped/wrote within the last 60s
                //    - Non-study distraction apps (WhatsApp, IG, Games...) recorded for optional deduction
                if (tick > 0L && tick % 10L == 0L) {
                    if (playingYoutubeAlTitle != null) {
                        repo.recordAlVideoDetected(playingYoutubeAlTitle)
                    } else if (engagedStudyLabel != null) {
                        repo.recordStudyTick(focusActive = true, activeStudyAppLabel = engagedStudyLabel, deltaSecs = 15L)
                    } else if (inDistractionApp) {
                        repo.recordDistractionTick(15L)
                    }
                }

                // 4. Refresh compact status notification every ~4.5s
                if (tick % 3L == 0L) {
                    updateStatusNotification(repo.state.value, now)
                }

                tick += 1L
                delay(1500L)
            }
        }
    }

    private fun queryForegroundPackage(): String? {
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val end = System.currentTimeMillis()
        val begin = end - 12_000L
        return try {
            val events = usm.queryEvents(begin, end)
            val event = UsageEvents.Event()
            var latestPkg: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                    event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
                ) {
                    latestPkg = event.packageName
                }
            }
            latestPkg
        } catch (_: Exception) {
            null
        }
    }

    private fun updateStatusNotification(state: com.lockin.studyguard.data.LockInState, now: Long) {
        val alRem = LockEngine.effectiveAlFocusRemaining(state, now)
        val appRem = LockEngine.effectiveAppFocusRemaining(state, now)
        val mealRem = LockEngine.mealBreakRemainingSecs(state, now)

        val syncTag = when {
            state.windowsSync.syncMode == SyncMode.STANDALONE || !state.windowsSync.enabled -> "Standalone"
            state.windowsSnapshot.connected -> "Synced · ${state.windowsSnapshot.hostname.ifBlank { "Windows" }}"
            else -> "Searching Windows PC"
        }

        val status = when {
            mealRem > 0L -> "Meal Break ${LockEngine.formatDuration(mealRem)} · $syncTag"
            alRem > 0L -> "A/L Study Lock ${LockEngine.formatDuration(alRem)} · $syncTag"
            appRem > 0L -> "App Focus Lock ${LockEngine.formatDuration(appRem)} · $syncTag"
            else -> "Guard Ready · $syncTag"
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(status))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "LockIn Focus Guard",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows live focus lock countdown and Windows companion sync status."
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LockIn Study Guard")
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    private fun fireHonestCheckInChime() {
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(applicationContext, uri)?.play()
        }
        val openIntent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this,
            2,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val chId = "lockin_checkin_channel"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(chId, "LockIn Paper Check-In", NotificationManager.IMPORTANCE_HIGH)
        )
        val notif = NotificationCompat.Builder(this, chId)
            .setContentTitle("Still writing on paper?")
            .setContentText("Tap LockIn within 3 min to confirm your Paper Study session.")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(47839, notif)
    }

    override fun onDestroy() {
        flipController?.stop()
        deskCameraMonitor?.stop()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "lockin_guard_channel"
        private const val NOTIFICATION_ID = 47831

        fun ensureRunning(context: Context) {
            val intent = Intent(context, LockInMonitorService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }
    }
}
