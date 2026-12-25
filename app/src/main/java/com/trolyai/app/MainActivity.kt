package com.trolyai.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 15f; setPadding(0, pad, 0, pad / 4)
        }
        val key = EditText(this).apply {
            hint = "Gemini API key"
            setText(prefs.getString("key", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val model = EditText(this).apply {
            setText(prefs.getString("model", AgentService.DEFAULT_MODEL))
            setSingleLine()
        }
        val save = Button(this).apply {
            text = "Lưu"
            setOnClickListener {
                prefs.edit()
                    .putString("key", key.text.toString().trim())
                    .putString("model", model.text.toString().trim().ifEmpty { AgentService.DEFAULT_MODEL })
                    .apply()
                Toast.makeText(this@MainActivity, "Đã lưu", Toast.LENGTH_SHORT).show()
            }
        }
        val acc = Button(this).apply {
            text = "Bật dịch vụ trợ năng (tìm 'Trợ lý màn hình')"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val info = Button(this).apply {
            text = "Thông tin ứng dụng (mở khoá cài đặt bị hạn chế)"
            setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            }
        }
        root.addView(label("1. Dán Gemini API key rồi bấm Lưu"))
        root.addView(key)
        root.addView(label("Tên model (đổi nếu Google báo 404)"))
        root.addView(model)
        root.addView(save)
        root.addView(label("2. Bật dịch vụ. Nếu bị chặn: Thông tin ứng dụng → dấu ⋮ → Cho phép cài đặt bị hạn chế, rồi bật lại."))
        root.addView(acc)
        root.addView(info)
        val tog = Button(this)
        fun refreshTog() {
            tog.text = if (prefs.getBoolean("hidden", false)) "Đang ẨN nút AI (bấm để hiện)"
                       else "Đang HIỆN nút AI (bấm để ẩn)"
        }
        tog.setOnClickListener {
            prefs.edit().putBoolean("hidden", !prefs.getBoolean("hidden", false)).apply()
            refreshTog()
        }
        refreshTog()
        root.addView(label("Ẩn/hiện nút AI khi bạn quay màn hình hoặc livestream. Cũng có ô 'Nút AI' trong bảng cài đặt nhanh (kéo thanh thông báo, bấm biểu tượng bút để thêm)."))
        root.addView(tog)
        root.addView(label("3. Nút tròn 'AI' sẽ hiện nổi. Kéo để di chuyển, bấm để phân tích màn hình, chạm thẻ trả lời để tắt."))
        setContentView(ScrollView(this).apply { addView(root) })
    }
}
