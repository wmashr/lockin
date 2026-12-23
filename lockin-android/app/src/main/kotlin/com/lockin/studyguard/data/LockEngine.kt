package com.lockin.studyguard.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

object LockEngine {

    private val DATE_FMT = DateTimeFormatter.ISO_LOCAL_DATE

    private val PROTECTED_SYSTEM_PREFIXES = listOf(
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.emergency",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.inputmethod",
        "com.google.android.inputmethod",
        "com.samsung.android.honeyboard",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
    )

    // Smart cross-device mapping from Windows LockIn app names -> Android package hints
    private val WINDOWS_TO_ANDROID_PACKAGES: Map<String, List<String>> = mapOf(
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "instagram" to listOf("com.instagram.android", "com.instagram.lite"),
        "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "youtube" to listOf("com.google.android.youtube", "app.revanced.android.youtube"),
        "discord" to listOf("com.discord"),
        "telegram" to listOf("org.telegram.messenger", "org.telegram.plus", "com.auragram", "com.cleargram"),
        "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
        "messenger" to listOf("com.facebook.orca", "com.facebook.mlite"),
        "twitter" to listOf("com.twitter.android"),
        "x" to listOf("com.twitter.android"),
        "reddit" to listOf("com.reddit.frontpage"),
        "snapchat" to listOf("com.snapchat.android"),
        "spotify" to listOf("com.spotify.music"),
        "netflix" to listOf("com.netflix.mediaclient"),
        "twitch" to listOf("tv.twitch.android.app"),
        "chrome" to listOf("com.android.chrome"),
        "brave" to listOf("com.brave.browser"),
        "edge" to listOf("com.microsoft.emmx"),
        "firefox" to listOf("org.mozilla.firefox"),
        "roblox" to listOf("com.roblox.client"),
        "pubg" to listOf("com.tencent.ig", "com.pubg.imobile"),
        "freefire" to listOf("com.dts.freefireth", "com.dts.freefiremax"),
        "cod" to listOf("com.activision.callofduty.shooter"),
        "valorant" to listOf("com.riotgames.league.wildrift"),
        "steam" to listOf("com.valvesoftware.android.steam.community"),
        "xbox" to listOf("com.microsoft.xboxone.smartglass"),
        "primevideo" to listOf("com.amazon.avod.thirdpartyclient"),
        "pinterest" to listOf("com.pinterest"),
        "threads" to listOf("com.instagram.barcelona"),
    )

    fun nowEpochSec(): Long = System.currentTimeMillis() / 1000L

    fun todayDateKey(): String = LocalDate.now().format(DATE_FMT)

    fun currentHourOfDay(): Int =
        Instant.now().atZone(ZoneId.systemDefault()).hour.coerceIn(0, 23)

    fun daysUntilExam(examDateStr: String): Long {
        return try {
            val target = LocalDate.parse(examDateStr.trim(), DATE_FMT)
            val today = LocalDate.now()
            ChronoUnit.DAYS.between(today, target).coerceAtLeast(0L)
        } catch (_: Exception) {
            0L
        }
    }

    fun isMealBreakActive(state: LockInState, now: Long): Boolean {
        if (state.mealBreak.activeUntil > now) return true
        if (isWindowsSyncEffective(state, now) && state.windowsSync.syncMealBreaks) {
            if (state.windowsSnapshot.mealBreakActive && state.windowsSnapshot.mealBreakUntil > now) {
                return true
            }
        }
        return false
    }

    fun mealBreakRemainingSecs(state: LockInState, now: Long): Long {
        val local = (state.mealBreak.activeUntil - now).coerceAtLeast(0L)
        val win = if (isWindowsSyncEffective(state, now) && state.windowsSync.syncMealBreaks) {
            (state.windowsSnapshot.mealBreakUntil - now).coerceAtLeast(0L)
        } else {
            0L
        }
        return maxOf(local, win)
    }

    fun mealBreaksLeftToday(state: LockInState): Int {
        val today = todayDateKey()
        return if (state.mealBreak.date != today) {
            MEAL_BREAKS_PER_DAY
        } else {
            (MEAL_BREAKS_PER_DAY - state.mealBreak.usedToday).coerceAtLeast(0)
        }
    }

