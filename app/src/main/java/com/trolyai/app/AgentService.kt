package com.trolyai.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class AgentService : AccessibilityService() {

    companion object {
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        private const val SYS =
            "Bạn là trợ lý hiển thị nổi trên màn hình điện thoại. Người dùng sẽ đưa chữ đọc được từ màn hình. " +
            "Hãy xác định vấn đề hoặc câu hỏi chính đang hiện và trả lời hoặc giải quyết trực tiếp, chính xác. " +
            "Trả lời bằng tiếng Việt, tối đa khoảng 60 từ, không dùng markdown. " +
            "Nếu chỉ là màn hình thông thường, nói ngắn gọn đang xem gì và điều đáng chú ý. " +
            "Không bịa. Nếu không chắc, nói rõ là không chắc."
    }

    private lateinit var wm: WindowManager
    private val ui = Handler(Looper.getMainLooper())
    private var button: TextView? = null
    private var card: TextView? = null
    private var busy = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        addButton()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        try { button?.let { wm.removeView(it) } } catch (_: Exception) {}
        try { card?.let { wm.removeView(it) } } catch (_: Exception) {}
        button = null; card = null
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

    private fun showCard(msg: String) {
        val existing = card
        if (existing != null) { existing.text = msg; return }
        val c = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            maxLines = 8
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#E6202124"))
            }
            text = msg
            setOnClickListener { hideCard() }
        }
        val p = overlayParams(
            resources.displayMetrics.widthPixels - dp(24),
            WindowManager.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(24)
        }
        wm.addView(c, p)
        card = c
    }

    private fun hideCard() {
        card?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        card = null
    }

    private fun collect(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null || sb.length > 12000) return
        if (node.isVisibleToUser && !node.isPassword) {
            val t = node.text ?: node.contentDescription
            if (!t.isNullOrBlank()) sb.append(t).append('\n')
        }
        for (i in 0 until node.childCount) collect(node.getChild(i), sb)
    }

    private fun analyze() {
        if (busy) return
        val root = rootInActiveWindow
        if (root == null) {
            showCard("Không đọc được màn hình này (app có thể chặn).")
            return
        }
        val sb = StringBuilder()
        collect(root, sb)
        val pkg = root.packageName?.toString() ?: ""
        val content = sb.toString().trim()
        if (content.isEmpty()) {
            showCard("Màn hình không có chữ để đọc (có thể là ảnh hoặc video).")
            return
        }
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val key = prefs.getString("key", "") ?: ""
        if (key.isBlank()) {
            showCard("Chưa có API key. Mở app Trợ lý màn hình để nhập.")
            return
        }
        val model = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        busy = true
        showCard("Đang đọc màn hình…")
        thread {
            val result = try {
                callGemini(key, model, pkg, content)
            } catch (e: Exception) {
                "Lỗi: ${e.message}"
            }
            ui.post { busy = false; showCard(result) }
        }
    }

    private fun callGemini(key: String, model: String, pkg: String, content: String): String {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", SYS))))
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(
                JSONObject().put("text", "Ứng dụng: $pkg\nNội dung màn hình:\n$content")
            ))))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 1024))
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
