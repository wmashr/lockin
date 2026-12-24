package com.lockin.studyguard.data

import kotlinx.serialization.Serializable

const val APP_REMOVAL_COOLDOWN_SECS: Long = 5 * 60L // 5 minutes
const val MEAL_BREAK_DURATION_SECS: Long = 20 * 60L // 20 minutes
const val MEAL_BREAKS_PER_DAY: Int = 3
const val WINDOWS_SERVICE_PORT: Int = 47831
const val WINDOWS_DISCOVERY_PORT: Int = 47832
const val ALL_OTHER_APPS_TOKEN: String = "All Other Apps"

@Serializable
enum class SyncMode {
    MIRROR_WINDOWS,   // Automatically enforce active Windows rules & A/L locks on this tablet
    BIDIRECTIONAL,    // Sync both ways: Windows locks tablet AND tablet focus locks Windows
    STANDALONE,       // 100% independent Android/tablet mode (no Windows connection)
}

@Serializable
data class AppTriggerRule(
    val id: String,
    val triggerApp: String,       // Android packageName (or friendly name)
    val triggerLabel: String,     // Display name (e.g. "Samsung Notes")
    val durationMinutes: Int = 45,
    val enabled: Boolean = true,
    val blockedApps: List<String> = emptyList(), // Package names or ALL_OTHER_APPS_TOKEN
    val includeGlobalLists: Boolean = true,
    val activeUntil: Long = 0L,   // Unix seconds
)

@Serializable
data class StrictBlockedApp(
    val packageName: String,
    val label: String,
    val addedAt: Long,
    val lockedUntil: Long,
)

@Serializable
data class AlStudyConfig(
    val enabled: Boolean = true,
    val durationMinutes: Int = 120,
    val blockShorts: Boolean = true,
    val detectYoutubeAlVideos: Boolean = true,
    val keywords: List<String> = defaultAlKeywords(),
    val whitelistedChannels: List<String> = defaultWhitelistedChannels(),
    val useGeminiApi: Boolean = false,
    val geminiApiKey: String = "",
    val geminiModel: String = "gemini-2.5-flash-lite",
)

@Serializable
data class ActiveLocks(
    val appFocusUntil: Long = 0L,
    val appFocusSource: String = "",
    val alFocusUntil: Long = 0L,
    val alFocusSource: String = "",
)

@Serializable
data class MealBreakState(
    val date: String = "",
    val usedToday: Int = 0,
    val activeUntil: Long = 0L,
)

@Serializable
data class SubjectSecs(
    val combinedMaths: Long = 0L,
    val physics: Long = 0L,
    val ict: Long = 0L,
    val generalAl: Long = 0L,
)

const val FIXED_PAPER_DURATION_SECS: Long = 2 * 3600L // Fixed 2-hour paper (120 min)
const val UNFLIP_PENALTY_SECS: Long = 5 * 60L // +5 min penalty on every unflip

@Serializable
data class ActivePaperSession(
    val subject: String = "physics",
    val note: String = "",
    val startedAtEpochSec: Long = 0L,
    val targetDurationSecs: Long = FIXED_PAPER_DURATION_SECS, // Fixed 2 hours by default
    val accumulatedSecs: Long = 0L,       // Verified face-down / active paper seconds
    val penaltySecs: Long = 0L,           // Total added from (unflipped time + 5m per unflip)
    val unflipCount: Int = 0,
    val unflippedAtEpochSec: Long = 0L,   // Non-zero while currently unflipped/picked up
    val lastTickEpochSec: Long = 0L,
    val lastCheckInEpochSec: Long = 0L,
    val paused: Boolean = false,
    val pauseReason: String = "",
    val checkInPendingSince: Long = 0L,   // Non-zero when 30-min check-in chime fired
    val startedByFlip: Boolean = false,
    val awaitingInitialFlip: Boolean = false,
) {
    /** Total required seconds including chosen paper target + all (unflipped + 5m) penalties */
    fun totalRequiredSecs(nowSec: Long): Long {
        val liveUnflip = if (unflippedAtEpochSec > 0L) (nowSec - unflippedAtEpochSec).coerceAtLeast(0L) else 0L
        return targetDurationSecs + penaltySecs + liveUnflip
    }

    /** Remaining countdown seconds until the paper is complete */
    fun remainingSecs(nowSec: Long): Long {
        val liveAccum = if (!paused && !awaitingInitialFlip && unflippedAtEpochSec == 0L) {
            (nowSec - lastTickEpochSec).coerceIn(0L, 60L)
        } else {
            0L
        }
        val verified = accumulatedSecs + liveAccum
        return (totalRequiredSecs(nowSec) - verified).coerceAtLeast(0L)
    }
}