    fun isWindowsSyncEffective(state: LockInState, now: Long): Boolean {
        if (!state.windowsSync.enabled || state.windowsSync.syncMode == SyncMode.STANDALONE) {
            return false
        }
        val snap = state.windowsSnapshot
        // Keep honoring synced locks for up to 3 minutes if Wi-Fi momentarily blips
        return snap.lastSyncEpochSec > 0L && (now - snap.lastSyncEpochSec) <= 180L
    }

    fun effectiveAlFocusRemaining(state: LockInState, now: Long): Long {
        val local = (state.locks.alFocusUntil - now).coerceAtLeast(0L)
        val win = if (isWindowsSyncEffective(state, now) && state.windowsSync.enforceWindowsRules) {
            (state.windowsSnapshot.alFocusUntil - now).coerceAtLeast(0L)
        } else {
            0L
        }
        return maxOf(local, win)
    }

    fun effectiveAppFocusRemaining(state: LockInState, now: Long): Long {
        var maxUntil = state.locks.appFocusUntil
        for (rule in state.appTriggers) {
            if (rule.enabled && rule.activeUntil > maxUntil) {
                maxUntil = rule.activeUntil
            }
        }
        if (isWindowsSyncEffective(state, now) && state.windowsSync.enforceWindowsRules) {
            if (state.windowsSnapshot.appFocusUntil > maxUntil) {
                maxUntil = state.windowsSnapshot.appFocusUntil
            }
            for (r in state.windowsSnapshot.windowsRules) {
                if (r.enabled && r.activeUntil > maxUntil) {
                    maxUntil = r.activeUntil
                }
            }
        }
        return (maxUntil - now).coerceAtLeast(0L)
    }

    fun isAllOtherAppsRule(rule: String): Boolean {
        val r = rule.trim().lowercase()
        return r == "all other apps" || r == "all apps" || r == "*"
    }

    fun isProtectedPackage(
        packageName: String,
        selfPackage: String,
        launcherPackages: Set<String>,
    ): Boolean {
        if (packageName.isBlank()) return true
        if (packageName == selfPackage) return true
        if (launcherPackages.contains(packageName)) return true
        return PROTECTED_SYSTEM_PREFIXES.any { packageName.startsWith(it) }
    }

    /**
     * Checks whether a Windows app rule name (e.g. "WhatsApp", "discord.exe", "Instagram", "All Other Apps")
     * matches an Android package/label, considering user overrides, built-in package aliases, and fuzzy matching.
     */
    fun matchesWindowsAppRule(
        windowsRule: String,
        androidPackage: String,
        androidLabel: String,
        customMap: Map<String, List<String>>,
    ): Boolean {
        val cleanRule = windowsRule.trim().lowercase().removeSuffix(".exe")
        if (cleanRule.isEmpty()) return false

        // 1. User explicit mapping override
        val mapped = customMap[windowsRule.trim().lowercase()]
            ?: customMap[cleanRule]
        if (!mapped.isNullOrEmpty()) {
            return mapped.any { it.equals(androidPackage, ignoreCase = true) }
        }

        // 2. Built-in cross-platform mapping (WhatsApp, Discord, Instagram, TikTok, etc.)
        val compactRule = compactAlnum(cleanRule)
        for ((key, pkgs) in WINDOWS_TO_ANDROID_PACKAGES) {
            if (compactRule == key || compactRule.contains(key)) {
                if (pkgs.any { androidPackage.equals(it, ignoreCase = true) || androidPackage.startsWith("$it.") }) {
                    return true
                }
            }
        }

        // 3. Fuzzy match against Android app label or package segments
        val compactLabel = compactAlnum(androidLabel)
        val compactPkg = compactAlnum(androidPackage)
        if (compactRule.length >= 4) {
            if (compactLabel == compactRule || compactLabel.contains(compactRule)) return true
            if (compactPkg.contains(compactRule)) return true
        }
        return false
    }

