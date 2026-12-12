package net.namsky.strinovastats

import android.app.PendingIntent
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

class StatsWidgetProvider : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        schedulePeriodicRefresh(context.applicationContext)
    }

    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_PERIODIC_WORK)
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_REFRESH_WORK)
        super.onDisabled(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val hasCache = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("profile")
        val status = when {
            StatnovaRepository.currentUid(context) == null -> "SETUP"
            hasCache -> "CACHE"
            StatnovaRepository.hasUsableSession(context) -> "UPDATING"
            else -> "CONNECT"
        }
        renderFromCache(context, appWidgetManager, appWidgetId, status)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AppWidgetManager.ACTION_APPWIDGET_UPDATE, ACTION_REFRESH -> {
                val manager = AppWidgetManager.getInstance(context)
                val ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)
                    ?: manager.getAppWidgetIds(ComponentName(context, StatsWidgetProvider::class.java))
                val uidMissing = StatnovaRepository.currentUid(context) == null
                val hasCache = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("profile")
                val initialStatus = when {
                    uidMissing -> "SETUP"
                    StatnovaRepository.hasUsableSession(context) -> "UPDATING"
                    hasCache -> "CACHE"
                    else -> "CONNECT"
                }
                ids.forEach { renderFromCache(context, manager, it, initialStatus) }
                if (!uidMissing) requestRefresh(context.applicationContext, fetchApi = true, status = initialStatus)
                return
            }
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_REFRESH = "net.namsky.strinovastats.REFRESH"
        private const val PREFS = "strinova_stats_cache"
        private const val UNIQUE_REFRESH_WORK = "strinova-statnova-widget-refresh"
        private const val UNIQUE_PERIODIC_WORK = "strinova-statnova-widget-periodic-refresh"
        private const val COMPACT_LAYOUT_HEIGHT_DP = 185
        private const val CHARACTER_CACHE_FILE = "player_main_character.webp"

        @Volatile private var cachedCharacter: Bitmap? = null

        private fun schedulePeriodicRefresh(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val periodic = PeriodicWorkRequestBuilder<RefreshWidgetWorker>(30, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setInputData(workDataOf(
                    RefreshWidgetWorker.KEY_FETCH_API to true,
                    RefreshWidgetWorker.KEY_STATUS to "UPDATING"
                ))
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                periodic
            )
        }

        fun requestRefresh(context: Context, fetchApi: Boolean = true, status: String = "UPDATING") {
            val request = OneTimeWorkRequestBuilder<RefreshWidgetWorker>()
                .setInputData(workDataOf(
                    RefreshWidgetWorker.KEY_FETCH_API to fetchApi,
                    RefreshWidgetWorker.KEY_STATUS to status
                ))
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_REFRESH_WORK, ExistingWorkPolicy.REPLACE, request)
        }

        fun performWorkerRefresh(context: Context, fetchApi: Boolean, requestedStatus: String) {
            var shownStatus = requestedStatus
            val uid = StatnovaRepository.currentUid(context)
            if (uid == null) {
                shownStatus = "SETUP"
            } else if (fetchApi) {
                val hasCache = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("profile")
                if (!StatnovaRepository.hasUsableSession(context)) {
                    shownStatus = if (hasCache) "CACHE" else "CONNECT"
                } else {
                    val outcome = StatnovaRepository.refreshAndCache(context)
                    val cacheAvailable = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("profile")
                    shownStatus = if (!outcome.success && cacheAvailable) "CACHE" else outcome.status
                }
            }

            val shouldFetchArtwork = uid != null && (
                (!fetchApi && requestedStatus in setOf("LIVE", "PARTIAL")) ||
                    (fetchApi && StatnovaRepository.hasUsableSession(context))
                )
            if (shouldFetchArtwork) {
                val artUrl = StatnovaRepository.characterArtUrl(context)
                if (artUrl != null) {
                    loadImage(context, artUrl, CHARACTER_CACHE_FILE, fadeBottom = true)?.let { cachedCharacter = it }
                }
                val badgeUrl = StatnovaRepository.rankBadgeUrl(context)
                if (badgeUrl != null) loadImage(context, badgeUrl, StatnovaRepository.rankBadgeCacheFileName(badgeUrl), false)
            }
            refreshWidgets(context, shownStatus)
        }

        fun clearCharacterCache() {
            // Do not recycle here: a previous RemoteViews parcel may still hold the bitmap.
            cachedCharacter = null
        }

        fun refreshWidgets(context: Context, status: String) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val profile = prefs.getString("profile", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val summary = prefs.getString("summary", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, StatsWidgetProvider::class.java))
            ids.forEach { render(context, manager, it, profile, summary, status) }
        }

        private fun renderFromCache(context: Context, manager: AppWidgetManager, widgetId: Int, status: String) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val profile = prefs.getString("profile", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val summary = prefs.getString("summary", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            render(context, manager, widgetId, profile, summary, status)
        }

        private fun render(
            context: Context,
            manager: AppWidgetManager,
            widgetId: Int,
            profile: JSONObject?,
            summary: JSONObject?,
            status: String
        ) {
            val options = manager.getAppWidgetOptions(widgetId)
            val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            val availableHeight = when {
                minHeight > 0 -> minHeight
                maxHeight > 0 -> maxHeight
                else -> 200
            }
            val compact = availableHeight < COMPACT_LAYOUT_HEIGHT_DP
            val layoutId = if (compact) R.layout.widget_stats_compact else R.layout.widget_stats
            val views = RemoteViews(context.packageName, layoutId)

            val customBackground = loadCustomBackground(context)
            if (customBackground != null) views.setImageViewBitmap(R.id.widget_bg, customBackground)
            else views.setImageViewResource(R.id.widget_bg, R.drawable.widget_bg)

            val glass = createGlassPanel(context, if (compact) 800 else 1000, if (compact) 132 else 164, if (compact) 9f else 12f)
            views.setImageViewBitmap(R.id.widget_stats_panel_bg, glass)

            val uid = StatnovaRepository.currentUid(context)
            val ladder = profile?.optJSONObject("ladder")
            val career = profile?.optJSONObject("career")
            val ranked = career?.optJSONObject("ranked")

            val nick = profile?.optString("nick")
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?.uppercase(Locale.ROOT) ?: if (uid == null) "NHẬP UID" else "—"
            val level = profile?.intValue("level")?.takeIf { it > 0 }
            val rankPosition = profile?.intValue("rank_pos")?.takeIf { it > 0 }
            val globalPosition = ladder?.intValue("global_rank")?.takeIf { it > 0 }
            val rankName = StatnovaRepository.rankBadgeName(context)?.uppercase(Locale.ROOT) ?: "—"

            val games = ranked?.intValue("games") ?: summary?.intValue("matches") ?: 0
            val wins = ranked?.intValue("wins") ?: summary?.intValue("wins") ?: 0
            val kills = ranked?.intValue("kills") ?: summary?.intValue("kills") ?: 0
            val deaths = ranked?.intValue("deaths") ?: summary?.intValue("deaths") ?: 0
            val adr = ranked?.doubleValue("adr") ?: summary?.doubleValue("adr")

            val winRate = if (games > 0) "${(wins * 100.0 / games).toInt()}%" else "—"
            val kd = if (deaths > 0) String.format(Locale.US, "%.2f", kills.toDouble() / deaths) else "—"
            val adrText = adr?.let { it.toInt().toString() } ?: "—"
            val meta = buildList {
                level?.let { add("CẤP $it") }
                rankPosition?.let { add("TOP #$it") }
                    ?: globalPosition?.let { add("TOP TOÀN CẦU #$it") }
            }.joinToString("  ·  ").ifBlank { "CHƯA CÓ DỮ LIỆU HẠNG" }

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val lastSuccess = prefs.getLong("last_success_ms", 0L)
            views.setTextViewText(R.id.widget_name, nick)
            views.setTextViewText(R.id.widget_rank_name, rankName)
            views.setTextViewText(R.id.widget_rank_meta, if (uid == null) "MỞ ỨNG DỤNG ĐỂ THIẾT LẬP" else meta)
            views.setTextViewText(R.id.widget_wr, if (uid == null) "—" else winRate)
            views.setTextViewText(R.id.widget_kd, if (uid == null) "—" else kd)
            views.setTextViewText(R.id.widget_adr, if (uid == null) "—" else adrText)
            views.setTextViewText(R.id.widget_games, if (uid != null && games > 0) games.toString() else "—")

            val updatedText = when {
                uid == null -> "MỞ ỨNG DỤNG ĐỂ NHẬP UID STRINOVA"
                status == "PARTIAL" -> "ĐÃ TẢI HỒ SƠ · THIẾU THỐNG KÊ"
                lastSuccess > 0L && status != "LIVE" -> {
                    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, Locale.getDefault())
                        .format(java.util.Date(lastSuccess))
                    "CẬP NHẬT $time"
                }
                else -> when (status) {
                    "CONNECT" -> "CHẠM LÀM MỚI ĐỂ KẾT NỐI STATNOVA"
                    "UPDATING" -> "ĐANG ĐỒNG BỘ DỮ LIỆU"
                    "LIVE" -> "VỪA CẬP NHẬT"
                    "CACHE" -> "ĐANG DÙNG DỮ LIỆU ĐÃ LƯU"
                    "SETUP" -> "MỞ ỨNG DỤNG ĐỂ NHẬP UID STRINOVA"
                    "BLOCKED" -> "STATNOVA TỪ CHỐI YÊU CẦU · THỬ LẠI SAU"
                    "TIMEOUT" -> "KẾT NỐI QUÁ THỜI GIAN · DÙNG DỮ LIỆU ĐÃ LƯU"
                    "NETWORK" -> "KHÔNG CÓ MẠNG · DÙNG DỮ LIỆU ĐÃ LƯU"
                    "BAD DATA" -> "DỮ LIỆU TRẢ VỀ KHÔNG HỢP LỆ"
                    else -> prefs.getString("last_error", status) ?: status
                }
            }
            views.setTextViewText(R.id.widget_updated, updatedText)

            // Both action glyphs stay deliberately subtle: 20% opacity, no chip or label.
            views.setImageViewResource(R.id.widget_refresh_action, R.drawable.ic_refresh_action)
            views.setContentDescription(R.id.widget_refresh_action, "Cập nhật dữ liệu")
            views.setImageViewResource(R.id.widget_upload_action, R.drawable.ic_upload_action)
            views.setContentDescription(R.id.widget_upload_action, "Thay ảnh nền")

            val character = cachedCharacter ?: readCachedImage(context, CHARACTER_CACHE_FILE, true)
            if (uid != null && character != null) {
                views.setImageViewBitmap(R.id.widget_character, character)
                views.setViewVisibility(R.id.widget_character, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_character, View.GONE)
            }

            val badgeUrl = StatnovaRepository.rankBadgeUrl(context)
            val badge = badgeUrl?.let { readCachedImage(context, StatnovaRepository.rankBadgeCacheFileName(it), false) }
            if (uid != null && badge != null) {
                views.setImageViewBitmap(R.id.widget_rank_badge, badge)
                views.setViewVisibility(R.id.widget_rank_badge, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_rank_badge, View.GONE)
            }

            val profileUrl = StatnovaRepository.profileUrl(context)
            val rootIntent = if (profileUrl != null) {
                Intent(Intent.ACTION_VIEW, Uri.parse(profileUrl))
            } else {
                Intent(context, MainActivity::class.java)
            }
            val openProfile = PendingIntent.getActivity(
                context, widgetId + 100, rootIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openProfile)

            val refreshIntent = when {
                uid == null -> Intent(context, MainActivity::class.java)
                StatnovaRepository.hasUsableSession(context) -> Intent(context, StatsWidgetProvider::class.java).apply { action = ACTION_REFRESH }
                else -> Intent(context, SessionBootstrapActivity::class.java)
            }
            val refreshPendingIntent = if (uid != null && StatnovaRepository.hasUsableSession(context)) {
                PendingIntent.getBroadcast(
                    context, widgetId + 10_000, refreshIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getActivity(
                    context, widgetId + 20_000, refreshIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            views.setOnClickPendingIntent(R.id.widget_refresh_action, refreshPendingIntent)

            val uploadIntent = Intent(context, MainActivity::class.java).apply {
                action = MainActivity.ACTION_PICK_BACKGROUND
            }
            val uploadPendingIntent = PendingIntent.getActivity(
                context, widgetId + 30_000, uploadIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_upload_action, uploadPendingIntent)
            manager.updateAppWidget(widgetId, views)
        }

        private fun loadImage(context: Context, address: String, fileName: String, fadeBottom: Boolean): Bitmap? {
            val cached = readCachedImage(context, fileName, fadeBottom)
            if (cached != null) return cached
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val userAgent = prefs.getString("statnova_webview_user_agent", null)
                ?: "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            val connection = runCatching {
                (URL(address).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 10_000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                    setRequestProperty("Referer", StatnovaRepository.profileUrl(context) ?: "https://statnova.net/")
                    setRequestProperty("User-Agent", userAgent)
                }
            }.getOrNull() ?: return null
            return try {
                if (connection.responseCode !in 200..299) return null
                val bytes = connection.inputStream.use { it.readBytes() }
                if (bytes.isEmpty() || bytes.size > 5 * 1024 * 1024) return null
                val file = File(context.filesDir, fileName)
                val temp = File(context.filesDir, "$fileName.tmp")
                temp.writeBytes(bytes)
                if (!temp.renameTo(file)) {
                    file.writeBytes(bytes)
                    temp.delete()
                }
                decodeScaled(bytes, fadeBottom)
            } catch (_: Exception) {
                null
            } finally {
                connection.disconnect()
            }
        }

        private fun readCachedImage(context: Context, fileName: String, fadeBottom: Boolean): Bitmap? {
            val file = File(context.filesDir, fileName)
            if (!file.isFile || file.length() <= 0L) return null
            return runCatching { decodeScaled(file.readBytes(), fadeBottom) }.getOrNull()
        }

        private fun decodeScaled(bytes: ByteArray, fadeBottom: Boolean): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > 600 || bounds.outHeight / sample > 820) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample.coerceAtLeast(1)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
            if (!fadeBottom) return decoded
            return fadeCharacterBottom(trimTransparentBounds(decoded))
        }

        private fun trimTransparentBounds(source: Bitmap): Bitmap {
            if (!source.hasAlpha()) return source
            val width = source.width
            val height = source.height
            val row = IntArray(width)
            var minX = width
            var minY = height
            var maxX = -1
            var maxY = -1
            for (y in 0 until height) {
                source.getPixels(row, 0, width, 0, y, width, 1)
                for (x in 0 until width) {
                    if (((row[x] ushr 24) and 0xFF) > 48) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX < minX || maxY < minY) return source
            val contentWidth = maxX - minX + 1
            val contentHeight = maxY - minY + 1
            if (contentWidth < width * 0.12f || contentHeight < height * 0.18f) return source
            val padX = (contentWidth * 0.02f).toInt().coerceAtLeast(2)
            val padY = (contentHeight * 0.02f).toInt().coerceAtLeast(2)
            val left = (minX - padX).coerceAtLeast(0)
            val top = (minY - padY).coerceAtLeast(0)
            val right = (maxX + padX + 1).coerceAtMost(width)
            val bottom = (maxY + padY + 1).coerceAtMost(height)
            if (left == 0 && top == 0 && right == width && bottom == height) return source
            val cropped = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
            source.recycle()
            return cropped
        }

        private fun fadeCharacterBottom(source: Bitmap): Bitmap {
            val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            canvas.drawBitmap(source, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
            val fadeStart = source.height * 0.94f
            val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, fadeStart, 0f, source.height.toFloat(),
                    Color.WHITE, Color.argb(224, 255, 255, 255), Shader.TileMode.CLAMP
                )
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            canvas.drawRect(0f, fadeStart, source.width.toFloat(), source.height.toFloat(), mask)
            source.recycle()
            return output
        }

        /** User backgrounds receive a left-to-right alpha fade so the phone wallpaper shows through. */
        private fun loadCustomBackground(context: Context): Bitmap? {
            val source = File(context.filesDir, MainActivity.CUSTOM_BACKGROUND_FILE)
            if (!source.isFile || source.length() <= 0L) return null
            val cache = File(context.filesDir, MainActivity.PROCESSED_BACKGROUND_FILE)
            if (cache.isFile && cache.lastModified() >= source.lastModified() && cache.length() > 0L) {
                return runCatching { BitmapFactory.decodeFile(cache.absolutePath) }.getOrNull()
            }
            val decoded = decodeBackgroundFile(source) ?: return null
            val processed = applyBackgroundFade(decoded)
            runCatching { cache.outputStream().use { processed.compress(Bitmap.CompressFormat.WEBP, 92, it) } }
            decoded.recycle()
            return processed
        }

        private fun decodeBackgroundFile(file: File): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > 1100 || bounds.outHeight / sample > 850) sample *= 2
            return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }

        private fun applyBackgroundFade(source: Bitmap): Bitmap {
            val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            canvas.drawBitmap(source, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
            val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, source.width.toFloat(), 0f,
                    intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.WHITE),
                    floatArrayOf(0f, 0.12f, 0.56f),
                    Shader.TileMode.CLAMP
                )
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            canvas.drawRect(0f, 0f, source.width.toFloat(), source.height.toFloat(), mask)
            return output
        }

        /** Glass tint follows the current system wallpaper colors while retaining dark contrast. */
        private fun createGlassPanel(context: Context, width: Int, height: Int, radiusDp: Float): Bitmap {
            val wallpaperColors: WallpaperColors? = if (Build.VERSION.SDK_INT >= 27) {
                runCatching {
                    WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                }.getOrNull()
            } else null
            val primary = wallpaperColors?.primaryColor?.toArgb() ?: Color.rgb(92, 105, 129)
            val secondary = wallpaperColors?.secondaryColor?.toArgb() ?: Color.rgb(54, 64, 82)
            val tertiary = if (Build.VERSION.SDK_INT >= 31) {
                wallpaperColors?.tertiaryColor?.toArgb() ?: secondary
            } else {
                secondary
            }
            val c1 = blendColor(primary, Color.BLACK, 0.66f)
            val c2 = blendColor(secondary, Color.BLACK, 0.70f)
            val c3 = blendColor(tertiary, Color.BLACK, 0.74f)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val rect = RectF(1f, 1f, width - 1f, height - 1f)
            val radius = radiusDp * (width / 800f)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    intArrayOf(withAlpha(c1, 208), withAlpha(c2, 218), withAlpha(c3, 210)),
                    floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(rect, radius, radius, paint)
            val highlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(26, 255, 255, 255)
            }
            canvas.drawRoundRect(RectF(2f, 2f, width - 2f, height * 0.24f), radius, radius, highlight)
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (width / 900f).coerceAtLeast(1f)
                color = Color.argb(88, 255, 255, 255)
            }
            canvas.drawRoundRect(rect, radius, radius, border)
            return bitmap
        }

        private fun blendColor(source: Int, target: Int, targetWeight: Float): Int {
            val t = targetWeight.coerceIn(0f, 1f)
            val s = 1f - t
            return Color.rgb(
                (Color.red(source) * s + Color.red(target) * t).toInt().coerceIn(0, 255),
                (Color.green(source) * s + Color.green(target) * t).toInt().coerceIn(0, 255),
                (Color.blue(source) * s + Color.blue(target) * t).toInt().coerceIn(0, 255)
            )
        }

        private fun withAlpha(color: Int, alpha: Int): Int = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

        private fun JSONObject.intValue(key: String): Int? {
            if (!has(key) || isNull(key)) return null
            return runCatching { getInt(key) }.getOrNull()
                ?: runCatching { getDouble(key).toInt() }.getOrNull()
        }

        private fun JSONObject.doubleValue(key: String): Double? {
            if (!has(key) || isNull(key)) return null
            return runCatching { getDouble(key) }.getOrNull()?.takeIf { it.isFinite() }
        }
    }
}
