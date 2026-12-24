package com.lockin.studyguard.sync

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import com.lockin.studyguard.data.DailyActivity
import com.lockin.studyguard.data.DiscoveredWindowsPc
import com.lockin.studyguard.data.LockEngine
import com.lockin.studyguard.data.LockInRepository
import com.lockin.studyguard.data.SubjectSecs
import com.lockin.studyguard.data.SyncMode
import com.lockin.studyguard.data.SyncedWindowsSnapshot
import com.lockin.studyguard.data.WINDOWS_DISCOVERY_PORT
import com.lockin.studyguard.data.WINDOWS_SERVICE_PORT
import com.lockin.studyguard.data.WindowsActiveTargetMirror
import com.lockin.studyguard.data.WindowsRuleMirror
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit

class WindowsLanSyncClient(
    private val context: Context,
    private val repository: LockInRepository,
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(3500, TimeUnit.MILLISECONDS)
        .readTimeout(4500, TimeUnit.MILLISECONDS)
        .writeTimeout(3500, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    @Volatile
    private var consecutiveFailures = 0

    private val _discoveredPcs = MutableStateFlow<List<DiscoveredWindowsPc>>(emptyList())
    val discoveredPcs: StateFlow<List<DiscoveredWindowsPc>> = _discoveredPcs.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    /**
     * Broadcasts LOCKIN_DISCOVER_V1 over local Wi-Fi UDP (port 47832) and listens for Windows LockIn replies/beacons.
     */
    suspend fun discoverWindowsPcs(timeoutMs: Long = 2200L): List<DiscoveredWindowsPc> =
        withContext(Dispatchers.IO) {
            _scanning.value = true
            val found = LinkedHashMap<String, DiscoveredWindowsPc>()
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = runCatching {
                wifiManager?.createMulticastLock("LockInDiscovery")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 350

                    val probe = "LOCKIN_DISCOVER_V1".toByteArray(Charsets.UTF_8)
                    val targets = getBroadcastAddresses()
                    for (addr in targets) {
                        runCatching {
                            val packet = DatagramPacket(probe, probe.size, addr, WINDOWS_DISCOVERY_PORT)
                            socket.send(packet)
                        }
                    }

                    val deadline = System.currentTimeMillis() + timeoutMs
                    val buf = ByteArray(2048)
                    while (System.currentTimeMillis() < deadline) {
                        val packet = DatagramPacket(buf, buf.size)
                        try {
                            socket.receive(packet)
                            val payload = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                            val ip = packet.address?.hostAddress ?: continue
                            val parsed = parseDiscoveryJson(payload, ip)
                            if (parsed != null) {
                                found[ip] = parsed
                            }
                        } catch (_: Exception) {
                            // Timeout slice, keep waiting until deadline
                        }
                    }
                }
            } catch (_: Exception) {
                // Ignore network errors when offline
            } finally {
                runCatching { lock?.release() }
            }

            // If UDP broadcast was blocked by the Wi-Fi router/firewall, run a fast parallel /24 HTTP probe!
            if (found.isEmpty()) {
                val probed = discoverBySubnetHttpProbe()
                for (pc in probed) {
                    found[pc.ip] = pc
                }
            }

            // Merge with recently seen PCs (keep for 60s)
            val nowMs = System.currentTimeMillis()
            val merged = LinkedHashMap<String, DiscoveredWindowsPc>()
            for (prev in _discoveredPcs.value) {
                if (nowMs - prev.lastSeenMs < 60_000L) {
                    merged[prev.ip] = prev
                }
            }
            for ((k, v) in found) {
                merged[k] = v
            }
            val list = merged.values.sortedByDescending { it.lastSeenMs }
            _discoveredPcs.value = list
            _scanning.value = false
            list
        }

    /**
     * Performs one companion sync cycle:
     *  - If savedHost is empty and autoConnect is ON, runs UDP discovery first and saves the PC automatically.
     *  - Calls POST /api/companion/sync on Windows LockIn (or falls back to GET /api/state for older Windows versions).
     */
    suspend fun syncOnce(allowDiscoveryFallback: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        val st = repository.state.value
        val cfg = st.windowsSync
        if (!cfg.enabled || cfg.syncMode == SyncMode.STANDALONE) {
            return@withContext false
        }

        var host = cfg.savedHost.trim()
        var port = cfg.savedPort.takeIf { it in 1..65535 } ?: WINDOWS_SERVICE_PORT

        if (host.isEmpty() && cfg.autoConnect && allowDiscoveryFallback) {
            val pcs = discoverWindowsPcs(timeoutMs = 1800L)
            val first = pcs.firstOrNull()
            if (first != null) {
                host = first.ip
                port = first.port
                repository.updateWindowsSyncConfig {
                    it.copy(savedHost = first.ip, savedPort = first.port, savedHostname = first.hostname)
                }
            }
        }

        if (host.isEmpty()) {
            return@withContext false
        }

        val ok = fetchAndApplyFromHost(host, port, st.windowsSync.syncMode)
        if (!ok && cfg.autoConnect && allowDiscoveryFallback) {
            // PC's DHCP IP may have changed on Wi-Fi: auto-rediscover!
            val pcs = discoverWindowsPcs(timeoutMs = 1600L)
            val candidate = pcs.firstOrNull {
                cfg.savedHostname.isNotBlank() && it.hostname.equals(cfg.savedHostname, ignoreCase = true)
            } ?: pcs.firstOrNull()

            if (candidate != null && candidate.ip != host) {
                repository.updateWindowsSyncConfig {
                    it.copy(
                        savedHost = candidate.ip,
                        savedPort = candidate.port,
                        savedHostname = candidate.hostname,
                    )
                }
                return@withContext fetchAndApplyFromHost(candidate.ip, candidate.port, st.windowsSync.syncMode)
            }
        }
        ok
    }

    suspend fun connectToHost(hostInput: String, portInput: Int = WINDOWS_SERVICE_PORT): Result<String> =
        withContext(Dispatchers.IO) {
            val cleanHost = hostInput.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .substringBefore("/")
            val hostPart = cleanHost.substringBefore(":")
            val portPart = cleanHost.substringAfter(":", "").toIntOrNull() ?: portInput

            if (hostPart.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Enter your Windows PC IP address"))
            }

            val req = Request.Builder()
                .url("http://$hostPart:$portPart/api/health")
                .get()
                .build()

            runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                    val body = resp.body?.string().orEmpty()
                    val obj = JSONObject(body)
                    val hostname = obj.optString("hostname", hostPart).ifBlank { hostPart }
                    repository.updateWindowsSyncConfig {
                        it.copy(
                            enabled = true,
                            savedHost = hostPart,
                            savedPort = portPart,
                            savedHostname = hostname,
                            syncMode = if (it.syncMode == SyncMode.STANDALONE) SyncMode.MIRROR_WINDOWS else it.syncMode,
                        )
                    }
                    fetchAndApplyFromHost(hostPart, portPart, repository.state.value.windowsSync.syncMode)
                    hostname
                }
            }
        }

    suspend fun pushPaperStudyToWindows(subject: String, secs: Long, note: String) = withContext(Dispatchers.IO) {
        val st = repository.state.value
        val cfg = st.windowsSync
        if (!cfg.enabled || cfg.syncMode == SyncMode.STANDALONE) return@withContext
        val host = cfg.savedHost.trim()
        if (host.isEmpty()) return@withContext
        runCatching {
            val body = JSONObject().apply {
                put("subject", subject)
                put("secs", secs)
                put("note", note)
            }
            val req = Request.Builder()
                .url("http://$host:${cfg.savedPort}/api/analytics/paper-study")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().close()
        }
    }

    suspend fun syncMealBreakToWindows(start: Boolean) = withContext(Dispatchers.IO) {
        val st = repository.state.value
        val cfg = st.windowsSync
        if (!cfg.enabled || cfg.syncMode == SyncMode.STANDALONE || !cfg.syncMealBreaks) return@withContext
        val host = cfg.savedHost.trim()
        if (host.isEmpty()) return@withContext
        val path = if (start) "/api/meal-break/start" else "/api/meal-break/end"
        runCatching {
            val req = Request.Builder()
                .url("http://$host:${cfg.savedPort}$path")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().close()
        }
    }

    private suspend fun fetchAndApplyFromHost(host: String, port: Int, mode: SyncMode): Boolean {
        val st = repository.state.value
        val nowLocal = LockEngine.nowEpochSec()

        val payload = JSONObject().apply {
            put("device_name", Build.MODEL ?: "Android Tablet")
            if (mode == SyncMode.BIDIRECTIONAL) {
                val localAlRem = (st.locks.alFocusUntil - nowLocal).coerceAtLeast(0L)
                val localAppRem = (LockEngine.effectiveAppFocusRemaining(st, nowLocal))
                val maxLocalRem = maxOf(localAlRem, localAppRem)
                if (maxLocalRem >= 60L && !st.windowsSnapshot.alFocusActive) {
                    put("trigger_al_minutes", (maxLocalRem / 60L).coerceAtLeast(1L))
                    put(
                        "trigger_source",
                        st.locks.appFocusSource.ifBlank { st.locks.alFocusSource }.ifBlank { "Android Tablet" }
                    )
                }
            }
            val blockedDelta = repository.pendingBlockedAttemptsForWindows
            if (blockedDelta > 0L) {
                put("blocked_attempts_delta", blockedDelta)
            }
            put("deduct_distraction_time", st.deductDistractionTime)
            // Push recent 14 days of Android daily_activity for seamless bidirectional merge
            val recentKeys = st.dailyActivity.keys.sorted().takeLast(14)
            if (recentKeys.isNotEmpty()) {
                val actMap = JSONObject()
                for (k in recentKeys) {
                    val d = st.dailyActivity[k] ?: continue
                    val dObj = JSONObject().apply {
                        put("focus_secs", d.focusSecs)
                        put("al_video_secs", d.alVideoSecs)
                        put("study_app_secs", d.studyAppSecs)
                        put("paper_secs", d.paperSecs)
                        put("distraction_secs", d.distractionSecs)
                        put("blocked_attempts", d.blockedAttempts)
                        put("subjects", JSONObject().apply {
                            put("combined_maths", d.subjects.combinedMaths)
                            put("physics", d.subjects.physics)
                            put("ict", d.subjects.ict)
                            put("general_al", d.subjects.generalAl)
                        })
                        put("videos_watched", JSONArray(d.videosWatched))
                        put("paper_sessions", JSONArray(d.paperSessions))
                        put("hourly_focus_secs", JSONArray(d.hourlyFocusSecs))
                    }
                    actMap.put(k, dObj)
                }
                put("daily_activity", actMap)
            }
        }

        val syncReq = Request.Builder()
            .url("http://$host:$port/api/companion/sync")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        return try {
            val responseText = httpClient.newCall(syncReq).execute().use { resp ->
                if (resp.code == 404) {
                    // Fallback to legacy GET /api/state if user hasn't updated Windows binary yet
                    val fallbackReq = Request.Builder()
                        .url("http://$host:$port/api/state")
                        .get()
                        .build()
                    httpClient.newCall(fallbackReq).execute().use { fResp ->
                        if (!fResp.isSuccessful) return false
                        fResp.body?.string().orEmpty()
                    }
                } else {
                    if (!resp.isSuccessful) return false
                    resp.body?.string().orEmpty()
                }
            }
            repository.pendingBlockedAttemptsForWindows = 0L
            consecutiveFailures = 0
            parseAndApplyCompanionResponse(responseText, host)
            true
        } catch (e: Exception) {
            consecutiveFailures += 1
            // Tolerate a single transient Wi-Fi blip before marking PC offline!
            if (consecutiveFailures >= 2) {
                val prev = repository.state.value.windowsSnapshot
                if (prev.connected) {
                    repository.applyWindowsSyncSnapshot(
                        prev.copy(
                            connected = false,
                            errorMessage = e.message ?: "Windows PC offline",
                        )
                    )
                }
            }
            false
        }
    }

    private suspend fun parseAndApplyCompanionResponse(raw: String, hostIp: String) {
        val obj = JSONObject(raw)
        val nowLocal = LockEngine.nowEpochSec()
        val serverNow = obj.optLong("now", nowLocal)
        val offset = serverNow - nowLocal

        val hostname = obj.optString("hostname", repository.state.value.windowsSync.savedHostname)
            .ifBlank { hostIp }
        val appFocusActive = obj.optBoolean("app_focus_active", false)
        val appFocusRem = obj.optLong("app_focus_remaining_secs", 0L)
        val alFocusActive = obj.optBoolean("al_focus_active", false)
        val alFocusRem = obj.optLong("al_focus_remaining_secs", 0L)
        val mealBreakActive = obj.optBoolean("meal_break_active", false)
        val mealBreakRem = obj.optLong("meal_break_remaining_secs", 0L)

        val activeTriggers = mutableListOf<String>()
        obj.optJSONArray("active_trigger_apps")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.isNotBlank()) activeTriggers.add(v)
            }
        }

        val activeTargets = mutableListOf<WindowsActiveTargetMirror>()
        obj.optJSONArray("active_blocked_apps")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val appRule = item.optString("app_rule")
                val untilServer = item.optLong("until", 0L)
                val lockLabel = item.optString("lock_label", "WINDOWS LOCK")
                if (appRule.isNotBlank() && untilServer > serverNow) {
                    val rem = (untilServer - serverNow).coerceAtLeast(0L)
                    activeTargets.add(
                        WindowsActiveTargetMirror(
                            appRule = appRule,
                            until = nowLocal + rem,
                            lockLabel = lockLabel,
                        )
                    )
                }
            }
        }

        val stateObj = obj.optJSONObject("state")
        val locksObj = stateObj?.optJSONObject("locks")
        val appSource = locksObj?.optString("app_focus_source", "").orEmpty()
        val alSource = locksObj?.optString("al_focus_source", "").orEmpty()
        val examDate = stateObj?.optString("exam_date", "").orEmpty()

        val winRules = mutableListOf<WindowsRuleMirror>()
        stateObj?.optJSONArray("app_triggers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val bApps = mutableListOf<String>()
                r.optJSONArray("blocked_apps")?.let { ba ->
                    for (j in 0 until ba.length()) {
                        val s = ba.optString(j)
                        if (s.isNotBlank()) bApps.add(s)
                    }
                }
                val bSites = mutableListOf<String>()
                r.optJSONArray("blocked_sites")?.let { bs ->
                    for (j in 0 until bs.length()) {
                        val s = bs.optString(j)
                        if (s.isNotBlank()) bSites.add(s)
                    }
                }
                val activeUntilServer = r.optLong("active_until", 0L)
                val remRule = (activeUntilServer - serverNow).coerceAtLeast(0L)
                winRules.add(
                    WindowsRuleMirror(
                        processName = r.optString("process_name"),
                        durationMinutes = r.optInt("duration_minutes", 45),
                        enabled = r.optBoolean("enabled", true),
                        blockedApps = bApps,
                        blockedSites = bSites,
                        includeGlobalLists = r.optBoolean("include_global_lists", true),
                        activeUntil = if (remRule > 0L) nowLocal + remRule else 0L,
                    )
                )
            }
        }

        val winFocusApps = mutableListOf<String>()
        stateObj?.optJSONArray("focus_blocked_apps")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.isNotBlank()) winFocusApps.add(v)
            }
        }

        val winQuotes = mutableListOf<String>()
        stateObj?.optJSONArray("custom_quotes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.isNotBlank()) winQuotes.add(v)
            }
        }

        // If fallback /api/state didn't return active_blocked_apps explicitly, derive them from rules + focus apps
        if (activeTargets.isEmpty() && !mealBreakActive) {
            for (rule in winRules) {
                if (rule.enabled && rule.activeUntil > nowLocal) {
                    val lbl = "${rule.processName.uppercase()} LOCK"
                    for (app in rule.blockedApps) {
                        activeTargets.add(WindowsActiveTargetMirror(app, rule.activeUntil, lbl))
                    }
                    if (rule.includeGlobalLists || (rule.blockedApps.isEmpty() && rule.blockedSites.isEmpty())) {
                        for (app in winFocusApps) {
                            activeTargets.add(WindowsActiveTargetMirror(app, rule.activeUntil, lbl))
                        }
                    }
                }
            }
            if (alFocusActive && alFocusRem > 0L) {
                for (app in winFocusApps) {
                    activeTargets.add(WindowsActiveTargetMirror(app, nowLocal + alFocusRem, "A/L STUDY LOCK"))
                }
            }
        }

        val snapshot = SyncedWindowsSnapshot(
            connected = true,
            hostname = hostname,
            hostIp = hostIp,
            lastSyncEpochSec = nowLocal,
            serverOffsetSecs = offset,
            appFocusActive = appFocusActive,
            appFocusUntil = if (appFocusActive && appFocusRem > 0L) nowLocal + appFocusRem else 0L,
            appFocusSource = appSource,
            alFocusActive = alFocusActive,
            alFocusUntil = if (alFocusActive && alFocusRem > 0L) nowLocal + alFocusRem else 0L,
            alFocusSource = alSource,
            mealBreakActive = mealBreakActive,
            mealBreakUntil = if (mealBreakActive && mealBreakRem > 0L) nowLocal + mealBreakRem else 0L,
            activeTriggerApps = activeTriggers,
            activeBlockedTargets = activeTargets,
            windowsRules = winRules,
            windowsFocusBlockedApps = winFocusApps,
            windowsExamDate = examDate,
            errorMessage = "",
        )
        repository.applyWindowsSyncSnapshot(snapshot, syncedQuotes = winQuotes.takeIf { it.isNotEmpty() })

        // Merge Windows daily_activity into Android so Line Graph & analytics stay 100% synced!
        val dailyObj = stateObj?.optJSONObject("daily_activity")
        if (dailyObj != null) {
            val parsedDaily = LinkedHashMap<String, DailyActivity>()
            val keys = dailyObj.keys()
            while (keys.hasNext()) {
                val dateKey = keys.next()
                val d = dailyObj.optJSONObject(dateKey) ?: continue
                val subObj = d.optJSONObject("subjects")
                val hourly = MutableList(24) { 0L }
                d.optJSONArray("hourly_focus_secs")?.let { arr ->
                    for (h in 0 until minOf(24, arr.length())) {
                        hourly[h] = arr.optLong(h, 0L)
                    }
                }
                val vids = mutableListOf<String>()
                d.optJSONArray("videos_watched")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i)
                        if (s.isNotBlank()) vids.add(s)
                    }
                }
                val papers = mutableListOf<String>()
                d.optJSONArray("paper_sessions")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i)
                        if (s.isNotBlank()) papers.add(s)
                    }
                }
                parsedDaily[dateKey] = DailyActivity(
                    focusSecs = d.optLong("focus_secs", 0L),
                    alVideoSecs = d.optLong("al_video_secs", 0L),
                    studyAppSecs = d.optLong("study_app_secs", 0L),
                    paperSecs = d.optLong("paper_secs", 0L),
                    distractionSecs = d.optLong("distraction_secs", 0L),
                    blockedAttempts = d.optLong("blocked_attempts", 0L),
                    subjects = SubjectSecs(
                        combinedMaths = subObj?.optLong("combined_maths", 0L) ?: 0L,
                        physics = subObj?.optLong("physics", 0L) ?: 0L,
                        ict = subObj?.optLong("ict", 0L) ?: 0L,
                        generalAl = subObj?.optLong("general_al", 0L) ?: 0L,
                    ),
                    videosWatched = vids,
                    paperSessions = papers,
                    hourlyFocusSecs = hourly,
                )
            }
            val winDeduct = if (stateObj.has("deduct_distraction_time")) {
                stateObj.optBoolean("deduct_distraction_time")
            } else {
                null
            }
            repository.mergeSyncedDailyActivity(parsedDaily, windowsDeductFlag = winDeduct)
        }
    }

    /**
     * Fast parallel HTTP /api/health probe across the local Wi-Fi /24 subnet.
     * Finds LockIn Windows even when routers block UDP broadcast or on phone hotspots!
     */
    private suspend fun discoverBySubnetHttpProbe(): List<DiscoveredWindowsPc> = coroutineScope {
        val localIp = getLocalWifiIpv4() ?: return@coroutineScope emptyList()
        val prefix = localIp.substringBeforeLast('.', "")
        if (prefix.isBlank()) return@coroutineScope emptyList()

        val probeClient = OkHttpClient.Builder()
            .connectTimeout(420, TimeUnit.MILLISECONDS)
            .readTimeout(500, TimeUnit.MILLISECONDS)
            .build()

        val found = mutableListOf<DiscoveredWindowsPc>()
        // Probe in 4 fast parallel batches of ~64 IPs (~1.5s total)
        val hosts = (1..254).map { "$prefix.$it" }.filter { it != localIp }
        for (chunk in hosts.chunked(64)) {
            val results = chunk.map { candidateIp ->
                async(Dispatchers.IO) {
                    runCatching {
                        val req = Request.Builder()
                            .url("http://$candidateIp:$WINDOWS_SERVICE_PORT/api/health")
                            .get()
                            .build()
                        probeClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) return@runCatching null
                            val body = resp.body?.string().orEmpty()
                            val obj = JSONObject(body)
                            val svc = obj.optString("service")
                            if (svc == "ALFocus" || svc == "LockIn" || obj.optBoolean("ok", false)) {
                                DiscoveredWindowsPc(
                                    ip = candidateIp,
                                    port = obj.optInt("port", WINDOWS_SERVICE_PORT),
                                    hostname = obj.optString("hostname", candidateIp).ifBlank { candidateIp },
                                    version = obj.optString("version", "1.8.0"),
                                    focusActive = false,
                                    lastSeenMs = System.currentTimeMillis(),
                                )
                            } else {
                                null
                            }
                        }
                    }.getOrNull()
                }
            }.awaitAll().filterNotNull()
            found.addAll(results)
            if (found.isNotEmpty()) break
        }
        found
    }

    private fun getLocalWifiIpv4(): String? {
        return runCatching {
            val preferred = mutableListOf<String>()
            val fallback = mutableListOf<String>()
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                val name = iface.name.lowercase()
                // Ignore cellular & VPN tunnels so we only scan real local Wi-Fi / hotspot LAN!
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("pdp") ||
                    name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("dummy")
                ) continue
                for (addr in iface.interfaceAddresses) {
                    val a = addr.address
                    if (a is Inet4Address && !a.isLoopbackAddress && a.isSiteLocalAddress) {
                        val ip = a.hostAddress ?: continue
                        if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("wifi") || name.startsWith("eth")) {
                            preferred.add(ip)
                        } else {
                            fallback.add(ip)
                        }
                    }
                }
            }
            preferred.firstOrNull() ?: fallback.firstOrNull()
        }.getOrNull()
    }

    private fun parseDiscoveryJson(payload: String, ip: String): DiscoveredWindowsPc? {
        return runCatching {
            val obj = JSONObject(payload)
            val svc = obj.optString("service")
            if (!svc.equals("LockIn", ignoreCase = true) && !svc.equals("ALFocus", ignoreCase = true)) {
                return null
            }
            DiscoveredWindowsPc(
                ip = ip,
                port = obj.optInt("port", WINDOWS_SERVICE_PORT),
                hostname = obj.optString("hostname", ip).ifBlank { ip },
                version = obj.optString("version", "1.8.0"),
                focusActive = obj.optBoolean("focus_active", false),
                lastSeenMs = System.currentTimeMillis(),
            )
        }.getOrNull()
    }

    private fun getBroadcastAddresses(): List<InetAddress> {
        val list = mutableListOf<InetAddress>()
        runCatching { list.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue
                for (addr in iface.interfaceAddresses) {
                    val bcast = addr.broadcast
                    if (bcast is Inet4Address && !list.contains(bcast)) {
                        list.add(bcast)
                    }
                }
            }
        }
        return list
    }
}