    /**
     * Core blocking decision engine evaluated whenever any foreground app appears on the tablet.
     * Combines:
     *  - Active Meal Break (unlocks everything cleanly)
     *  - Strict Multi-Day Locked Apps (always blocked until deadline)
     *  - Local Android App-Trigger Rules ("if focused on Study App X -> block Y for N min after close")
     *  - Local A/L Study Mode Lock -> blocks Android A/L Session Blocked Apps
     *  - Synced Windows App Rules & A/L Study Lock -> maps Windows rules to Android apps automatically!
     */
    fun computeActiveBlockForPackage(
        state: LockInState,
        packageName: String,
        appLabel: String,
        now: Long,
        selfPackage: String,
        launcherPackages: Set<String>,
    ): BlockDecision {
        if (isProtectedPackage(packageName, selfPackage, launcherPackages)) {
            return BlockDecision(blocked = false)
        }
        if (isMealBreakActive(state, now)) {
            return BlockDecision(blocked = false)
        }

        // Active trigger apps on Android must never block themselves while running
        val activeLocalTriggers = state.appTriggers
            .filter { it.enabled && it.activeUntil > now }
        val isActiveTriggerApp = activeLocalTriggers.any {
            it.triggerApp.equals(packageName, ignoreCase = true)
        }

        var best: BlockDecision? = null
        fun consider(candidate: BlockDecision) {
            if (best == null || candidate.untilEpochSec > best!!.untilEpochSec) {
                best = candidate
            }
        }

        // 1. Strict Multi-Day App Blocker
        for (strict in state.strictBlockedApps) {
            if (strict.lockedUntil > now && strict.packageName.equals(packageName, ignoreCase = true)) {
                consider(
                    BlockDecision(
                        blocked = true,
                        lockLabel = "STRICT MULTI-DAY LOCK",
                        reasonDetail = "${strict.label} is strictly locked until the countdown ends.",
                        untilEpochSec = strict.lockedUntil,
                        fromWindows = false,
                        blockedPackage = packageName,
                        blockedAppLabel = appLabel.ifBlank { strict.label },
                    )
                )
            }
        }

        // 2. Local Android App-Trigger Rules ("Scripts")
        if (!isActiveTriggerApp) {
            for (rule in activeLocalTriggers) {
                val matchesDirect = rule.blockedApps.any { target ->
                    if (isAllOtherAppsRule(target)) {
                        true
                    } else {
                        target.equals(packageName, ignoreCase = true)
                    }
                }
                val matchesGlobal = (rule.includeGlobalLists || rule.blockedApps.isEmpty()) &&
                    state.focusBlockedApps.any { it.equals(packageName, ignoreCase = true) }

                if (matchesDirect || matchesGlobal) {
                    consider(
                        BlockDecision(
                            blocked = true,
                            lockLabel = "${rule.triggerLabel.uppercase()} LOCK",
                            reasonDetail = "Tablet focus rule triggered by ${rule.triggerLabel}",
                            untilEpochSec = rule.activeUntil,
                            fromWindows = false,
                            blockedPackage = packageName,
                            blockedAppLabel = appLabel.ifBlank { packageName },
                        )
                    )
                }
            }
        }

        // 3. Local A/L Study Mode Lock
        if (state.locks.alFocusUntil > now && !isActiveTriggerApp) {
            val isYoutube = packageName == "com.google.android.youtube"
            val inGlobal = state.focusBlockedApps.any { it.equals(packageName, ignoreCase = true) }
            // Keep YouTube allowed if A/L Study Mode is monitoring YouTube for A/L videos (Shorts guarded separately)
            if (inGlobal && !(isYoutube && state.alStudy.detectYoutubeAlVideos)) {
                consider(
                    BlockDecision(
                        blocked = true,
                        lockLabel = "A/L STUDY LOCK",
                        reasonDetail = state.locks.alFocusSource.ifBlank { "A/L Study Mode active on Tablet" },
                        untilEpochSec = state.locks.alFocusUntil,
                        fromWindows = false,
                        blockedPackage = packageName,
                        blockedAppLabel = appLabel.ifBlank { packageName },
                    )
                )
            }
        }

        // 4. Synced Windows Rules & Focus Locks (Auto-Connect Companion Mode)
        if (isWindowsSyncEffective(state, now) && state.windowsSync.enforceWindowsRules && !isActiveTriggerApp) {
            val snap = state.windowsSnapshot
            val pcName = snap.hostname.ifBlank { "Windows PC" }

            // 4a. Specific active blocked targets reported by Windows LockIn
            for (target in snap.activeBlockedTargets) {
                if (target.until <= now) continue
                val matched = if (isAllOtherAppsRule(target.appRule)) {
                    true
                } else {
                    matchesWindowsAppRule(
                        windowsRule = target.appRule,
                        androidPackage = packageName,
                        androidLabel = appLabel,
                        customMap = state.windowsSync.customWinAppMap,
                    )
                }
                if (matched) {
                    consider(
                        BlockDecision(
                            blocked = true,
                            lockLabel = "WINDOWS · ${target.lockLabel}",
                            reasonDetail = "Auto-synced from $pcName (${target.appRule})",
                            untilEpochSec = target.until,
                            fromWindows = true,
                            blockedPackage = packageName,
                            blockedAppLabel = appLabel.ifBlank { packageName },
                        )
                    )
                }
            }

            // 4b. When Windows is in A/L Study Lock OR App Focus Lock, also enforce tablet's own A/L Session Blocked Apps
            val winLockUntil = maxOf(
                if (snap.alFocusActive) snap.alFocusUntil else 0L,
                if (snap.appFocusActive) snap.appFocusUntil else 0L,
            )
            if (winLockUntil > now) {
                val inTabletGlobal = state.focusBlockedApps.any { it.equals(packageName, ignoreCase = true) }
                if (inTabletGlobal) {
                    val src = when {
                        snap.alFocusActive && snap.alFocusSource.isNotBlank() -> snap.alFocusSource
                        snap.appFocusActive && snap.appFocusSource.isNotBlank() -> snap.appFocusSource
                        else -> "Focus active on $pcName"
                    }
                    consider(
                        BlockDecision(
                            blocked = true,
                            lockLabel = "SYNCED FROM $pcName".uppercase(),
                            reasonDetail = src,
                            untilEpochSec = winLockUntil,
                            fromWindows = true,
                            blockedPackage = packageName,
                            blockedAppLabel = appLabel.ifBlank { packageName },
                        )
                    )
                }
            }
        }

        return best ?: BlockDecision(blocked = false)
    }

