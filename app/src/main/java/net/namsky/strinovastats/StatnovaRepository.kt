package net.namsky.strinovastats

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Public Statnova integration. Each installation configures its own numeric in-game UID. */
object StatnovaRepository {
    private const val PREFS = "strinova_stats_cache"
    private const val PREF_PLAYER_UID = "player_uid"
    private const val PREF_WEBVIEW_UA = "statnova_webview_user_agent"
    private const val PREF_FORCE_BOOTSTRAP = "force_session_bootstrap"
    private const val PREF_RANK_BADGE_URL = "statnova_rank_badge_url"
    private const val PREF_CHARACTER_ART_URL = "statnova_character_art_url"
    private const val PREF_RANK_BADGE_NAME = "statnova_rank_badge_name"

    class SessionRequiredException(message: String = "Statnova session is missing or expired") : Exception(message)
    class ApiException(val statusCode: Int, message: String) : Exception(message)
    class ApiPayloadException(message: String) : Exception(message)

    data class RefreshOutcome(
        val success: Boolean,
        val status: String,
        val message: String = ""
    )

    fun currentUid(context: Context): String? = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(PREF_PLAYER_UID, null)
        ?.trim()
        ?.takeIf { it.matches(Regex("[0-9]{4,15}")) }

    fun profileUrl(context: Context): String? = currentUid(context)?.let { "https://statnova.net/player/$it" }
    fun profileApi(context: Context): String? = currentUid(context)?.let { "https://api.statnova.net/api/players/$it" }
    fun summaryApi(context: Context): String? = profileApi(context)?.plus("/summary")

    /** Save the player UID selected by the installer. No user/account is hard-coded in the APK. */
    fun setPlayerUid(context: Context, rawUid: String): Boolean {
        val uid = rawUid.trim()
        if (!uid.matches(Regex("[0-9]{4,15}"))) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val oldUid = prefs.getString(PREF_PLAYER_UID, null)
        if (oldUid == uid) return true

        prefs.edit()
            .putString(PREF_PLAYER_UID, uid)
            .remove("profile")
            .remove("summary")
            .remove("last_success_ms")
            .remove("last_error")
            .remove("last_error_status")
            .remove(PREF_RANK_BADGE_URL)
            .remove(PREF_RANK_BADGE_NAME)
            .remove(PREF_CHARACTER_ART_URL)
            .putBoolean(PREF_FORCE_BOOTSTRAP, currentCookieHeader() == null)
            .apply()

        File(context.filesDir, "player_main_character.webp").delete()
        context.filesDir.listFiles()?.filter { it.name.startsWith("rank_badge_") }?.forEach { it.delete() }
        return true
    }

