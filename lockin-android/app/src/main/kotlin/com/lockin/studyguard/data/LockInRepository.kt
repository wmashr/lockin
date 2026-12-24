package com.lockin.studyguard.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

private val Context.lockInDataStore: DataStore<Preferences> by preferencesDataStore(name = "lockin_state_store")

class LockInRepository(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }
    private val stateKey = stringPreferencesKey("state_json_v1")
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(LockInState())
    val state: StateFlow<LockInState> = _state.asStateFlow()

    @Volatile
    private var initialized = false

    @Volatile
    var pendingBlockedAttemptsForWindows: Long = 0L

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    init {
        scope.launch { ensureLoaded() }
    }

    suspend fun ensureLoaded() {
        if (initialized) return
        mutex.withLock {
            if (initialized) return
            val prefs = context.lockInDataStore.data.first()
            val raw = prefs[stateKey]
            if (!raw.isNullOrBlank()) {
                runCatching {
                    val loaded = json.decodeFromString<LockInState>(raw)
                    // Clear legacy always-on flipToFocusEnabled so the sensor NEVER auto-starts paper mode randomly
                    _state.value = loaded.copy(
                        paperModes = loaded.paperModes.copy(flipToFocusEnabled = false)
                    )
                }
            }
            initialized = true
        }
    }

    suspend fun update(transform: (LockInState) -> LockInState): LockInState {
        ensureLoaded()
        return mutex.withLock {
            val next = transform(_state.value)
            _state.value = next
            val encoded = json.encodeToString(next)
            context.lockInDataStore.edit { it[stateKey] = encoded }
            next
        }
    }

    suspend fun toggleDarkMode() {
        update { it.copy(darkMode = !it.darkMode) }
    }

    suspend fun setExamDate(dateStr: String): Result<Unit> {
        val clean = dateStr.trim()
        if (!Regex("""\d{4}-\d{2}-\d{2}""").matches(clean)) {
            return Result.failure(IllegalArgumentException("Use YYYY-MM-DD format"))
        }
        update { it.copy(examDate = clean) }
        return Result.success(Unit)
    }

    suspend fun upsertAppRule(
        triggerPackage: String,
        triggerLabel: String,
        durationMinutes: Int,
        blockedApps: List<String>,
        includeGlobalLists: Boolean,
    ): Result<Unit> {
        val cleanPkg = triggerPackage.trim()
        if (cleanPkg.isEmpty()) return Result.failure(IllegalArgumentException("Select a trigger app"))
        val cleanDuration = durationMinutes.coerceIn(1, 24 * 60)
        val cleanBlocked = blockedApps
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(cleanPkg, ignoreCase = true) }
            .distinct()

        update { st ->
            val existingIdx = st.appTriggers.indexOfFirst { it.triggerApp.equals(cleanPkg, ignoreCase = true) }
            val updatedList = st.appTriggers.toMutableList()
            if (existingIdx >= 0) {
                val old = updatedList[existingIdx]
                updatedList[existingIdx] = old.copy(
                    triggerLabel = triggerLabel.ifBlank { old.triggerLabel },
                    durationMinutes = cleanDuration,
                    enabled = true,
                    blockedApps = cleanBlocked,
                    includeGlobalLists = includeGlobalLists,
                )
            } else {
                updatedList.add(
                    AppTriggerRule(
                        id = UUID.randomUUID().toString(),
                        triggerApp = cleanPkg,
                        triggerLabel = triggerLabel.ifBlank { cleanPkg },
                        durationMinutes = cleanDuration,
                        enabled = true,
                        blockedApps = cleanBlocked,
                        includeGlobalLists = includeGlobalLists,
                        activeUntil = 0L,
                    )
                )
            }
            st.copy(appTriggers = updatedList)
        }
        return Result.success(Unit)
    }

    suspend fun removeAppRule(triggerPackage: String): Result<Unit> {
        val now = LockEngine.nowEpochSec()
        val existing = _state.value.appTriggers.find { it.triggerApp.equals(triggerPackage, ignoreCase = true) }
            ?: return Result.success(Unit)
        if (existing.activeUntil > now) {
            return Result.failure(IllegalStateException("Cannot remove '${existing.triggerLabel}' while its lock timer is active."))
        }
        update { st ->
            st.copy(appTriggers = st.appTriggers.filterNot { it.triggerApp.equals(triggerPackage, ignoreCase = true) })
        }
        return Result.success(Unit)
    }

    /**
     * Triggered while a study app is open in the foreground. Keeps activeUntil anchored at now + duration
     * so the full post-close cooldown counts down AFTER closing the study app.
     */
    suspend fun triggerLocalAppFocus(triggerPackage: String, now: Long = LockEngine.nowEpochSec()): Boolean {
        var changed = false
        update { st ->
            var maxAppUntil = st.locks.appFocusUntil
            var maxAppSource = st.locks.appFocusSource
            val nextRules = st.appTriggers.map { rule ->
                if (rule.enabled && rule.triggerApp.equals(triggerPackage, ignoreCase = true)) {
                    val target = now + rule.durationMinutes.coerceAtLeast(1) * 60L
                    if (target > rule.activeUntil) {
                        changed = true
                        if (target > maxAppUntil) {
                            maxAppUntil = target
                            maxAppSource = rule.triggerLabel
                        }
                        rule.copy(activeUntil = target)
                    } else {
                        rule
                    }
                } else {
                    rule
                }
            }
            st.copy(
                appTriggers = nextRules,
                locks = st.locks.copy(appFocusUntil = maxAppUntil, appFocusSource = maxAppSource),
                lastStudyAppPackage = triggerPackage,
            )
        }
        return changed
    }

    suspend fun startAlStudyFocus(source: String, durationMinutes: Int? = null): Long {
        val now = LockEngine.nowEpochSec()
        val mins = (durationMinutes ?: _state.value.alStudy.durationMinutes).coerceIn(1, 24 * 60)
        val target = now + mins * 60L
        update { st ->
            if (target > st.locks.alFocusUntil) {
                st.copy(
                    locks = st.locks.copy(
                        alFocusUntil = target,
                        alFocusSource = source.take(120),
                    )
                )
            } else {
                st
            }
        }
        return target
    }

    suspend fun addFocusBlockedApp(packageName: String): Result<Unit> {
        val clean = packageName.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Select an app"))
        update { st ->
            val nextApps = if (st.focusBlockedApps.any { it.equals(clean, ignoreCase = true) }) {
                st.focusBlockedApps
            } else {
                st.focusBlockedApps + clean
            }
            st.copy(
                focusBlockedApps = nextApps,
                pendingAppRemovals = st.pendingAppRemovals - clean,
            )
        }
        return Result.success(Unit)
    }

    /** 5-minute removal cooldown before a blocked app can be deleted. */
    suspend fun requestRemoveFocusBlockedApp(packageName: String): Result<Long> {
        val now = LockEngine.nowEpochSec()
        val unlockAt = now + APP_REMOVAL_COOLDOWN_SECS
        update { st ->
            if (!st.focusBlockedApps.any { it.equals(packageName, ignoreCase = true) }) return@update st
            val existing = st.pendingAppRemovals[packageName]
            if (existing != null) return@update st
            st.copy(pendingAppRemovals = st.pendingAppRemovals + (packageName to unlockAt))
        }
        return Result.success(unlockAt)
    }

    suspend fun cancelRemoveFocusBlockedApp(packageName: String) {
        update { st ->
            st.copy(pendingAppRemovals = st.pendingAppRemovals - packageName)
        }
    }

    suspend fun confirmRemoveFocusBlockedApp(packageName: String): Result<Unit> {
        val now = LockEngine.nowEpochSec()
        val unlockAt = _state.value.pendingAppRemovals[packageName]
            ?: return Result.failure(IllegalStateException("Request removal first (5-minute cooldown)."))
        if (unlockAt > now) {
            val rem = unlockAt - now
            return Result.failure(IllegalStateException("Cooldown active: ${LockEngine.formatDuration(rem)} left."))
        }
        update { st ->
            st.copy(
                focusBlockedApps = st.focusBlockedApps.filterNot { it.equals(packageName, ignoreCase = true) },
                pendingAppRemovals = st.pendingAppRemovals - packageName,
            )
        }
        return Result.success(Unit)
    }

    suspend fun addStrictBlockedApp(packageName: String, label: String, lockHours: Int): Result<Unit> {
        val now = LockEngine.nowEpochSec()
        val until = now + lockHours.coerceIn(1, 24 * 365) * 3600L
        update { st ->
            val list = st.strictBlockedApps.toMutableList()
            val idx = list.indexOfFirst { it.packageName.equals(packageName, ignoreCase = true) }
            if (idx >= 0) {
                if (until > list[idx].lockedUntil) {
                    list[idx] = list[idx].copy(lockedUntil = until)
                }
            } else {
                list.add(StrictBlockedApp(packageName, label, now, until))
            }
            st.copy(strictBlockedApps = list)
        }
        return Result.success(Unit)
    }

    suspend fun removeStrictBlockedApp(packageName: String): Result<Unit> {
        val now = LockEngine.nowEpochSec()
        val item = _state.value.strictBlockedApps.find { it.packageName.equals(packageName, ignoreCase = true) }
            ?: return Result.success(Unit)
        if (item.lockedUntil > now) {
            return Result.failure(IllegalStateException("Locked for ${LockEngine.formatDuration(item.lockedUntil - now)}."))
        }
        update { st ->
            st.copy(strictBlockedApps = st.strictBlockedApps.filterNot { it.packageName.equals(packageName, ignoreCase = true) })
        }
        return Result.success(Unit)
    }

    suspend fun startMealBreak(): Result<Long> {
        val now = LockEngine.nowEpochSec()
        val today = LockEngine.todayDateKey()
        val cur = _state.value.mealBreak
        val used = if (cur.date == today) cur.usedToday else 0
        if (cur.activeUntil > now) {
            return Result.failure(IllegalStateException("A 20-minute meal break is already active."))
        }
        if (used >= MEAL_BREAKS_PER_DAY) {
            return Result.failure(IllegalStateException("All 3 meal breaks for today are used."))
        }
        val until = now + MEAL_BREAK_DURATION_SECS
        update { st ->
            st.copy(
                mealBreak = MealBreakState(
                    date = today,
                    usedToday = used + 1,
                    activeUntil = until,
                )
            )
        }
        return Result.success(until)
    }

    suspend fun endMealBreakEarly() {
        update { st ->
            st.copy(
                mealBreak = st.mealBreak.copy(activeUntil = 0L),
                windowsSnapshot = st.windowsSnapshot.copy(mealBreakActive = false, mealBreakUntil = 0L),
            )
        }
    }

    suspend fun recordBlockedAttempt() {
        val today = LockEngine.todayDateKey()
        pendingBlockedAttemptsForWindows += 1
        update { st ->
            val cur = st.dailyActivity[today] ?: DailyActivity()
            val nextMap = trimActivity(st.dailyActivity + (today to cur.copy(blockedAttempts = cur.blockedAttempts + 1)))
            st.copy(dailyActivity = nextMap)
        }
    }

    suspend fun recordStudyTick(focusActive: Boolean, activeStudyAppLabel: String?, deltaSecs: Long) {
        if (!focusActive && activeStudyAppLabel == null) return
        val today = LockEngine.todayDateKey()
        val hour = LockEngine.currentHourOfDay()
        update { st ->
            val cur = st.dailyActivity[today] ?: DailyActivity()
            val hourly = cur.hourlyFocusSecs.toMutableList().apply {
                while (size < 24) add(0L)
                if (focusActive) this[hour] = this[hour] + deltaSecs
            }
            val appsMap = cur.studyAppsUsed.toMutableMap()
            if (!activeStudyAppLabel.isNullOrBlank()) {
                appsMap[activeStudyAppLabel] = (appsMap[activeStudyAppLabel] ?: 0L) + deltaSecs
            }
            val sub = if (!activeStudyAppLabel.isNullOrBlank()) {
                when (LockEngine.classifySubject(activeStudyAppLabel)) {
                    "combined_maths" -> cur.subjects.copy(combinedMaths = cur.subjects.combinedMaths + deltaSecs)
                    "physics" -> cur.subjects.copy(physics = cur.subjects.physics + deltaSecs)
                    "ict" -> cur.subjects.copy(ict = cur.subjects.ict + deltaSecs)
                    else -> cur.subjects.copy(generalAl = cur.subjects.generalAl + deltaSecs)
                }
            } else {
                cur.subjects.copy(generalAl = cur.subjects.generalAl + deltaSecs)
            }
            val next = cur.copy(
                focusSecs = if (focusActive) cur.focusSecs + deltaSecs else cur.focusSecs,
                studyAppSecs = if (activeStudyAppLabel != null) cur.studyAppSecs + deltaSecs else cur.studyAppSecs,
                studyAppsUsed = appsMap,
                hourlyFocusSecs = hourly,
                subjects = sub,
            )
            st.copy(dailyActivity = trimActivity(st.dailyActivity + (today to next)))
        }
    }

    suspend fun recordAlVideoDetected(title: String) {
        val today = LockEngine.todayDateKey()
        val hour = LockEngine.currentHourOfDay()
        val clean = title.trim().take(90)
        val subject = LockEngine.classifySubject(clean)
        update { st ->
            val cur = st.dailyActivity[today] ?: DailyActivity()
            val hourly = cur.hourlyFocusSecs.toMutableList().apply {
                while (size < 24) add(0L)
                this[hour] = this[hour] + 15L
            }
            val nextSubs = when (subject) {
                "combined_maths" -> cur.subjects.copy(combinedMaths = cur.subjects.combinedMaths + 15L)
                "physics" -> cur.subjects.copy(physics = cur.subjects.physics + 15L)
                "ict" -> cur.subjects.copy(ict = cur.subjects.ict + 15L)
                else -> cur.subjects.copy(generalAl = cur.subjects.generalAl + 15L)
            }
            val vids = if (clean.isNotBlank() && !cur.videosWatched.contains(clean)) {
                (cur.videosWatched + clean).takeLast(30)
            } else {
                cur.videosWatched
            }
            val next = cur.copy(
                alVideoSecs = cur.alVideoSecs + 15L,
                hourlyFocusSecs = hourly,
                subjects = nextSubs,
                videosWatched = vids,
            )
            st.copy(dailyActivity = trimActivity(st.dailyActivity + (today to next)))
        }
    }

    suspend fun setDeductDistractionTime(enabled: Boolean) {
        update { it.copy(deductDistractionTime = enabled) }
    }

    suspend fun updatePaperModes(transform: (PaperModesConfig) -> PaperModesConfig) {
        update { st -> st.copy(paperModes = transform(st.paperModes)) }
    }

    suspend fun recordDistractionTick(deltaSecs: Long) {
        val today = LockEngine.todayDateKey()
        update { st ->
            val cur = st.dailyActivity[today] ?: DailyActivity()
            val next = cur.copy(distractionSecs = cur.distractionSecs + deltaSecs)
            st.copy(dailyActivity = trimActivity(st.dailyActivity + (today to next)))
        }
    }

    suspend fun mergeSyncedDailyActivity(
        incoming: Map<String, DailyActivity>,
        windowsDeductFlag: Boolean? = null,
    ) {
        if (incoming.isEmpty() && windowsDeductFlag == null) return
        update { st ->
            val merged = st.dailyActivity.toMutableMap()
            for ((date, inc) in incoming) {
                val cur = merged[date] ?: DailyActivity()
                val hourly = MutableList(24) { hr ->
                    maxOf(cur.hourlyFocusSecs.getOrElse(hr) { 0L }, inc.hourlyFocusSecs.getOrElse(hr) { 0L })
                }
                merged[date] = cur.copy(
                    focusSecs = maxOf(cur.focusSecs, inc.focusSecs),
                    alVideoSecs = maxOf(cur.alVideoSecs, inc.alVideoSecs),
                    studyAppSecs = maxOf(cur.studyAppSecs, inc.studyAppSecs),
                    paperSecs = maxOf(cur.paperSecs, inc.paperSecs),
                    distractionSecs = maxOf(cur.distractionSecs, inc.distractionSecs),
                    blockedAttempts = maxOf(cur.blockedAttempts, inc.blockedAttempts),
                    subjects = SubjectSecs(
                        combinedMaths = maxOf(cur.subjects.combinedMaths, inc.subjects.combinedMaths),
                        physics = maxOf(cur.subjects.physics, inc.subjects.physics),
                        ict = maxOf(cur.subjects.ict, inc.subjects.ict),
                        generalAl = maxOf(cur.subjects.generalAl, inc.subjects.generalAl),
                    ),
                    videosWatched = (cur.videosWatched + inc.videosWatched).distinct().takeLast(30),
                    paperSessions = (cur.paperSessions + inc.paperSessions).distinct().takeLast(30),
                    hourlyFocusSecs = hourly,
                )
            }
            st.copy(
                dailyActivity = trimActivity(merged),
                deductDistractionTime = windowsDeductFlag ?: st.deductDistractionTime,
            )
        }
    }

    suspend fun startPaperSession(
        subject: String,
        note: String,
        alsoLockApps: Boolean = true,
        startedByFlip: Boolean = false,
        fixedDurationSecs: Long = FIXED_PAPER_DURATION_SECS,
    ) {
        val now = LockEngine.nowEpochSec()
        update { st ->
            var next = st.copy(
                activePaperSession = ActivePaperSession(
                    subject = subject,
                    note = note.trim(),
                    startedAtEpochSec = now,
                    targetDurationSecs = fixedDurationSecs,
                    accumulatedSecs = 0L,
                    penaltySecs = 0L,
                    unflipCount = 0,
                    unflippedAtEpochSec = 0L,
                    lastTickEpochSec = now,
                    lastCheckInEpochSec = now,
                    paused = startedByFlip,
                    pauseReason = if (startedByFlip) "Place device face-down on desk to start" else "",
                    checkInPendingSince = 0L,
                    startedByFlip = startedByFlip,
                    awaitingInitialFlip = startedByFlip,
                )
            )
            if (alsoLockApps) {
                // Lock distracting apps for the chosen variable paper duration
                val target = now + fixedDurationSecs.coerceAtLeast(5 * 60L)
                if (target > next.locks.alFocusUntil) {
                    next = next.copy(
                        locks = next.locks.copy(
                            alFocusUntil = target,
                            alFocusSource = "Paper Study (${LockEngine.formatHm(fixedDurationSecs)}) · $subject",
                        )
                    )
                }
            }
            next
        }
    }

    /**
     * Called when the user picks up / unflips the phone or tablet during a Flip-to-Focus 2-hour paper.
     * Immediately adds the +5 min base penalty and starts counting unflipped time until placed back face-down!
     */
    suspend fun markPaperUnflipped() {
        val now = LockEngine.nowEpochSec()
        update { st ->
            val active = st.activePaperSession ?: return@update st
            if (active.unflippedAtEpochSec > 0L) return@update st
            val delta = if (!active.paused) (now - active.lastTickEpochSec).coerceIn(0L, 120L) else 0L
            val nextPenalty = active.penaltySecs + UNFLIP_PENALTY_SECS
            val nextCount = active.unflipCount + 1
            // Extend app lock by +5m as well so unflipping never lets you escape early
            val nextLockUntil = if (st.locks.alFocusUntil > now) {
                st.locks.alFocusUntil + UNFLIP_PENALTY_SECS
            } else {
                st.locks.alFocusUntil
            }
            st.copy(
                activePaperSession = active.copy(
                    accumulatedSecs = active.accumulatedSecs + delta,
                    penaltySecs = nextPenalty,
                    unflipCount = nextCount,
                    unflippedAtEpochSec = now,
                    lastTickEpochSec = now,
                    paused = true,
                    pauseReason = "Unflipped #$nextCount — unflipped time + 5m added!",
                ),
                locks = st.locks.copy(alFocusUntil = nextLockUntil),
            )
        }
    }

    /**
     * Called when the user flips the device back face-down (or resumes) after unflipping.
     * Adds the exact elapsed unflipped time into penaltySecs (on top of the +5m already added) and resumes!
     */
    suspend fun resumePaperFromUnflip() {
        val now = LockEngine.nowEpochSec()
        update { st ->
            val active = st.activePaperSession ?: return@update st
            val unflipElapsed = if (!active.awaitingInitialFlip && active.unflippedAtEpochSec > 0L) {
                (now - active.unflippedAtEpochSec).coerceIn(0L, 4 * 3600L)
            } else {
                0L
            }
            val nextLockUntil = if (unflipElapsed > 0L && st.locks.alFocusUntil > now) {
                st.locks.alFocusUntil + unflipElapsed
            } else {
                st.locks.alFocusUntil
            }
            st.copy(
                activePaperSession = active.copy(
                    penaltySecs = active.penaltySecs + unflipElapsed,
                    unflippedAtEpochSec = 0L,
                    paused = false,
                    awaitingInitialFlip = false,
                    pauseReason = "",
                    lastTickEpochSec = now,
                    lastCheckInEpochSec = now,
                    checkInPendingSince = 0L,
                ),
                locks = st.locks.copy(alFocusUntil = nextLockUntil),
            )
        }
    }

    suspend fun pausePaperSession(reason: String = "Paused") {
        val now = LockEngine.nowEpochSec()
        update { st ->
            val active = st.activePaperSession ?: return@update st
            if (active.paused) return@update st
            val delta = (now - active.lastTickEpochSec).coerceIn(0L, 120L)
            st.copy(
                activePaperSession = active.copy(
                    accumulatedSecs = active.accumulatedSecs + delta,
                    lastTickEpochSec = now,
                    paused = true,
                    pauseReason = reason,
                )
            )
        }
    }

    suspend fun resumePaperSession() {
        resumePaperFromUnflip()
    }

    /**
     * Advances the active Paper Study session safely.
     * Returns true if a 30-minute Honest Check-In chime should fire right now!
     */
    suspend fun tickActivePaperSession(now: Long, deskPresenceOk: Boolean): Boolean {
        var shouldFireCheckInChime = false
        update { st ->
            val active = st.activePaperSession ?: return@update st
            val modes = st.paperModes

            // 1. Auto-pause/resume via On-Device Desk Camera Presence (if enabled)
            if (modes.deskCameraPresenceEnabled) {
                if (!deskPresenceOk && !active.paused) {
                    val delta = (now - active.lastTickEpochSec).coerceIn(0L, 15L)
                    return@update st.copy(
                        activePaperSession = active.copy(
                            accumulatedSecs = active.accumulatedSecs + delta,
                            lastTickEpochSec = now,
                            paused = true,
                            pauseReason = "Away from desk > 2m (Camera Presence)",
                        )
                    )
                } else if (deskPresenceOk && active.paused && active.pauseReason.contains("Camera Presence")) {
                    return@update st.copy(
                        activePaperSession = active.copy(
                            paused = false,
                            pauseReason = "",
                            lastTickEpochSec = now,
                        )
                    )
                }
            }

            if (active.paused) return@update st

            // 2. Advance verified accumulated seconds
            val delta = (now - active.lastTickEpochSec).coerceIn(0L, 30L)
            var nextAccum = active.accumulatedSecs + delta
            var nextPendingSince = active.checkInPendingSince
            var nextPaused = false
            var nextPauseReason = ""

            // 3. 30-Minute Honest Check-In Guard
            if (modes.honestCheckInEnabled) {
                val intervalSecs = (modes.checkInIntervalMinutes.coerceIn(10, 90)) * 60L
                if (nextPendingSince == 0L && (now - active.lastCheckInEpochSec) >= intervalSecs) {
                    nextPendingSince = now
                    shouldFireCheckInChime = true
                } else if (nextPendingSince > 0L && (now - nextPendingSince) >= 180L) {
                    // Missed check-in for > 3 minutes -> auto-pause and trim the unverified 3m tail!
                    nextAccum = (nextAccum - 180L).coerceAtLeast(0L)
                    nextPaused = true
                    nextPauseReason = "Missed check-in — auto-paused & trimmed idle tail"
                    nextPendingSince = 0L
                }
            }

            st.copy(
                activePaperSession = active.copy(
                    accumulatedSecs = nextAccum,
                    lastTickEpochSec = now,
                    paused = nextPaused,
                    pauseReason = nextPauseReason,
                    checkInPendingSince = nextPendingSince,
                )
            )
        }
        return shouldFireCheckInChime
    }

    suspend fun checkInPaperSession() {
        val now = LockEngine.nowEpochSec()
        update { st ->
            val active = st.activePaperSession ?: return@update st
            st.copy(
                activePaperSession = active.copy(
                    lastCheckInEpochSec = now,
                    checkInPendingSince = 0L,
                    paused = false,
                    pauseReason = "",
                    lastTickEpochSec = now,
                )
            )
        }
    }

    suspend fun cancelPaperSession() {
        update { it.copy(activePaperSession = null) }
    }

    suspend fun finishPaperSession(extraProofNote: String = ""): Triple<String, Long, String>? {
        val now = LockEngine.nowEpochSec()
        val active = _state.value.activePaperSession ?: return null
        val tail = if (!active.paused) (now - active.lastTickEpochSec).coerceIn(0L, 60L) else 0L
        val total = (active.accumulatedSecs + tail).coerceIn(60L, 12 * 3600L)
        val combinedNote = listOf(active.note, extraProofNote.trim())
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        recordPaperStudy(active.subject, total, combinedNote)
        update { it.copy(activePaperSession = null) }
        return Triple(active.subject, total, combinedNote)
    }

    suspend fun recordPaperStudy(subject: String, secs: Long, note: String) {
        val clamped = secs.coerceIn(60L, 12 * 3600L)
        val today = LockEngine.todayDateKey()
        val hour = LockEngine.currentHourOfDay()
        update { st ->
            val cur = st.dailyActivity[today] ?: DailyActivity()
            val hourly = cur.hourlyFocusSecs.toMutableList().apply {
                while (size < 24) add(0L)
                this[hour] = this[hour] + clamped
            }
            val nextSubs = when (subject.trim().lowercase()) {
                "combined_maths", "maths" -> cur.subjects.copy(combinedMaths = cur.subjects.combinedMaths + clamped)
                "physics" -> cur.subjects.copy(physics = cur.subjects.physics + clamped)
                "ict" -> cur.subjects.copy(ict = cur.subjects.ict + clamped)
                else -> cur.subjects.copy(generalAl = cur.subjects.generalAl + clamped)
            }
            val mins = clamped / 60L
            val label = when (subject.trim().lowercase()) {
                "combined_maths" -> "Combined Maths"
                "physics" -> "Physics"
                "ict" -> "ICT"
                else -> "General A/L"
            }
            val summary = if (note.isBlank()) "$label (${mins}m paper)"
            else "$label (${mins}m): ${note.trim().take(70)}"
            val sessions = (cur.paperSessions + summary).takeLast(30)
            val next = cur.copy(
                paperSecs = cur.paperSecs + clamped,
                hourlyFocusSecs = hourly,
                subjects = nextSubs,
                paperSessions = sessions,
            )
            st.copy(dailyActivity = trimActivity(st.dailyActivity + (today to next)))
        }
    }

    suspend fun updateAlStudyConfig(config: AlStudyConfig) {
        update { it.copy(alStudy = config) }
    }

    suspend fun updateQuotes(quotes: List<String>) {
        val cleaned = quotes.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(500)
        update { it.copy(customQuotes = cleaned) }
    }

    suspend fun updateWindowsSyncConfig(transform: (WindowsSyncConfig) -> WindowsSyncConfig) {
        update { st -> st.copy(windowsSync = transform(st.windowsSync)) }
    }

    suspend fun setCustomWindowsAppMapping(winRuleName: String, androidPackages: List<String>) {
        val key = winRuleName.trim().lowercase()
        update { st ->
            val nextMap = st.windowsSync.customWinAppMap.toMutableMap()
            if (androidPackages.isEmpty()) {
                nextMap.remove(key)
            } else {
                nextMap[key] = androidPackages.distinct()
            }
            st.copy(windowsSync = st.windowsSync.copy(customWinAppMap = nextMap))
        }
    }

    suspend fun applyWindowsSyncSnapshot(
        snapshot: SyncedWindowsSnapshot,
        syncedQuotes: List<String>? = null,
    ) {
        ensureLoaded()
        mutex.withLock {
            val st = _state.value
            val prevSnap = st.windowsSnapshot
            var next = st.copy(windowsSnapshot = snapshot)
            var persistedFieldChanged = (prevSnap.connected != snapshot.connected) ||
                (prevSnap.windowsRules != snapshot.windowsRules) ||
                (prevSnap.windowsFocusBlockedApps != snapshot.windowsFocusBlockedApps)

            if (st.windowsSync.syncQuotesAndExamDate) {
                if (snapshot.windowsExamDate.matches(Regex("""\d{4}-\d{2}-\d{2}""")) &&
                    snapshot.windowsExamDate != st.examDate
                ) {
                    next = next.copy(examDate = snapshot.windowsExamDate)
                    persistedFieldChanged = true
                }
                if (!syncedQuotes.isNullOrEmpty() && syncedQuotes != st.customQuotes) {
                    next = next.copy(customQuotes = syncedQuotes)
                    persistedFieldChanged = true
                }
            }

            // Avoid emitting identical state or rewriting DataStore on every 4.5s heartbeat
            val meaningfulUiChange = persistedFieldChanged ||
                prevSnap.hostname != snapshot.hostname ||
                prevSnap.appFocusActive != snapshot.appFocusActive ||
                prevSnap.appFocusUntil != snapshot.appFocusUntil ||
                prevSnap.alFocusActive != snapshot.alFocusActive ||
                prevSnap.alFocusUntil != snapshot.alFocusUntil ||
                prevSnap.mealBreakActive != snapshot.mealBreakActive ||
                prevSnap.mealBreakUntil != snapshot.mealBreakUntil ||
                prevSnap.activeBlockedTargets != snapshot.activeBlockedTargets ||
                prevSnap.errorMessage != snapshot.errorMessage

            if (meaningfulUiChange) {
                _state.value = next
            }
            if (persistedFieldChanged) {
                val encoded = json.encodeToString(next)
                context.lockInDataStore.edit { it[stateKey] = encoded }
            }
        }
    }

    private val geminiVideoCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Boolean, String>>()

    suspend fun classifyYoutubeScreenWithGemini(screenText: String): Pair<Boolean, String>? {
        val st = _state.value
        val apiKey = st.alStudy.geminiApiKey.trim()
        if (apiKey.isBlank()) return null
        val snippet = screenText.trim().take(900)
        if (snippet.length < 10) return null
        val cacheKey = snippet.take(120).lowercase()
        geminiVideoCache[cacheKey]?.let { return it }

        val model = st.alStudy.geminiModel.ifBlank { "gemini-2.5-flash-lite" }
        val prompt = """
            You are a study classifier for a Sri Lankan GCE A/L student taking Combined Maths, Physics, and ICT.
            Below is the visible title, channel, and description from a YouTube video or live stream.
            Determine if it is related to Combined Maths, Physics, ICT, Programming/CS, or GCE A/L exam revision/live class.
            Text: $snippet
            Reply strictly with ONE code: YES:combined_maths, YES:physics, YES:ict, YES:general_al, or NO.
        """.trimIndent()

        return runCatching {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val bodyObj = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )
            val req = Request.Builder()
                .url(url)
                .post(bodyObj.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val txt = resp.body?.string().orEmpty()
                val raw = JSONObject(txt)
                    .getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                    .trim()
                    .uppercase()
                val isYes = raw.startsWith("YES")
                val subj = when {
                    raw.contains("COMBINED_MATHS") || raw.contains("MATH") -> "combined_maths"
                    raw.contains("PHYSICS") -> "physics"
                    raw.contains("ICT") -> "ict"
                    else -> "general_al"
                }
                val res = isYes to subj
                if (geminiVideoCache.size > 200) geminiVideoCache.clear()
                geminiVideoCache[cacheKey] = res
                res
            }
        }.getOrNull()
    }

    suspend fun runGeminiDailyReview(tone: String): Result<String> {
        val st = _state.value
        val apiKey = st.alStudy.geminiApiKey.trim()
        val today = LockEngine.todayDateKey()
        val todayAct = st.dailyActivity[today] ?: DailyActivity()
        val daysLeft = LockEngine.daysUntilExam(st.examDate)

        if (apiKey.isBlank()) {
            // Instant offline coach fallback
            val totalMins = (todayAct.focusSecs + todayAct.alVideoSecs) / 60
            val summary = buildString {
                appendLine("### Daily Focus Snapshot ($today)")
                appendLine("- **Days to A/L:** $daysLeft days remaining")
                appendLine("- **Focus Time Today:** ${LockEngine.formatHm(todayAct.focusSecs + todayAct.alVideoSecs)}")
                appendLine("- **Distractions Blocked:** ${todayAct.blockedAttempts}")
                appendLine("- **Subject Split:** Maths ${LockEngine.formatHm(todayAct.subjects.combinedMaths)} · Physics ${LockEngine.formatHm(todayAct.subjects.physics)} · ICT ${LockEngine.formatHm(todayAct.subjects.ict)}")
                appendLine()
                if (totalMins >= 120) {
                    appendLine("Strong session today! Keep this streak alive tomorrow and do 1 past paper section before checking social apps.")
                } else {
                    appendLine("Tip: Add your Gemini API key in Settings for personalized AI feedback, or start a 2-hour A/L Study Session now to build momentum.")
                }
            }
            return Result.success(summary)
        }

        val prompt = """
            You are a direct, encouraging Sri Lankan GCE A/L (Combined Maths, Physics, ICT) study coach.
            Tone: ${if (tone == "singlish") "Singlish (friendly Sri Lankan 2nd Shy coach style)" else "Clear concise English"}.
            Days until A/L exam: $daysLeft.
            Today ($today): Focus ${LockEngine.formatHm(todayAct.focusSecs)}, A/L Videos ${LockEngine.formatHm(todayAct.alVideoSecs)}, Blocked attempts: ${todayAct.blockedAttempts}.
            Subjects today: Combined Maths ${LockEngine.formatHm(todayAct.subjects.combinedMaths)}, Physics ${LockEngine.formatHm(todayAct.subjects.physics)}, ICT ${LockEngine.formatHm(todayAct.subjects.ict)}.
            Give a crisp 4-bullet review + 1 concrete action for the next study block.
        """.trimIndent()

        return runCatching {
            val model = st.alStudy.geminiModel.ifBlank { "gemini-2.5-flash-lite" }
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val bodyObj = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )
            val req = Request.Builder()
                .url(url)
                .post(bodyObj.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val txt = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("Gemini HTTP ${resp.code}")
                val parsed = JSONObject(txt)
                parsed.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
            }
        }
    }

    private fun trimActivity(map: Map<String, DailyActivity>): Map<String, DailyActivity> {
        if (map.size <= 90) return map
        return map.entries.sortedBy { it.key }.takeLast(90).associate { it.key to it.value }
    }
}
