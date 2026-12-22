package com.tgy.player

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class LinkedAccount(
    val uid: String,
    val name: String,
    val syncToken: String,
    val lastSyncAt: Long
)

sealed class SyncResult {
    data class Ok(val message: String) : SyncResult()
    data class Error(val message: String) : SyncResult()
}

/**
 * Liên kết app TGY với tài khoản simple STUDIES qua mã 6 số
 * và đồng bộ trực tiếp với Firestore REST API (project: on-thi-app-fc26f)
 * bằng OkHttp có sẵn — không cần Firebase SDK hay google-services.json.
 */
class AccountSyncManager(context: Context) {
    private val prefs = context.getSharedPreferences("tgy_account", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    companion object {
        private const val PROJECT_ID = "on-thi-app-fc26f"
        private const val BASE_URL =
            "https://firestore.googleapis.com/v1/projects/$PROJECT_ID/databases/(default)/documents"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        private const val KEY_UID = "uid"
        private const val KEY_NAME = "name"
        private const val KEY_TOKEN = "sync_token"
        private const val KEY_LAST_SYNC = "last_sync_at"
    }

    fun getAccount(): LinkedAccount? {
        val uid = prefs.getString(KEY_UID, "") ?: ""
        val token = prefs.getString(KEY_TOKEN, "") ?: ""
        if (uid.isBlank() || token.length < 24) return null
        val name = prefs.getString(KEY_NAME, "Tài khoản ôn thi") ?: "Tài khoản ôn thi"
        val lastSync = prefs.getLong(KEY_LAST_SYNC, 0L)
        return LinkedAccount(uid, name, token, lastSync)
    }

    fun isLinked(): Boolean = getAccount() != null

    fun unlink() {
        prefs.edit().clear().apply()
    }

    private fun fsString(fields: JSONObject, key: String): String {
        return fields.optJSONObject(key)?.optString("stringValue", "") ?: ""
    }

    private fun fsInt(fields: JSONObject, key: String): Long {
        val obj = fields.optJSONObject(key) ?: return 0L
        return if (obj.has("integerValue")) {
            obj.optString("integerValue", "0").toLongOrNull() ?: 0L
        } else {
            obj.optDouble("doubleValue", 0.0).toLong()
        }
    }

    private fun fsBool(fields: JSONObject, key: String): Boolean {
        return fields.optJSONObject(key)?.optBoolean("booleanValue", false) ?: false
    }

    suspend fun claimCode(rawCode: String): SyncResult = withContext(Dispatchers.IO) {
        val code = rawCode.trim()
        if (code.length != 6 || !code.all { it.isDigit() }) {
            return@withContext SyncResult.Error("Mã liên kết phải gồm đúng 6 chữ số.")
        }
        try {
            val req = Request.Builder()
                .url("$BASE_URL/tgy_link_codes/$code")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return@withContext SyncResult.Error("Không tìm thấy mã $code.")
                }
                if (!resp.isSuccessful) {
                    return@withContext SyncResult.Error("Lỗi máy chủ (${resp.code}). Hãy kiểm tra firestore.rules.")
                }
                val body = resp.body?.string().orEmpty()
                val doc = JSONObject(body)
                val fields = doc.optJSONObject("fields")
                    ?: return@withContext SyncResult.Error("Dữ liệu mã không hợp lệ.")

                val used = fsBool(fields, "used")
                val expiresAt = fsInt(fields, "expiresAt")
                val now = System.currentTimeMillis()
                if (used) {
                    return@withContext SyncResult.Error("Mã này đã được sử dụng. Hãy tạo mã mới trên web.")
                }
                if (expiresAt > 0L && now > expiresAt) {
                    return@withContext SyncResult.Error("Mã đã hết hạn. Hãy bấm Tạo mã mới trên web.")
                }

                val uid = fsString(fields, "uid")
                val name = fsString(fields, "name").ifBlank { "Tài khoản ôn thi" }
                val token = fsString(fields, "syncToken")
                if (uid.isBlank() || token.length < 24) {
                    return@withContext SyncResult.Error("Thông tin liên kết trên web chưa đầy đủ.")
                }

                // Đánh dấu mã đã dùng (bỏ qua nếu lỗi nhỏ vì ta đã có token)
                runCatching {
                    val markBody = JSONObject()
                        .put("fields", JSONObject().put("used", JSONObject().put("booleanValue", true)))
                    val patchReq = Request.Builder()
                        .url("$BASE_URL/tgy_link_codes/$code?updateMask.fieldPaths=used")
                        .patch(markBody.toString().toRequestBody(JSON_MEDIA))
                        .build()
                    http.newCall(patchReq).execute().close()
                }

                prefs.edit()
                    .putString(KEY_UID, uid)
                    .putString(KEY_NAME, name)
                    .putString(KEY_TOKEN, token)
                    .putLong(KEY_LAST_SYNC, 0L)
                    .apply()

                SyncResult.Ok("Đã liên kết với $name")
            }
        } catch (e: Exception) {
            SyncResult.Error("Không thể kết nối: ${e.message ?: "Lỗi mạng"}")
        }
    }

    suspend fun syncNow(library: LocalLibrary, recoEngine: RecommendationEngine): SyncResult =
        withContext(Dispatchers.IO) {
            val acc = getAccount() ?: return@withContext SyncResult.Error("Chưa liên kết tài khoản.")
            val url = "$BASE_URL/tgy_sync/${acc.syncToken}"
            try {
                var mergedAdded = 0
                // 1. Tải dữ liệu từ cloud về và gộp vào máy
                val getReq = Request.Builder().url(url).get().build()
                http.newCall(getReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val doc = JSONObject(body)
                        val fields = doc.optJSONObject("fields")
                        if (fields != null) {
                            val libJsonStr = fsString(fields, "libraryJson")
                            if (libJsonStr.isNotBlank()) {
                                runCatching {
                                    mergedAdded += library.mergeFromJson(JSONObject(libJsonStr))
                                }
                            }
                            val recoJsonStr = fsString(fields, "recoJson")
                            if (recoJsonStr.isNotBlank()) {
                                runCatching {
                                    recoEngine.mergeFromJson(JSONObject(recoJsonStr))
                                }
                            }
                        }
                    } else if (resp.code != 404) {
                        return@withContext SyncResult.Error("Lỗi tải dữ liệu (${resp.code}).")
                    }
                }

                // 2. Đẩy dữ liệu đã gộp ngược lên cloud
                val now = System.currentTimeMillis()
                val payload = JSONObject().put(
                    "fields",
                    JSONObject()
                        .put("uid", JSONObject().put("stringValue", acc.uid))
                        .put("name", JSONObject().put("stringValue", acc.name))
                        .put("libraryJson", JSONObject().put("stringValue", library.exportJson().toString()))
                        .put("recoJson", JSONObject().put("stringValue", recoEngine.exportJson().toString()))
                        .put("updatedAt", JSONObject().put("integerValue", now.toString()))
                )

                val patchReq = Request.Builder()
                    .url(url)
                    .patch(payload.toString().toRequestBody(JSON_MEDIA))
                    .build()
                http.newCall(patchReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@withContext SyncResult.Error("Lỗi lưu lên cloud (${resp.code}).")
                    }
                }

                prefs.edit().putLong(KEY_LAST_SYNC, now).apply()
                val msg = if (mergedAdded > 0) {
                    "Đồng bộ xong (+$mergedAdded video từ cloud)"
                } else {
                    "Đã đồng bộ dữ liệu"
                }
                SyncResult.Ok(msg)
            } catch (e: Exception) {
                SyncResult.Error("Đồng bộ lỗi: ${e.message ?: "Lỗi mạng"}")
            }
        }
}
