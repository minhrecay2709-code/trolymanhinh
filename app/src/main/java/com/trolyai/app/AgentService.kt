package com.trolyai.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class AgentService : AccessibilityService() {

    companion object {
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        private const val SYS =
            "Bạn nhìn ảnh chụp màn hình điện thoại. Tìm câu hỏi, bài tập hoặc vấn đề chính đang hiện và TRẢ LỜI NGAY. " +
            "Tuyệt đối không hỏi lại người dùng, không chào, không giải thích dài, không mở đầu vòng vo. " +
            "Trắc nghiệm: chỉ ghi chữ cái đáp án đúng kèm nội dung rất ngắn, ví dụ: D. 4. " +
            "Phép tính hoặc bài toán: chỉ ghi kết quả cuối. " +
            "Câu hỏi kiến thức: một câu ngắn. " +
            "Nhiều câu hỏi: mỗi câu một dòng theo dạng 'số: đáp án'. " +
            "Tin nhắn cần trả lời: gợi ý một câu trả lời ngắn. " +
            "Nếu không có câu hỏi nào: nói một câu ngắn màn hình đang hiện gì. " +
            "Tiếng Việt, không markdown. Nếu không chắc thì nói không chắc."
    }

    private lateinit var wm: WindowManager
    private val ui = Handler(Looper.getMainLooper())
    private var button: TextView? = null
    private var card: TextView? = null
    private var busy = false
    private fun isHidden() = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("hidden", false)
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k == "hidden") applyHidden()
    }
    private fun applyHidden() {
        ui.post {
            if (isHidden()) { hideCard(); button?.visibility = View.GONE }
            else button?.visibility = View.VISIBLE
        }
    }
    private val autoHide = Runnable { hideCard() }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        addButton()
        getSharedPreferences("cfg", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefsListener)
        applyHidden()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        getSharedPreferences("cfg", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(prefsListener)
        try { button?.let { wm.removeView(it) } } catch (_: Exception) {}
        hideCard()
        button = null
        super.onDestroy()
    }

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    )

    private fun addButton() {
        val b = TextView(this).apply {
            text = "AI"
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#B31A73E8"))
            }
        }
        val p = overlayParams(dp(44), dp(44)).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8); y = dp(200)
        }
        var downX = 0f; var downY = 0f
        var startX = 0; var startY = 0
        var moved = false
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = p.x; startY = p.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (moved || Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) {
                        moved = true
                        p.x = startX + dx.toInt()
                        p.y = startY + dy.toInt()
                        wm.updateViewLayout(b, p)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) analyze()
                    true
                }
                else -> false
            }
        }
        wm.addView(b, p)
        button = b
    }

    private fun showCard(msg: String, autoClose: Boolean = true) {
        ui.removeCallbacks(autoHide)
        val existing = card
        if (existing != null) {
            existing.text = msg
        } else {
            val c = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 17f
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.parseColor("#F2202124"))
                }
                text = msg
                setOnClickListener { hideCard() }
            }
            val p = overlayParams(
                resources.displayMetrics.widthPixels - dp(24),
                WindowManager.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = statusBarHeight() + dp(4)
            }
            wm.addView(c, p)
            card = c
        }
        if (autoClose) ui.postDelayed(autoHide, 20000)
    }

    private fun hideCard() {
        ui.removeCallbacks(autoHide)
        card?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        card = null
    }

    private fun analyze() {
        if (busy || isHidden()) return
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val key = prefs.getString("key", "") ?: ""
        if (key.isBlank()) {
            showCard("Chưa có API key. Mở app Trợ lý màn hình để nhập.")
            return
        }
        if (Build.VERSION.SDK_INT < 30) {
            showCard("Cần Android 11 trở lên để chụp màn hình.")
            return
        }
        val model = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        busy = true
        hideCard()
        button?.visibility = View.INVISIBLE
        ui.postDelayed({ capture(key, model) }, 250)
    }

    private fun capture(key: String, model: String) {
        if (Build.VERSION.SDK_INT < 30) { busy = false; return }
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                button?.visibility = if (isHidden()) View.GONE else View.VISIBLE
                showCard("…", autoClose = false)
                val hb = r.hardwareBuffer
                val cs = r.colorSpace
                thread {
                    val result = try {
                        val hw = Bitmap.wrapHardwareBuffer(hb, cs)
                            ?: throw Exception("không đọc được ảnh")
                        val soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                        hb.close()
                        val b64 = toBase64(soft)
                        callGemini(key, model, b64)
                    } catch (e: Exception) {
                        "Lỗi: ${e.message}"
                    }
                    ui.post { busy = false; showCard(result) }
                }
            }

            override fun onFailure(code: Int) {
                button?.visibility = if (isHidden()) View.GONE else View.VISIBLE
                busy = false
                showCard(
                    if (code == 3) "Bấm chậm lại một chút (chụp quá nhanh)."
                    else "Không chụp được màn hình này (mã $code). App có thể chặn chụp."
                )
            }
        })
    }

    private fun toBase64(src: Bitmap): String {
        val maxSide = 1280f
        val scale = Math.min(1f, maxSide / Math.max(src.width, src.height))
        val bmp = if (scale < 1f)
            Bitmap.createScaledBitmap(src, (src.width * scale).toInt(), (src.height * scale).toInt(), true)
        else src
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 75, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun callGemini(key: String, model: String, imageB64: String): String {
        val parts = JSONArray()
            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", imageB64)))
            .put(JSONObject().put("text", "Trả lời câu hỏi/vấn đề đang hiện trên màn hình này."))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYS))))
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 1024).put("temperature", 0.2))
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15000
        conn.readTimeout = 60000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        val j = JSONObject(text)
        if (code !in 200..299) {
            return "Lỗi $code: " + (j.optJSONObject("error")?.optString("message") ?: text.take(200))
        }
        return j.getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
            .getString("text").trim()
    }
}
