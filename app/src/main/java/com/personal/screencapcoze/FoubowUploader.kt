package com.personal.screencapcoze

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import android.util.Base64
import org.json.JSONObject

/**
 * Foubow veFaaS 开放接口上传器（替代原 CozeUploader）
 *
 * 两个接口（均只认 fob_ API Key，固定上海节点）：
 *  1) POST /api/open/screenshot   —— 截图 base64 上传，同步返回素材 id/title 等
 *  2) POST /api/open/material-note —— 按素材 id 写入备注（账号按 Key 隔离）
 *
 * 与旧 Coze 方案的关键差异：
 *  - 鉴权：Coze PAT (Bearer xxx) 改为 fob_ API Key (Bearer fob_xxx)，无需邮箱/用户名
 *  - 备注关联键：由工作流返回的 title 改为截图上传返回的 material id
 *  - 响应：由 SSE 流改为同步 JSON { code, msg, data }
 *
 * 网关：https://sm42ps27mabdnv01fac5a.apigateway-cn-shanghai.volceapi.com
 */
class FoubowUploader(private val apiKey: String) {

    companion object {
        private const val TAG = "FoubowUploader"

        private const val BASE_URL = "https://sm42ps27mabdnv01fac5a.apigateway-cn-shanghai.volceapi.com"
        private const val ENDPOINT_SCREENSHOT = "/api/open/screenshot"
        private const val ENDPOINT_NOTE = "/api/open/material-note"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)  // base64 图片较大
        .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)   // 方舟 AI 同步分析可能较慢
        .build()

    data class UploadResult(
        val isSuccess: Boolean,
        val responseText: String? = null,
        val materialId: String? = null,
        val title: String? = null,
        val errorMessage: String? = null
    )

    /**
     * 截图上传：POST /api/open/screenshot
     * 后端先落 Storage + 建行，再同步调方舟视觉分析回填。
     * 成功时 data.id 即素材 id，供后续写备注使用。
     */
    suspend fun uploadImage(jpegBytes: ByteArray, webUrl: String? = null): UploadResult = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Converting ${jpegBytes.size} bytes JPEG to base64...")
            val base64Image = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val screenshotParam = "data:image/jpeg;base64,$base64Image"

            val json = JSONObject().apply {
                put("screenshot", screenshotParam)
                if (!webUrl.isNullOrBlank()) put("web_url", webUrl)
            }
            Log.d(TAG, "Calling ${BASE_URL}${ENDPOINT_SCREENSHOT}")

            val result = postJson(ENDPOINT_SCREENSHOT, json.toString())
            if (!result.success) {
                return@withContext UploadResult(false, errorMessage = result.errorMessage)
            }

            val data = result.json?.optJSONObject("data")
            val id = data?.optString("id")?.takeIf { it.isNotEmpty() && it != "null" }
            val title = data?.optString("title")?.takeIf { it.isNotEmpty() && it != "null" }
            Log.d(TAG, "Upload success; id=$id, title=$title")

            UploadResult(
                isSuccess = true,
                responseText = result.json.toString(),
                materialId = id,
                title = title
            )
        } catch (e: Exception) {
            Log.e(TAG, "Upload exception", e)
            UploadResult(false, errorMessage = e.message ?: "上传异常")
        }
    }

    /**
     * 写入素材备注：POST /api/open/material-note
     * note 为空串/省略即清空备注；按 API Key 所属账号隔离。
     */
    suspend fun updateNote(materialId: String, note: String): UploadResult = withContext(Dispatchers.IO) {
        try {
            if (materialId.isBlank()) {
                return@withContext UploadResult(false, errorMessage = "缺少素材 id，无法保存备注")
            }
            val json = JSONObject().apply {
                put("id", materialId)
                put("note", note)
            }
            Log.d(TAG, "Calling ${BASE_URL}${ENDPOINT_NOTE} (id=$materialId)")

            val result = postJson(ENDPOINT_NOTE, json.toString())
            if (!result.success) {
                return@withContext UploadResult(false, errorMessage = result.errorMessage)
            }
            UploadResult(isSuccess = true, responseText = result.json.toString(), materialId = materialId)
        } catch (e: Exception) {
            Log.e(TAG, "Update note exception", e)
            UploadResult(false, errorMessage = e.message ?: "备注保存异常")
        }
    }

    /** 统一的 POST + 响应解析：同时检查 HTTP 状态和业务 code */
    private fun postJson(path: String, body: String): HttpResult {
        val requestBody = body.toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(BASE_URL + path)
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(requestBody)
            .build()

        val response = client.newCall(request).execute()
        val raw = response.body?.string()
        Log.d(TAG, "$path HTTP ${response.code}")

        if (!response.isSuccessful || raw.isNullOrEmpty()) {
            return HttpResult(false, null, parseErrorMessage(raw) ?: "HTTP ${response.code}")
        }

        val json = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return HttpResult(false, null, "响应解析失败: ${e.message}")
        }

        // 业务错误：后端统一用 { code:0, msg:"..." }，HTTP 仍是 200
        val code = json.optInt("code", -1)
        if (code != 1) {
            val msg = json.optString("msg").takeIf { it.isNotEmpty() } ?: "接口返回 code=$code"
            return HttpResult(false, json, msg)
        }
        return HttpResult(true, json, null)
    }

    private fun parseErrorMessage(body: String?): String? {
        if (body.isNullOrEmpty()) return null
        return try {
            JSONObject(body).optString("msg").takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }

    private data class HttpResult(val success: Boolean, val json: JSONObject?, val errorMessage: String?)
}
