package com.personal.screencapcoze

import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.textfield.TextInputEditText

/**
 * foubow 上传配置页
 *
 * 用户填写 fob_ API Key（从 foubow 网页登录后获取）。
 * 备注名选填，仅作本地标记；账号由 API Key 识别，无需邮箱。
 * 截图上传接口地址已内置在 FoubowUploader 中。
 *
 * 兼容旧配置：仍从 coze_config 读取，Key 字段复用 coze_access_token。
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        // 返回按钮
        findViewById<android.view.View>(R.id.btnBack).setOnClickListener {
            finish()
        }

        val etUserName = findViewById<TextInputEditText>(R.id.etUserName)
        val etAccessToken = findViewById<TextInputEditText>(R.id.etAccessToken)
        val btnSave = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSave)

        // 读取已有配置
        val prefs = getSharedPreferences("coze_config", Context.MODE_PRIVATE)
        etUserName.setText(prefs.getString("coze_user", ""))
        etAccessToken.setText(prefs.getString("coze_access_token", ""))

        // 保存按钮
        btnSave.setOnClickListener {
            val userName = etUserName.text?.toString()?.trim() ?: ""
            val apiKey = etAccessToken.text?.toString()?.trim() ?: ""

            if (apiKey.isEmpty()) {
                Toast.makeText(this, "API Key 不能为空", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!apiKey.startsWith("fob_", ignoreCase = true)) {
                Toast.makeText(this, "API Key 需以 fob_ 开头", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // 保存（沿用旧 key 名，保证所有调用点兼容）
            prefs.edit()
                .putString("coze_user", userName)
                .putString("coze_access_token", apiKey)
                .apply()

            Toast.makeText(this, "配置已保存", Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
