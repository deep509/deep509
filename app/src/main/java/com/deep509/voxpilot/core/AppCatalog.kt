package com.deep509.voxpilot.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import java.util.Locale

/**
 * Pure matching logic separated from Android Context so it can be unit-tested cleanly.
 */
object AppMatcher {

    private val ALIASES: Map<String, List<String>> = mapOf(
        "yt" to listOf("youtube"),
        "you tube" to listOf("youtube"),
        "wa" to listOf("whatsapp"),
        "whats app" to listOf("whatsapp"),
        "ig" to listOf("instagram"),
        "insta" to listOf("instagram"),
        "fb" to listOf("facebook"),
        "tg" to listOf("telegram"),
        "msg" to listOf("messages", "messaging"),
        "sms" to listOf("messages", "messaging"),
        "dialer" to listOf("phone", "contacts"),
        "call" to listOf("phone"),
        "cam" to listOf("camera"),
        "calc" to listOf("calculator"),
        "cal" to listOf("calendar"),
        "play store" to listOf("google play store", "play store"),
        "playstore" to listOf("google play store", "play store"),
        "gpay" to listOf("google pay", "gpay"),
        "maps" to listOf("google maps", "maps"),
        "mail" to listOf("gmail", "email"),
        "browser" to listOf("chrome", "firefox", "brave", "edge", "samsung internet"),
        "music" to listOf("youtube music", "spotify", "music"),
        "gallery" to listOf("photos", "gallery"),
        "settings" to listOf("settings"),
        "clock" to listOf("clock", "alarms"),
        "notes" to listOf("keep notes", "notes", "samsung notes"),
        "files" to listOf("files", "my files", "file manager")
    )

    fun normalize(input: String): String {
        return input
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Ranks installed apps against a spoken app query and returns the best match
     * (or null when confidence is too low).
     */
    fun findBestMatch(query: String, apps: List<InstalledApp>): InstalledApp? {
        val normQuery = normalize(query)
        if (normQuery.isBlank() || apps.isEmpty()) return null

        val candidateTerms = buildList {
            add(normQuery)
            ALIASES[normQuery]?.let { addAll(it) }
            val stripped = normQuery
                .removeSuffix(" app")
                .removePrefix("the ")
                .trim()
            if (stripped.isNotBlank() && stripped != normQuery) {
                add(stripped)
                ALIASES[stripped]?.let { addAll(it) }
            }
        }

        var bestApp: InstalledApp? = null
        var bestScore = 0

        for (app in apps) {
            val label = app.normalizedLabel
            if (label.isBlank()) continue
            val pkgTail = normalize(app.packageName.substringAfterLast('.'))

            for (term in candidateTerms) {
                val score = when {
                    label == term -> 100
                    label.startsWith("$term ") -> 92
                    label.split(" ").contains(term) -> 85
                    term.length >= 3 && label.startsWith(term) -> 78
                    term.length >= 3 && label.contains(term) -> 70
                    term.length >= 3 && pkgTail == term -> 68
                    term.length >= 4 && term.contains(label) && label.length >= 4 -> 58
                    else -> {
                        val sim = diceSimilarity(term, label)
                        if (sim >= 0.65) (sim * 75).toInt() else 0
                    }
                }
                if (score > bestScore) {
                    bestScore = score
                    bestApp = app
                }
            }
        }
        return if (bestScore >= 50) bestApp else null
    }

    private fun diceSimilarity(a: String, b: String): Double {
        if (a.length < 2 || b.length < 2) return 0.0
        val aBigrams = (0 until a.length - 1).map { a.substring(it, it + 2) }.toSet()
        val bBigrams = (0 until b.length - 1).map { b.substring(it, it + 2) }.toSet()
        val overlap = aBigrams.intersect(bBigrams).size
        return (2.0 * overlap) / (aBigrams.size + bBigrams.size)
    }
}

/**
 * Discovers EVERY launchable app on the device and resolves spoken names to packages.
 */
class AppCatalog(private val context: Context) {

    @Volatile
    private var cachedApps: List<InstalledApp> = emptyList()

    fun refresh(): List<InstalledApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        val seenPackages = HashSet<String>()
        val result = ArrayList<InstalledApp>(resolveInfos.size)

        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            if (!seenPackages.add(pkg)) continue
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isBlank()) continue
            result.add(
                InstalledApp(
                    label = label,
                    packageName = pkg,
                    normalizedLabel = AppMatcher.normalize(label)
                )
            )
        }
        result.sortBy { it.normalizedLabel }
        cachedApps = result
        return result
    }

    fun getAll(): List<InstalledApp> {
        val existing = cachedApps
        return if (existing.isNotEmpty()) existing else refresh()
    }

    fun find(query: String): InstalledApp? {
        return AppMatcher.findBestMatch(query, getAll())
    }

    fun getCompactSummary(limit: Int = 80): String {
        val priorityTokens = listOf(
            "whatsapp", "youtube", "instagram", "telegram", "spotify", "chrome",
            "gmail", "maps", "phone", "messages", "camera", "settings", "clock",
            "photos", "pay", "phonepe", "paytm", "swiggy", "zomato", "uber", "amazon", "flipkart"
        )
        val all = getAll()
        val (priority, rest) = all.partition { app ->
            priorityTokens.any { token ->
                app.normalizedLabel == token ||
                    app.normalizedLabel.split(" ").contains(token) ||
                    app.packageName.contains(token)
            }
        }
        return (priority + rest).take(limit).joinToString(", ") { it.label }
    }
}