@Serializable
data class PaperModesConfig(
    val flipToFocusEnabled: Boolean = false,
    val honestCheckInEnabled: Boolean = true,
    val checkInIntervalMinutes: Int = 30,
    val deskCameraPresenceEnabled: Boolean = false,
    val defaultPaperDurationMinutes: Int = 120,
)

@Serializable
data class DailyActivity(
    val focusSecs: Long = 0L,
    val alVideoSecs: Long = 0L,
    val studyAppSecs: Long = 0L,
    val paperSecs: Long = 0L,
    val distractionSecs: Long = 0L,
    val paperSessions: List<String> = emptyList(),
    val blockedAttempts: Long = 0L,
    val subjects: SubjectSecs = SubjectSecs(),
    val videosWatched: List<String> = emptyList(),
    val studyAppsUsed: Map<String, Long> = emptyMap(),
    val hourlyFocusSecs: List<Long> = List(24) { 0L },
) {
    /** Gross real verified working time: Active Screen + YouTube Playing + Paper Work */
    fun grossWorkingSecs(): Long = studyAppSecs + alVideoSecs + paperSecs

    /** Effective real working time with optional distraction time deduction */
    fun realWorkingSecs(deductDistractions: Boolean = false): Long {
        val gross = grossWorkingSecs()
        return if (deductDistractions) (gross - distractionSecs).coerceAtLeast(0L) else gross
    }
}

@Serializable
data class WindowsSyncConfig(
    val enabled: Boolean = true,
    val autoConnect: Boolean = true,
    val syncMode: SyncMode = SyncMode.MIRROR_WINDOWS,
    val savedHost: String = "",
    val savedPort: Int = WINDOWS_SERVICE_PORT,
    val savedHostname: String = "",
    val enforceWindowsRules: Boolean = true,
    val syncMealBreaks: Boolean = true,
    val syncQuotesAndExamDate: Boolean = true,
    // Optional custom mapping: Windows app rule name (lowercase) -> list of Android package names
    val customWinAppMap: Map<String, List<String>> = emptyMap(),
)

@Serializable
data class WindowsRuleMirror(
    val processName: String,
    val durationMinutes: Int,
    val enabled: Boolean,
    val blockedApps: List<String> = emptyList(),
    val blockedSites: List<String> = emptyList(),
    val includeGlobalLists: Boolean = true,
    val activeUntil: Long = 0L,
)

@Serializable
data class WindowsActiveTargetMirror(
    val appRule: String,
    val until: Long,
    val lockLabel: String,
)

@Serializable
data class SyncedWindowsSnapshot(
    val connected: Boolean = false,
    val hostname: String = "",
    val hostIp: String = "",
    val lastSyncEpochSec: Long = 0L,
    val serverOffsetSecs: Long = 0L,
    val appFocusActive: Boolean = false,
    val appFocusUntil: Long = 0L,
    val appFocusSource: String = "",
    val alFocusActive: Boolean = false,
    val alFocusUntil: Long = 0L,
    val alFocusSource: String = "",
    val mealBreakActive: Boolean = false,
    val mealBreakUntil: Long = 0L,
    val activeTriggerApps: List<String> = emptyList(),
    val activeBlockedTargets: List<WindowsActiveTargetMirror> = emptyList(),
    val windowsRules: List<WindowsRuleMirror> = emptyList(),
    val windowsFocusBlockedApps: List<String> = emptyList(),
    val windowsExamDate: String = "",
    val errorMessage: String = "",
)

