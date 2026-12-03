package com.autoposter.graph

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class GraphApi(private val resolver: ContentResolver) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .build()

    data class Result(val id: String, val message: String = "Published successfully")
    data class ManagedPage(val id: String, val name: String, val accessToken: String)

    fun listManagedPages(userToken: String): List<ManagedPage> {
        val url = "https://graph.facebook.com/v21.0/me/accounts".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,name,access_token")
            .addQueryParameter("limit", "100")
            .addQueryParameter("access_token", userToken.trim())
            .build()
        val response = client.newCall(Request.Builder().url(url).get().build()).execute()
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) throw IOException(apiError(body, response.code))
        val rows = JSONObject(body).optJSONArray("data") ?: throw IOException("Meta response did not include a Pages list.")
        val pages = buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val id = row.optString("id")
                val name = row.optString("name")
                val token = row.optString("access_token")
                if (id.isNotBlank() && name.isNotBlank() && token.isNotBlank()) add(ManagedPage(id, name, token))
            }
        }
        if (pages.isEmpty()) throw IOException("No Pages with access tokens were returned. Check Page access and permissions pages_show_list and pages_manage_posts.")
        return pages
    }

    fun fetchPage(pageId: String, token: String): ManagedPage {
        val url = "https://graph.facebook.com/v21.0/${pageId.trim()}".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,name")
            .addQueryParameter("access_token", token.trim())
            .build()
        val response = client.newCall(Request.Builder().url(url).get().build()).execute()
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) throw IOException(apiError(body, response.code))
        val json = JSONObject(body)
        val id = json.optString("id").ifBlank { pageId.trim() }
        val name = json.optString("name").ifBlank { id }
        return ManagedPage(id, name, token.trim())
    }

    fun verifyPage(pageId: String, token: String): String {
        val url = "https://graph.facebook.com/v21.0/${pageId.trim()}".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "id,name")
            .addQueryParameter("access_token", token)
            .build()
        val response = client.newCall(Request.Builder().url(url).get().build()).execute()
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) throw IOException(apiError(body, response.code))
        val json = JSONObject(body)
        return "Connected: ${json.optString("name", "Facebook Page")} (${json.optString("id", pageId)})"
    }

    fun publishStandard(pageId: String, token: String, uri: Uri, title: String, description: String): Result {
        val endpoint = "https://graph-video.facebook.com/v21.0/${pageId.trim()}/videos"
        val content = streamingBody(uri, contentMime(uri))
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("access_token", token)
            .addFormDataPart("published", "true")
            .addFormDataPart("title", title)
            .addFormDataPart("description", description)
            .addFormDataPart("source", displayName(uri), content)
            .build()
        val response = client.newCall(Request.Builder().url(endpoint).post(multipart).build()).execute()
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) throw IOException(apiError(body, response.code))
        val id = JSONObject(body).optString("id")
        if (id.isBlank()) throw IOException("Facebook response did not include a video ID: $body")
        return Result(id)
    }

    fun publishReel(pageId: String, token: String, uri: Uri, description: String): Result {
        val endpoint = "https://graph.facebook.com/v21.0/${pageId.trim()}/video_reels"
        val startUrl = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("upload_phase", "start")
            .addQueryParameter("access_token", token).build()
        val startResponse = client.newCall(Request.Builder().url(startUrl).post(ByteArray(0).toRequestBody(null)).build()).execute()
        val startBody = startResponse.body?.string().orEmpty()
        if (!startResponse.isSuccessful) throw IOException(apiError(startBody, startResponse.code))
        val start = JSONObject(startBody)
        val videoId = start.optString("video_id")
        val uploadUrl = start.optString("upload_url")
        if (videoId.isBlank() || uploadUrl.isBlank()) throw IOException("Reels start response missing video_id/upload_url: $startBody")

        val length = contentLength(uri)
        if (length <= 0) throw IOException("Could not determine the selected video's file size for Reel upload.")
        val upload = Request.Builder().url(uploadUrl)
            .header("Authorization", "OAuth $token")
            .header("offset", "0")
            .header("file_size", length.toString())
            .post(streamingBody(uri, contentMime(uri)))
            .build()
        val uploadResponse = client.newCall(upload).execute()
        val uploadBody = uploadResponse.body?.string().orEmpty()
        if (!uploadResponse.isSuccessful) throw IOException(apiError(uploadBody, uploadResponse.code))
        val finishUrl = endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("upload_phase", "finish")
            .addQueryParameter("video_id", videoId)
            .addQueryParameter("video_state", "PUBLISHED")
            .addQueryParameter("description", description)
            .addQueryParameter("access_token", token).build()
        val finish = client.newCall(Request.Builder().url(finishUrl).post(ByteArray(0).toRequestBody(null)).build()).execute()
        val finishBody = finish.body?.string().orEmpty()
        if (!finish.isSuccessful) throw IOException(apiError(finishBody, finish.code))
        val accepted = JSONObject(finishBody).optBoolean("success", true)
        if (!accepted) throw IOException("Facebook did not confirm Reel publishing: $finishBody")
        return Result(videoId)
    }

    private fun streamingBody(uri: Uri, mime: String): RequestBody {
        val length = contentLength(uri)
        return object : RequestBody() {
            override fun contentType() = mime.toMediaType()
            override fun contentLength(): Long = length
            override fun writeTo(sink: BufferedSink) {
                val input = resolver.openInputStream(uri) ?: throw IOException("Unable to open selected video URI")
                input.use { source ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 4)
                    while (true) {
                        val read = source.read(buffer)
                        if (read == -1) break
                        sink.write(buffer, 0, read)
                    }
                }
            }
        }
    }

    private fun contentLength(uri: Uri): Long = try {
        resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    } catch (_: Exception) { -1L }

    private fun contentMime(uri: Uri): String = resolver.getType(uri)?.takeIf { it.startsWith("video/") } ?: "video/mp4"

    private fun displayName(uri: Uri): String = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && column >= 0) cursor.getString(column) else null
        }?.takeIf { it.isNotBlank() } ?: "video.mp4"
    } catch (_: Exception) { "video.mp4" }

    private fun apiError(body: String, status: Int): String = try {
        val error = JSONObject(body).optJSONObject("error")
        val message = error?.optString("message")?.takeIf { it.isNotBlank() }
        "Facebook API error ($status): ${message ?: body.take(500)}"
    } catch (_: Exception) { "Facebook API error ($status): ${body.take(500)}" }
}
