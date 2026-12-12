package net.namsky.strinovastats

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.view.WindowInsets
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Public setup screen: one player UID and optional user-selected background per installation. */
class MainActivity : Activity() {
    private lateinit var uidInput: EditText
    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var openingPicker = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(10, 16, 34)
        window.navigationBarColor = Color.rgb(10, 16, 34)
        appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        )
        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        }
        buildScreen()
        if (intent.action == ACTION_PICK_BACKGROUND) {
            window.decorView.post { launchImagePicker() }
        }
    }

    private fun buildScreen() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(10, 16, 34))
            isFillViewport = true
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
        }
        scroll.addView(content)
        // Target 35 uses edge-to-edge by default. Keep setup controls clear of
        // status/navigation bars on phones, tablets and third-party launchers.
        scroll.setOnApplyWindowInsetsListener { _, insets ->
            val topInset = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.statusBars()).top
            } else insets.systemWindowInsetTop
            val bottomInset = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else insets.systemWindowInsetBottom
            content.setPadding(dp(24), dp(28) + topInset, dp(24), dp(28) + bottomInset)
            insets
        }

        val title = TextView(this).apply {
            text = "STRINOVA STATS"
            textSize = 27f
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            letterSpacing = 0.04f
        }
        content.addView(title, matchWrap())

        val subtitle = TextView(this).apply {
            text = "Thiết lập tiện ích người chơi"
            textSize = 15f
            setTextColor(Color.rgb(190, 201, 220))
            setPadding(0, dp(4), 0, dp(24))
        }
        content.addView(subtitle, matchWrap())

        addSectionTitle(content, "UID STRINOVA")
        uidInput = EditText(this).apply {
            hint = "Nhập UID trong hồ sơ game"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            textSize = 18f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(130, 143, 163))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(Color.rgb(29, 39, 58))
            StatnovaRepository.currentUid(this@MainActivity)?.let { setText(it) }
        }
        content.addView(uidInput, LinearLayout.LayoutParams(-1, dp(54)))

        val hint = TextView(this).apply {
            text = "Mỗi thiết bị sử dụng UID của người chơi tương ứng. Không cần đăng nhập Statnova hoặc cung cấp mật khẩu."
            textSize = 12f
            setTextColor(Color.rgb(156, 169, 190))
            setPadding(0, dp(9), 0, dp(22))
        }
        content.addView(hint, matchWrap())

        val save = makeButton("LƯU UID VÀ KẾT NỐI", Color.rgb(206, 11, 41))
        save.setOnClickListener { saveUidAndConnect() }
        content.addView(save, LinearLayout.LayoutParams(-1, dp(52)))

        addSectionTitle(content, "ẢNH NỀN WIDGET")
        val currentBackground = TextView(this).apply {
            text = if (File(filesDir, CUSTOM_BACKGROUND_FILE).exists()) {
                "Đang dùng ảnh nền tùy chỉnh"
            } else {
                "Đang dùng nền mặc định Home-map"
            }
            textSize = 13f
            setTextColor(Color.rgb(205, 214, 228))
            setPadding(0, dp(4), 0, dp(10))
        }
        content.addView(currentBackground, matchWrap())

        val chooseBackground = makeButton("CHỌN ẢNH NỀN TỪ THIẾT BỊ", Color.rgb(38, 53, 77))
        chooseBackground.setOnClickListener { launchImagePicker() }
        content.addView(chooseBackground, LinearLayout.LayoutParams(-1, dp(48)))

        val resetBackground = makeButton("KHÔI PHỤC NỀN HOME-MAP", Color.rgb(29, 39, 58))
        resetBackground.setOnClickListener {
            File(filesDir, CUSTOM_BACKGROUND_FILE).delete()
            File(filesDir, PROCESSED_BACKGROUND_FILE).delete()
            Toast.makeText(this, "Đã khôi phục background Home-map.", Toast.LENGTH_SHORT).show()
            StatsWidgetProvider.refreshWidgets(this, "CACHE")
            currentBackground.text = "Đang dùng nền mặc định Home-map"
        }
        val resetParams = LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) }
        content.addView(resetBackground, resetParams)

        val footer = TextView(this).apply {
            text = "Sau khi lưu UID, ứng dụng sẽ tự khởi tạo phiên Statnova. Nếu Cloudflare yêu cầu xác minh, màn hình xác minh sẽ xuất hiện trong ứng dụng."
            textSize = 11f
            setTextColor(Color.rgb(133, 148, 172))
            setPadding(0, dp(24), 0, 0)
        }
        content.addView(footer, matchWrap())
        setContentView(scroll)
    }

    private fun saveUidAndConnect() {
        val uid = uidInput.text?.toString()?.trim().orEmpty()
        if (!uid.matches(Regex("[0-9]{4,15}"))) {
            Toast.makeText(this, "UID phải gồm 4–15 chữ số.", Toast.LENGTH_LONG).show()
            return
        }
        if (!StatnovaRepository.setPlayerUid(this, uid)) {
            Toast.makeText(this, "Không lưu được UID.", Toast.LENGTH_LONG).show()
            return
        }

        StatsWidgetProvider.clearCharacterCache()
        StatsWidgetProvider.refreshWidgets(this, if (StatnovaRepository.hasUsableSession(this)) "UPDATING" else "CONNECT")
        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            setResult(RESULT_OK, result)
        }
        Toast.makeText(this, "Đã lưu UID $uid. Đang kết nối Statnova…", Toast.LENGTH_SHORT).show()
        startActivity(Intent(this, SessionBootstrapActivity::class.java))
        finish()
    }

    private fun launchImagePicker() {
        if (openingPicker) return
        openingPicker = true
        val picker = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(picker, REQUEST_PICK_BACKGROUND)
        } catch (_: Exception) {
            openingPicker = false
            Toast.makeText(this, "Thiết bị không mở được trình chọn ảnh.", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Uses the system document picker for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_BACKGROUND) return
        openingPicker = false
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            val flags = (data?.flags ?: 0) and Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (flags != 0) contentResolver.takePersistableUriPermission(uri, flags)
        }
        if (copySelectedImage(uri)) {
            File(filesDir, PROCESSED_BACKGROUND_FILE).delete()
            Toast.makeText(this, "Đã thêm background. Widget sẽ cập nhật ngay.", Toast.LENGTH_LONG).show()
            StatsWidgetProvider.refreshWidgets(this, "CACHE")
        } else {
            Toast.makeText(this, "Ảnh không hợp lệ hoặc vượt quá 12 MB.", Toast.LENGTH_LONG).show()
        }
    }

    private fun copySelectedImage(uri: Uri): Boolean {
        val target = File(filesDir, CUSTOM_BACKGROUND_FILE)
        val temp = File(filesDir, "$CUSTOM_BACKGROUND_FILE.tmp")
        return try {
            val input = contentResolver.openInputStream(uri) ?: return false
            input.use { source ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_BACKGROUND_BYTES) {
                            temp.delete()
                            return false
                        }
                        output.write(buffer, 0, count)
                    }
                }
            }
            // Validate dimensions without allocating a full-resolution bitmap; large phone
            // photos can otherwise cause an avoidable memory spike during import.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(temp.absolutePath, bounds)
            val valid = bounds.outWidth >= 64 && bounds.outHeight >= 64 &&
                bounds.outWidth <= 16000 && bounds.outHeight <= 16000
            if (!valid) {
                temp.delete()
                return false
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            true
        } catch (_: Exception) {
            temp.delete()
            false
        }
    }

    private fun addSectionTitle(parent: LinearLayout, value: String) {
        val label = TextView(this).apply {
            text = value
            textSize = 11f
            setTextColor(Color.rgb(232, 199, 138))
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = 0.08f
            setPadding(0, dp(4), 0, dp(9))
        }
        val params = matchWrap().apply { topMargin = dp(10) }
        parent.addView(label, params)
    }

    private fun makeButton(textValue: String, color: Int): Button = Button(this).apply {
        text = textValue
        textSize = 13f
        setTextColor(Color.WHITE)
        setBackgroundColor(color)
        isAllCaps = false
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val ACTION_PICK_BACKGROUND = "net.namsky.strinovastats.PICK_BACKGROUND"
        const val CUSTOM_BACKGROUND_FILE = "custom_widget_background.img"
        const val PROCESSED_BACKGROUND_FILE = "widget_background_processed.webp"
        private const val REQUEST_PICK_BACKGROUND = 7112
        private const val MAX_BACKGROUND_BYTES = 12L * 1024L * 1024L
    }
}
