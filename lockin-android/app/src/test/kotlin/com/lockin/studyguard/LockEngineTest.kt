package com.lockin.studyguard

import com.lockin.studyguard.data.ALL_OTHER_APPS_TOKEN
import com.lockin.studyguard.data.APP_REMOVAL_COOLDOWN_SECS
import com.lockin.studyguard.data.ActiveLocks
import com.lockin.studyguard.data.ActivePaperSession
import com.lockin.studyguard.data.AppTriggerRule
import com.lockin.studyguard.data.FIXED_PAPER_DURATION_SECS
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.LockInState
import com.lockin.studyguard.data.MealBreakState
import com.lockin.studyguard.data.SyncMode
import com.lockin.studyguard.data.SyncedWindowsSnapshot
import com.lockin.studyguard.data.UNFLIP_PENALTY_SECS
import com.lockin.studyguard.data.WindowsActiveTargetMirror
import com.lockin.studyguard.data.WindowsSyncConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockEngineTest {

    private val selfPkg = "com.lockin.studyguard"
    private val launchers = setOf("com.sec.android.app.launcher")

    @Test
    fun appRemovalCooldownIsFiveMinutes() {
        assertEquals(300L, APP_REMOVAL_COOLDOWN_SECS)
    }

    @Test
    fun standaloneTabletAppRuleBlocksTargetAppsAndProtectsTriggerApp() {
        val now = 1_750_000_000L
        val state = LockInState(
            appTriggers = listOf(
                AppTriggerRule(
                    id = "1",
                    triggerApp = "com.samsung.android.app.notes",
                    triggerLabel = "Samsung Notes",
                    durationMinutes = 45,
                    enabled = true,
                    blockedApps = listOf("com.instagram.android", "com.zhiliaoapp.musically"),
                    includeGlobalLists = false,
                    activeUntil = now + 2000L,
                )
            ),
            windowsSync = WindowsSyncConfig(enabled = false, syncMode = SyncMode.STANDALONE),
        )

        // Blocked app is intercepted
        val ig = LockEngine.computeActiveBlockForPackage(
            state, "com.instagram.android", "Instagram", now, selfPkg, launchers
        )
        assertTrue(ig.blocked)
        assertFalse(ig.fromWindows)

        // Active study app itself is never blocked
        val notes = LockEngine.computeActiveBlockForPackage(
            state, "com.samsung.android.app.notes", "Samsung Notes", now, selfPkg, launchers
        )
        assertFalse(notes.blocked)

        // Unrelated app is allowed
        val calc = LockEngine.computeActiveBlockForPackage(
            state, "com.sec.android.app.popupcalculator", "Calculator", now, selfPkg, launchers
        )
        assertFalse(calc.blocked)
    }

    @Test
    fun windowsSyncedScriptMapsWindowsAppsToAndroidPackagesAutomatically() {
        val now = 1_750_000_000L
        val state = LockInState(
            windowsSync = WindowsSyncConfig(
                enabled = true,
                autoConnect = true,
                syncMode = SyncMode.MIRROR_WINDOWS,
                enforceWindowsRules = true,
            ),
            windowsSnapshot = SyncedWindowsSnapshot(
                connected = true,
                hostname = "STUDY-PC",
                hostIp = "192.168.1.20",
                lastSyncEpochSec = now - 5L,
                appFocusActive = true,
                appFocusUntil = now + 1800L,
                activeBlockedTargets = listOf(
                    WindowsActiveTargetMirror("WhatsApp", now + 1800L, "FOXITPDFEDITOR.EXE LOCK"),
                    WindowsActiveTargetMirror("discord.exe", now + 1800L, "FOXITPDFEDITOR.EXE LOCK"),
                ),
            ),
        )

        val wa = LockEngine.computeActiveBlockForPackage(
            state, "com.whatsapp", "WhatsApp", now, selfPkg, launchers
        )
        assertTrue(wa.blocked)
        assertTrue(wa.fromWindows)

        val discord = LockEngine.computeActiveBlockForPackage(
            state, "com.discord", "Discord", now, selfPkg, launchers
        )
        assertTrue(discord.blocked)
        assertTrue(discord.fromWindows)
    }

    @Test
    fun allOtherAppsWildcardAndMealBreakBehavior() {
        val now = 1_750_000_000L
        val state = LockInState(
            appTriggers = listOf(
                AppTriggerRule(
                    id = "2",
                    triggerApp = "com.adobe.reader",
                    triggerLabel = "Adobe Acrobat",
                    durationMinutes = 30,
                    blockedApps = listOf(ALL_OTHER_APPS_TOKEN),
                    activeUntil = now + 900L,
                )
            ),
            locks = ActiveLocks(alFocusUntil = now + 900L, alFocusSource = "Physics Revision"),
        )

        assertTrue(
            LockEngine.computeActiveBlockForPackage(
                state, "com.netflix.mediaclient", "Netflix", now, selfPkg, launchers
            ).blocked
        )
        // Launcher & Settings stay protected
        assertFalse(
            LockEngine.computeActiveBlockForPackage(
                state, "com.sec.android.app.launcher", "One UI Home", now, selfPkg, launchers
            ).blocked
        )

        // Active Meal Break unlocks everything cleanly
        val mealState = state.copy(mealBreak = MealBreakState(activeUntil = now + 600L))
        assertFalse(
            LockEngine.computeActiveBlockForPackage(
                mealState, "com.netflix.mediaclient", "Netflix", now, selfPkg, launchers
            ).blocked
        )
    }

    @Test
    fun subjectClassificationMatchesAlSubjects() {
        assertEquals("combined_maths", LockEngine.classifySubject("Combined Maths Integration 2026"))
        assertEquals("physics", LockEngine.classifySubject("GCE A/L Physics Rotational Motion"))
        assertEquals("ict", LockEngine.classifySubject("A/L ICT Karnaugh Map and Logic Gates"))
    }

    @Test
    fun fixedTwoHourPaperAddsUnflippedTimePlusFiveMinutesPenalty() {
        assertEquals(7200L, FIXED_PAPER_DURATION_SECS)
        assertEquals(300L, UNFLIP_PENALTY_SECS)

        val t0 = 1_750_000_000L
        // Student completed 30m (1800s) face-down, then unflipped at t0 + 1800 (+300s base penalty)
        // and stayed unflipped for 120s (2m). Total penalty = 300 + 120 = 420s (7m).
        val session = ActivePaperSession(
            subject = "physics",
            startedAtEpochSec = t0,
            targetDurationSecs = FIXED_PAPER_DURATION_SECS,
            accumulatedSecs = 1800L,
            penaltySecs = UNFLIP_PENALTY_SECS,
            unflipCount = 1,
            unflippedAtEpochSec = t0 + 1800L,
            lastTickEpochSec = t0 + 1800L,
            paused = true,
        )
        val now = t0 + 1800L + 120L
        assertEquals(7200L + 420L, session.totalRequiredSecs(now))
        assertEquals((7200L + 420L) - 1800L, session.remainingSecs(now))
    }

    @Test
    fun youtubePhysicsIctAndCombinedMathsTitlesTriggerStudyMode() {
        val cfg = com.lockin.studyguard.data.AlStudyConfig()
        assertTrue(LockEngine.matchesAlStudyText("2025 A/L Physics Gravitational Field Past Paper Discussion", cfg))
        assertTrue(LockEngine.matchesAlStudyText("Combined Maths Integration by Parts Pure Paper 1", cfg))
        assertTrue(LockEngine.matchesAlStudyText("A/L ICT Karnaugh Map and SQL Normalization 3NF", cfg))
        assertTrue(LockEngine.matchesAlStudyText("භෞතික විද්‍යාව යාන්ත්‍ර විද්‍යාව 2026 Revision", cfg))
        assertFalse(LockEngine.matchesAlStudyText("GTA 5 Funny Moments Highlights Episode 12", cfg))
    }
}
