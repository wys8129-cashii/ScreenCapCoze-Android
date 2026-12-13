package com.personal.screencapcoze

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 备注提交协调器：解耦「用户填备注」与「截图上传返回素材 id」。
 *
 * 流程（veFaaS 版）：
 *  - 截图后立刻弹出 NoteActivity，用户在后台上传期间即可填备注、点完成；
 *  - 用户点完成时把备注交给 [onNoteSubmitted]（此时素材 id 可能还没回来）；
 *  - 截图上传成功返回 materialId 时调用 [onUploadSuccess]；
 *  - 当 materialId 与备注都就绪，自动调用 /api/open/material-note 按 id 写回备注；
 *  - 若上传失败，已登记的备注作废并提示。
 *
 * 两个事件到达顺序无关：先填备注后回 id、或先回 id 后填备注，都能正确触发。
 * 鉴权只需 fob_ API Key（Key 已绑定账号），不再需要邮箱/title。
 */
object NoteCoordinator {

    @Volatile private var materialId: String? = null
    @Volatile private var note: String? = null
    @Volatile private var apiKey: String? = null
    @Volatile private var fired = false

    /** 截图上传成功，拿到素材 id */
    @Synchronized
    fun onUploadSuccess(context: Context, materialId: String) {
        if (materialId.isBlank()) {
            // 上传成功但没拿到 id，无法写备注
            onUploadFailed(context)
            return
        }
        this.materialId = materialId
        tryFire(context)
    }

    /** 截图上传失败：若已登记备注则作废并提示 */
    @Synchronized
    fun onUploadFailed(context: Context) {
        if (!note.isNullOrBlank()) {
            toast(context, "截图上传失败，备注未保存")
        }
        reset()
    }

    /** 备注页点完成：登记备注并尝试提交（materialId 可能尚未返回） */
    @Synchronized
    fun onNoteSubmitted(context: Context, note: String) {
        if (note.isBlank()) return
        this.note = note
        val prefs = context.getSharedPreferences("coze_config", Context.MODE_PRIVATE)
        this.apiKey = prefs.getString("coze_access_token", "")
        tryFire(context)
    }

    @Synchronized
    private fun tryFire(context: Context) {
        if (fired) return
        val id = materialId ?: return
        val n = note ?: return
        if (n.isBlank()) return
        val key = apiKey
        if (key.isNullOrEmpty()) return

        fired = true
        val appCtx = context.applicationContext
        // 参数已捕获，重置状态不影响下方协程
        val capturedId = id
        val capturedNote = n
        val capturedKey = key
        reset()

        CoroutineScope(Dispatchers.IO).launch {
            val result = FoubowUploader(capturedKey).updateNote(capturedId, capturedNote)
            withContext(Dispatchers.Main) {
                if (result.isSuccess) toast(appCtx, "备注已保存")
                else toast(appCtx, "备注保存失败：${result.errorMessage ?: ""}")
            }
        }
    }

    @Synchronized
    private fun reset() {
        materialId = null
        note = null
        apiKey = null
        fired = false
    }

    private fun toast(context: Context, msg: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }
}