    fun saveWebViewUserAgent(context: Context, userAgent: String) {
        if (userAgent.isNotBlank()) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(PREF_WEBVIEW_UA, userAgent).apply()
        }
    }

    fun saveCharacterArtSource(context: Context, rawUrl: String?): Boolean {
        val candidate = rawUrl?.trim().orEmpty()
        val uri = runCatching { Uri.parse(candidate) }.getOrNull() ?: return false
        val normalized = when {
            uri.scheme == "https" && uri.host == "statnova.net" -> uri.toString()
            candidate.startsWith("/game/art/") -> "https://statnova.net$candidate"
            else -> return false
        }
        val checked = runCatching { Uri.parse(normalized) }.getOrNull() ?: return false
        val path = checked.path.orEmpty()
        if (checked.scheme != "https" || checked.host != "statnova.net" ||
            !path.matches(Regex("/game/art/[0-9]+\\.webp"))) return false

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PREF_CHARACTER_ART_URL, normalized).apply()
        return true
    }

    /** Every public user's artwork is discovered from their own Statnova profile. */
    fun characterArtUrl(context: Context): String? = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(PREF_CHARACTER_ART_URL, null)
        ?.takeIf { it.startsWith("https://statnova.net/game/art/") && it.endsWith(".webp") }

    fun saveRankBadgeSource(context: Context, rawUrl: String?, altText: String?): Boolean {
        val candidate = rawUrl?.trim().orEmpty()
        if (candidate.isBlank()) {
            clearRankBadgeSource(context)
            return false
        }
        val uri = runCatching { Uri.parse(candidate) }.getOrNull() ?: run {
            clearRankBadgeSource(context)
            return false
        }
        val normalized = when {
            uri.scheme == "https" && uri.host == "statnova.net" -> uri.toString()
            candidate.startsWith("/game/badge/") -> "https://statnova.net$candidate"
            else -> {
                clearRankBadgeSource(context)
                return false
            }
        }
        val checked = runCatching { Uri.parse(normalized) }.getOrNull() ?: return false
        val path = checked.path.orEmpty()
        if (checked.scheme != "https" || checked.host != "statnova.net" ||
            !path.startsWith("/game/badge/") || !path.endsWith(".webp")) {
            clearRankBadgeSource(context)
            return false
        }

        val rankName = altText?.trim()?.takeIf { it.isNotBlank() && it.length <= 48 }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(PREF_RANK_BADGE_URL, normalized)
            .apply {
                if (rankName != null) putString(PREF_RANK_BADGE_NAME, rankName)
                else remove(PREF_RANK_BADGE_NAME)
            }
            .apply()
        return true
    }

    private fun clearRankBadgeSource(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(PREF_RANK_BADGE_URL).remove(PREF_RANK_BADGE_NAME).apply()
    }

    fun rankBadgeUrl(context: Context): String? = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(PREF_RANK_BADGE_URL, null)
        ?.takeIf { it.startsWith("https://statnova.net/game/badge/") && it.endsWith(".webp") }

    fun rankBadgeName(context: Context): String? = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(PREF_RANK_BADGE_NAME, null)
        ?.takeIf { it.isNotBlank() }

    fun rankBadgeCacheFileName(url: String): String =
        "rank_badge_${Integer.toHexString(url.hashCode())}.webp"

    fun currentCookieHeader(): String? {
        val cookie = runCatching {
            CookieManager.getInstance().getCookie("https://api.statnova.net/api/players")
        }.getOrNull()?.trim().orEmpty()
        return cookie.takeIf { cookieValue -> cookieValue.split(';').any { it.trim().startsWith("sn_s=") } }
    }

    fun hasUsableSession(context: Context): Boolean {
        if (currentUid(context) == null) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !prefs.getBoolean(PREF_FORCE_BOOTSTRAP, false) && currentCookieHeader() != null
    }

    fun requiresFreshSession(context: Context): Boolean = context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(PREF_FORCE_BOOTSTRAP, false)

    fun markSessionNeedsBootstrap(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_FORCE_BOOTSTRAP, true).apply()
    }

    fun markSessionReady(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(PREF_FORCE_BOOTSTRAP, false).apply()
    }

    fun refreshAndCache(context: Context): RefreshOutcome {
        val uid = currentUid(context)
            ?: return RefreshOutcome(false, "SETUP", "Hãy mở ứng dụng và nhập UID Strinova trước.")
        val profileAddress = profileApi(context)!!
        val summaryAddress = summaryApi(context)!!
        val profilePage = profileUrl(context)!!
        val cookie = currentCookieHeader() ?: run {
            markSessionNeedsBootstrap(context)
            return RefreshOutcome(false, "CONNECT", "Không tìm thấy session sn_s của Statnova.")
        }

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val userAgent = prefs.getString(PREF_WEBVIEW_UA, null)
            ?.takeIf { it.isNotBlank() }
            ?: "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        val executor = Executors.newFixedThreadPool(2)
        return try {
            val profileFuture = executor.submit(Callable<JSONObject> {
                fetchJson(profileAddress, cookie, userAgent, profilePage).also { validateProfile(it, uid) }
            })
            val summaryFuture = executor.submit(Callable<JSONObject> {
                fetchJson(summaryAddress, cookie, userAgent, profilePage).also(::validateSummary)
            })

            val profile = profileFuture.get(18, TimeUnit.SECONDS)
            val summaryResult = runCatching { summaryFuture.get(18, TimeUnit.SECONDS) }
            val summary = summaryResult.getOrNull()
            val summaryFailure = summaryResult.exceptionOrNull()?.let(::rootCause)

            prefs.edit()
                .putString("profile", profile.toString())
                .apply {
                    if (summary != null) putString("summary", summary.toString())
                    putLong("last_success_ms", System.currentTimeMillis())
                }
                .apply()
            markSessionReady(context)

            if (summary != null) {
                prefs.edit().remove("last_error").remove("last_error_status").apply()
                RefreshOutcome(true, "LIVE", "Đã cập nhật hồ sơ và thống kê.")
            } else {
                val detail = summaryFailure?.message?.take(120) ?: "Summary endpoint không trả về dữ liệu hợp lệ."
                recordError(context, "SUMMARY", detail)
                RefreshOutcome(true, "PARTIAL", "Đã tải hồ sơ; thống kê tạm thời chưa có: $detail")
            }
        } catch (e: java.util.concurrent.TimeoutException) {
            recordError(context, "TIMEOUT", "Statnova API request timed out.")
            RefreshOutcome(false, "TIMEOUT", "Yêu cầu Statnova quá thời gian chờ.")
        } catch (e: Exception) {
            val root = rootCause(e)
            when (root) {
                is SessionRequiredException -> {
                    markSessionNeedsBootstrap(context)
                    recordError(context, "SESSION", root.message ?: "Session required")
                    RefreshOutcome(false, "CONNECT", root.message ?: "Phiên Statnova hết hạn; cần kết nối lại.")
                }
                is ApiException -> {
                    if (root.statusCode == 401) markSessionNeedsBootstrap(context)
                    val status = if (root.statusCode == 403 || root.statusCode == 429) "BLOCKED" else "HTTP ${root.statusCode}"
                    recordError(context, status, root.message ?: status)
                    RefreshOutcome(false, status, root.message ?: status)
                }
                is java.net.SocketTimeoutException -> {
                    recordError(context, "TIMEOUT", "Statnova API connection timed out.")
                    RefreshOutcome(false, "TIMEOUT", "Kết nối Statnova quá thời gian chờ.")
                }
                is ApiPayloadException -> {
                    recordError(context, "BAD DATA", root.message ?: "Invalid API data")
                    RefreshOutcome(false, "BAD DATA", root.message ?: "Dữ liệu Statnova không hợp lệ.")
                }
                else -> {
                    val message = root.message?.take(120) ?: root.javaClass.simpleName
                    recordError(context, "NETWORK", message)
                    RefreshOutcome(false, "NETWORK", message)
                }
            }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun fetchJson(address: String, cookie: String, userAgent: String, referer: String): JSONObject {
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json, text/plain, */*")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("Pragma", "no-cache")
            setRequestProperty("Origin", "https://statnova.net")
            setRequestProperty("Referer", referer)
            setRequestProperty("Cookie", cookie)
            setRequestProperty("User-Agent", userAgent)
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val parsed = runCatching { JSONObject(body) }.getOrNull()
            if (parsed?.optString("error") == "session_required") {
                throw SessionRequiredException("Statnova từ chối session (session_required).")
            }
            if (code !in 200..299) throw ApiException(code, "Statnova trả về HTTP $code")
            if (parsed == null) throw ApiPayloadException("Statnova trả về dữ liệu không phải JSON.")
            val data = parsed.optJSONObject("data") ?: parsed
            if (data.has("error")) {
                val apiError = data.optString("error", "unknown_error")
                if (apiError == "session_required") throw SessionRequiredException()
                throw ApiPayloadException("Statnova API error: $apiError")
            }
            return data
        } finally {
            connection.disconnect()
        }
    }

    private fun validateProfile(profile: JSONObject, expectedUid: String) {
        if (profile.optString("nick").isBlank() || profile.optString("player_id") != expectedUid) {
            throw ApiPayloadException("Hồ sơ trả về không khớp UID $expectedUid.")
        }
    }

    private fun validateSummary(summary: JSONObject) {
        if (!summary.has("matches") && !summary.has("characters") && !summary.has("maps") && !summary.has("wins")) {
            throw ApiPayloadException("Summary không có các trường thống kê nhận diện được.")
        }
    }

    private fun rootCause(error: Throwable): Throwable {
        var current = error
        while (current.cause != null && current.cause !== current) current = current.cause!!
        return current
    }

    private fun recordError(context: Context, status: String, message: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("last_error_status", status)
            .putString("last_error", message.take(180))
            .apply()
    }
}