@Serializable
data class LockInState(
    val darkMode: Boolean = false,
    val examDate: String = "2027-08-01",
    val appTriggers: List<AppTriggerRule> = emptyList(),
    val focusBlockedApps: List<String> = emptyList(), // Android package names
    val pendingAppRemovals: Map<String, Long> = emptyMap(), // packageName -> unlockAt unix sec (5 min)
    val strictBlockedApps: List<StrictBlockedApp> = emptyList(),
    val alStudy: AlStudyConfig = AlStudyConfig(),
    val locks: ActiveLocks = ActiveLocks(),
    val mealBreak: MealBreakState = MealBreakState(),
    val dailyActivity: Map<String, DailyActivity> = emptyMap(),
    val customQuotes: List<String> = defaultMotivationQuotes(),
    val windowsSync: WindowsSyncConfig = WindowsSyncConfig(),
    val windowsSnapshot: SyncedWindowsSnapshot = SyncedWindowsSnapshot(),
    val lastStudyAppPackage: String = "",
    val activePaperSession: ActivePaperSession? = null,
    val paperModes: PaperModesConfig = PaperModesConfig(),
    val deductDistractionTime: Boolean = false,
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean = false,
)

data class DiscoveredWindowsPc(
    val ip: String,
    val port: Int,
    val hostname: String,
    val version: String,
    val focusActive: Boolean,
    val lastSeenMs: Long,
)

data class BlockDecision(
    val blocked: Boolean,
    val lockLabel: String = "",
    val reasonDetail: String = "",
    val untilEpochSec: Long = 0L,
    val fromWindows: Boolean = false,
    val blockedPackage: String = "",
    val blockedAppLabel: String = "",
)

fun defaultMotivationQuotes(): List<String> = listOf(
    "Stay locked in. One distraction breaks 25 minutes of deep focus.",
    "A/L ranks are built in the quiet hours when everyone else scrolled.",
    "Close this app. Return to your notes and finish the chapter.",
    "Short-term comfort costs long-term results. Back to Combined Maths, Physics & ICT.",
    "Your future self is watching this exact decision.",
)

fun defaultWhitelistedChannels(): List<String> = listOf(
    "DP Education",
    "DP Education - A/L",
    "E-Thaksalawa",
    "NIE Sri Lanka",
    "Amith Pussella",
    "Anuradha Perera",
    "Mahen Jecob",
    "Ruwan Darshana",
    "Dushyantha Mahabaduge",
    "Samitha Rathnayake",
    "Sujith Liyanage",
    "Ravindu Bandaranayake",
    "Nilantha Jayasuriya",
    "ICT From A to Z",
    "Learn ICT",
    "A/L ICT Kuppiya",
    "Combined Maths Kuppiya",
    "Physics Kuppiya",
    "3Blue1Brown",
    "The Organic Chemistry Tutor",
    "Professor Leonard",
    "Khan Academy",
    "MIT OpenCourseWare",
    "Walter Lewin",
    "Computerphile",
    "CS50",
    "freeCodeCamp.org",
    "Neso Academy",
)

fun defaultAlKeywords(): List<String> = listOf(
    "a/l", "gce a/l", "gce al", "advanced level", "a level",
    "2025 a/l", "2026 a/l", "2027 a/l", "2028 a/l",
    "past paper", "marking scheme", "paper discussion", "revision class",
    "mcq discussion", "structured essay", "dp education", "e-thaksalawa",
    "combined maths", "pure maths", "applied maths", "differentiation", "integration",
    "calculus", "trigonometry", "complex numbers", "matrices", "vectors", "statics", "dynamics",
    "physics", "mechanics", "rotational motion", "optics", "waves", "thermodynamics",
    "gravitational field", "electrostatics", "current electricity", "electronics", "nuclear physics",
    "ict", "a/l ict", "logic gates", "boolean algebra", "karnaugh map", "sql", "normalization", "python",
)
