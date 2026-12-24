package com.lockin.studyguard.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * Ultra-fast O(1) HashSet n-gram matcher backed by 118,000+ GCE A/L
 * Physics, Combined Maths & ICT keywords bundled in assets/al_keywords_100k.txt.gz.
 */
object AlKeywordCorpus {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var corpusSet: Set<String> = emptySet()

    @Volatile
    private var loading = false

    private val SINHALA_AL_ROOTS = listOf(
        "උසස් පෙළ", "භෞතික", "සංයුක්ත", "ගණිත", "තොරතුරු", "තාක්ෂණ",
        "පසුගිය ප්‍රශ්න", "බහුවරණ", "ව්‍යුහගත", "රචනා", "යාන්ත්‍ර",
        "දෝලන", "තරංග", "තාප", "ගුරුත්වාකර්ෂණ", "විද්‍යුත්", "චුම්බක",
        "ධාරා", "ඉලෙක්ට්‍රොනික", "පදාර්ථ", "විකිරණ", "අවකලන", "අනුකලන",
        "ත්‍රිකෝණමිති", "සංකීර්ණ", "න්‍යාස", "දෛශික", "ස්ථිතික", "ගතික",
        "සම්භාවිතා", "සංඛ්‍යාන", "තර්ක ද්වාර", "බූලියන්", "දත්ත සමුදාය",
        "පරිගණක ජාල", "මෙහෙයුම් පද්ධති", "පයිතන්", "කුප්පිය", "පේපර්",
    )

    private val TOKEN_SPLIT_REGEX = Regex("""[^a-z0-9/\-\u0D80-\u0DFF\u0B80-\u0BFF]+""")

    fun preloadAsync(context: Context) {
        if (corpusSet.isNotEmpty() || loading) return
        loading = true
        val appCtx = context.applicationContext
        scope.launch {
            loadBlocking(appCtx)
        }
    }

    fun loadBlocking(context: Context): Set<String> {
        if (corpusSet.isNotEmpty()) return corpusSet
        synchronized(this) {
            if (corpusSet.isNotEmpty()) return corpusSet
            val loaded = HashSet<String>(131_072)
            runCatching {
                context.assets.open("al_keywords_100k.txt.gz").use { raw ->
                    GZIPInputStream(raw).use { gz ->
                        BufferedReader(InputStreamReader(gz, Charsets.UTF_8)).use { reader ->
                            while (true) {
                                val line = reader.readLine() ?: break
                                val trimmed = line.trim()
                                if (trimmed.length >= 2) {
                                    loaded.add(trimmed)
                                }
                            }
                        }
                    }
                }
            }
            if (loaded.isEmpty()) {
                loaded.addAll(defaultAlKeywords().map { it.lowercase() })
            }
            corpusSet = loaded
            loading = false
            return corpusSet
        }
    }

    fun loadedCount(): Int = corpusSet.size

    /**
     * Matches any YouTube title/channel/screen text against:
     *  1. Whitelisted A/L channels
     *  2. Sinhala Unicode A/L Physics / Maths / ICT roots
     *  3. O(1) 1..4-gram HashSet lookup across 118,000+ Physics, Combined Maths & ICT keywords
     *  4. User's custom keywords
     */
    fun findMatch(
        text: String,
        customKeywords: List<String>,
        whitelistedChannels: List<String>,
    ): String? {
        val lower = text.lowercase()
        if (lower.isBlank()) return null

        // 1. Whitelisted channels
        for (ch in whitelistedChannels) {
            val clean = ch.trim().lowercase()
            if (clean.length >= 3 && lower.contains(clean)) {
                return "Channel: $ch"
            }
        }

        // 2. Sinhala Unicode roots
        for (root in SINHALA_AL_ROOTS) {
            if (lower.contains(root)) {
                return "A/L Sinhala: $root"
            }
        }

        // 3. O(1) 1..4-gram lookup across 118k+ corpus (or default keywords in JVM tests)
        val set = if (corpusSet.isNotEmpty()) corpusSet else defaultAlKeywords().map { it.lowercase() }.toSet()
        val tokens = TOKEN_SPLIT_REGEX.split(lower).filter { it.isNotEmpty() }
        val maxN = 4
        for (i in tokens.indices) {
            var phrase = tokens[i]
            if (set.contains(phrase)) return phrase
            var n = 2
            while (n <= maxN && i + n <= tokens.size) {
                phrase = "$phrase ${tokens[i + n - 1]}"
                if (set.contains(phrase)) return phrase
                n++
            }
        }

        // 4. Custom user keywords
        for (kw in customKeywords) {
            val clean = kw.trim().lowercase()
            if (clean.length >= 2 && lower.contains(clean)) {
                return clean
            }
        }
        return null
    }
}