    fun matchesAlStudyText(text: String, config: AlStudyConfig): Boolean {
        val lower = text.lowercase()
        if (lower.isBlank()) return false
        if (config.whitelistedChannels.any { ch -> ch.isNotBlank() && lower.contains(ch.lowercase()) }) {
            return true
        }
        return config.keywords.any { kw -> kw.isNotBlank() && lower.contains(kw.lowercase()) }
    }

    fun classifySubject(text: String): String {
        val t = text.lowercase()
        val ictHits = listOf(
            "ict", "python", "sql", "database", "dbms", "logic gate", "boolean",
            "karnaugh", "k-map", "subnetting", "networking", "osi", "normalization",
            "algorithm", "binary", "hexadecimal", "cs50", "freecodecamp",
        )
        val physicsHits = listOf(
            "physics", "bhauthika", "mechanics", "optics", "waves", "thermodynamics",
            "gravitational", "electrostatics", "capacitors", "kirchhoff", "magnetic",
            "electronics", "transistor", "radiation", "nuclear", "amith pussella",
            "anuradha perera", "mahen jecob", "samitha rathnayake", "walter lewin",
        )
        val mathsHits = listOf(
            "combined maths", "pure maths", "applied maths", "ganithaya", "differentiation",
            "integration", "calculus", "trigonometry", "matrices", "vectors", "statics",
            "dynamics", "kinematics", "complex numbers", "probability", "3blue1brown",
        )
        return when {
            ictHits.any { t.contains(it) } -> "ict"
            physicsHits.any { t.contains(it) } -> "physics"
            mathsHits.any { t.contains(it) } -> "combined_maths"
            else -> "general_al"
        }
    }

    fun formatDuration(totalSecs: Long): String {
        val s = totalSecs.coerceAtLeast(0L)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) {
            String.format("%dh %02dm %02ds", h, m, sec)
        } else {
            String.format("%02dm %02ds", m, sec)
        }
    }

    fun formatHm(totalSecs: Long): String {
        val mins = (totalSecs.coerceAtLeast(0L) / 60L)
        val h = mins / 60
        val m = mins % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    private fun compactAlnum(s: String): String =
        s.filter { it.isLetterOrDigit() }.lowercase()
}
