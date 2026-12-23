package com.lockin.studyguard.blocker

import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks real user engagement (scrolls, clicks, typing, stylus/touch input) per app
 * and confirmed A/L YouTube video context so idle open PDF viewers or paused videos
 * are NEVER falsely counted as real working time.
 */
object ActiveEngagementTracker {
    private val lastInteractionByPkg = ConcurrentHashMap<String, Long>()

    @Volatile
    var lastAnyInteractionMs: Long = 0L
        private set

    @Volatile
    var lastForegroundPackage: String = ""
        private set

    @Volatile
    var lastConfirmedAlVideoTitle: String = ""
        private set

    @Volatile
    var lastConfirmedAlVideoMs: Long = 0L
        private set

    fun markForeground(packageName: String) {
        if (packageName.isNotBlank()) {
            lastForegroundPackage = packageName
        }
    }

    fun markUserInteraction(packageName: String) {
        val now = System.currentTimeMillis()
        lastAnyInteractionMs = now
        if (packageName.isNotBlank()) {
            lastInteractionByPkg[packageName] = now
        }
    }

    fun wasRecentlyInteracting(packageName: String, windowMs: Long = 60_000L): Boolean {
        val now = System.currentTimeMillis()
        val pkgLast = lastInteractionByPkg[packageName] ?: 0L
        if (now - pkgLast <= windowMs) return true
        // Also allow touch interaction start events where packageName is occasionally null
        if (packageName == lastForegroundPackage && now - lastAnyInteractionMs <= windowMs) return true
        return false
    }

    fun markAlVideoConfirmed(title: String) {
        lastConfirmedAlVideoTitle = title.trim().take(90)
        lastConfirmedAlVideoMs = System.currentTimeMillis()
    }

    fun hasRecentAlVideo(windowMs: Long = 180_000L): Boolean {
        return lastConfirmedAlVideoMs > 0L && (System.currentTimeMillis() - lastConfirmedAlVideoMs) <= windowMs
    }

    fun isLikelyPdfOrStudyReader(packageName: String, label: String): Boolean {
        val s = "$packageName $label".lowercase()
        return s.contains("pdf") ||
            s.contains("foxit") ||
            s.contains("adobe.reader") ||
            s.contains("acrobat") ||
            s.contains("xodo") ||
            s.contains("notes") ||
            s.contains("goodnotes") ||
            s.contains("onenote") ||
            s.contains("anki") ||
            s.contains("obsidian") ||
            s.contains("notion") ||
            s.contains("wps") ||
            s.contains("readera") ||
            s.contains("moonreader") ||
            s.contains("office") ||
            s.contains("docs") ||
            s.contains("study")
    }
}
