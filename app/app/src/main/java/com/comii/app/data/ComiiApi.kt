package com.comii.app.data

import java.net.URLEncoder
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

class ApiException(val code: Int, override val message: String) : Exception(message)

object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(300, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val token = AuthTokenProvider.token
                val access = AuthTokenProvider.accessToken
                val builder = chain.request().newBuilder()
                if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
                if (access.isNotBlank()) builder.header("X-Comii-Token", access)
                chain.proceed(builder.build())
            }
            .build()
    }

    val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
    }
}

val ComiiJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    encodeDefaults = true
}

/** Thin REST client for one server address. */
class ComiiApi(val baseUrl: String) {

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
    }

    fun url(path: String): String = baseUrl.trimEnd('/') + path

    private fun api(path: String): String = url("/api/v1$path")

    private suspend fun execute(request: Request, client: OkHttpClient = Http.client): String =
        withContext(Dispatchers.IO) {
            val started = System.nanoTime()
            try {
                client.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    val elapsed = (System.nanoTime() - started) / 1_000_000
                    AppLog.add(
                        "http",
                        "${request.method} ${request.url.encodedPath}${request.url.query?.let { "?$it" } ?: ""} " +
                            "-> ${response.code} ${elapsed}ms ${text.length}B",
                    )
                    if (!response.isSuccessful) {
                        val detail = runCatching { ComiiJson.decodeFromString<ApiError>(text).detail }
                            .getOrNull()
                        throw ApiException(response.code, detail ?: "请求失败 (${response.code})")
                    }
                    text
                }
            } catch (error: Exception) {
                val elapsed = (System.nanoTime() - started) / 1_000_000
                AppLog.add("http", "${request.method} ${request.url.encodedPath} -> ERROR ${elapsed}ms ${error.message}")
                throw error
            }
        }

    private suspend fun get(path: String): String =
        execute(Request.Builder().url(api(path)).get().build())

    private suspend fun post(path: String, body: String): String =
        execute(
            Request.Builder()
                .url(api(path))
                .post(body.toRequestBody(JSON_MEDIA))
                .build()
        )

    private suspend fun put(path: String, body: String): String =
        execute(
            Request.Builder()
                .url(api(path))
                .put(body.toRequestBody(JSON_MEDIA))
                .build()
        )

    private suspend fun delete(path: String): String =
        execute(Request.Builder().url(api(path)).delete().build())

    private inline fun <reified T> decode(text: String): T = ComiiJson.decodeFromString(text)

    suspend fun ping(): PingResponse = decode(get("/ping"))

    suspend fun browse(path: String): BrowseResponse = decode(get("/browse?path=${encode(path)}"))

    suspend fun series(path: String): SeriesDetail = decode(get("/series?path=${encode(path)}"))

    suspend fun search(query: String): SearchResponse =
        decode(get("/search?q=${encode(query)}&limit=200"))

    suspend fun collection(path: String): CollectionResponse =
        decode(get("/collection?path=${encode(path)}"))

    suspend fun gallery(
        limit: Int = 300,
        offset: Int = 0,
        kind: String = "all",
        path: String = "",
        sort: String = "recent",
    ): GalleryResponse =
        decode(get("/gallery?kind=$kind&limit=$limit&offset=$offset&path=${encode(path)}&sort=$sort"))

    suspend fun setCover(path: String, name: String): ActionResult =
        decode(post("/cover", ComiiJson.encodeToString(SetCoverBody(path, name))))

    suspend fun setAlbumCover(path: String, series: String): ActionResult =
        decode(post("/album_cover", ComiiJson.encodeToString(AlbumCoverBody(path, series))))

    suspend fun addFavorite(
        path: String,
        name: String,
        collection: String = "默认",
    ): ActionResult {
        val body = JSONObject()
            .put("path", path)
            .put("name", name)
            .put("collection", collection)
            .toString()
        return decode(post("/favorites", body))
    }

    suspend fun removeFavorite(path: String, name: String): ActionResult {
        val body = JSONObject().put("path", path).put("name", name).toString()
        return decode(post("/favorites/remove", body))
    }

    suspend fun highlights(path: String, name: String): List<Pair<Long, String>> {
        val text = get("/highlights?path=${encode(path)}&name=${encode(name)}")
        val array = JSONObject(text).optJSONArray("items")
        val result = mutableListOf<Pair<Long, String>>()
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                result += item.optLong("time_ms") to item.optString("label")
            }
        }
        return result.sortedBy { it.first }
    }

    suspend fun addHighlight(path: String, name: String, timeMs: Long, label: String = ""): Unit {
        val body = JSONObject().put("path", path).put("name", name).put("time_ms", timeMs).put("label", label).toString()
        decode<ActionResult>(post("/highlights", body))
    }

    suspend fun removeHighlight(path: String, name: String, timeMs: Long): Unit {
        val body = JSONObject().put("path", path).put("name", name).put("time_ms", timeMs).toString()
        decode<ActionResult>(post("/highlights/delete", body))
    }

    suspend fun deleteFavoriteCollection(name: String): ActionResult {
        val body = JSONObject().put("name", name).toString()
        return decode(post("/favorites/collection/delete", body))
    }

    suspend fun authStatus(): AuthStatus = decode(get("/auth/status"))

    suspend fun authLogin(username: String, password: String, remember: Boolean = true): AuthResponse {
        val body = JSONObject().put("username", username).put("password", password).put("remember", remember).toString()
        return decode(post("/auth/login", body))
    }

    suspend fun authSetup(username: String, password: String): AuthResponse {
        val body = JSONObject().put("username", username).put("password", password).toString()
        return decode(post("/auth/setup", body))
    }

    suspend fun authMe(): AuthMe = decode(get("/auth/me"))

    suspend fun authLogout(): ActionResult = decode(post("/auth/logout", "{}"))

    suspend fun folders(): FolderResponse = decode(get("/folders"))

    suspend fun mediaInfo(path: String, name: String): MediaInfo =
        decode(get("/media/info?path=${encode(path)}&name=${encode(name)}"))

    suspend fun favoriteStatus(path: String, name: String): Pair<Boolean, List<String>> {
        val text = get("/favorites/status?path=${encode(path)}&name=${encode(name)}")
        val obj = JSONObject(text)
        val collections = mutableListOf<String>()
        val array = obj.optJSONArray("collections")
        if (array != null) {
            for (i in 0 until array.length()) collections += array.optString(i)
        }
        return obj.optBoolean("favorited") to collections
    }

    suspend fun deleteMedia(path: String, names: List<String>): ActionResult =
        decode(post("/media/delete", ComiiJson.encodeToString(MediaDeleteBody(path, names))))

    fun trashThumbUrl(entryId: String): String = api("/trash/thumb?entry_id=${encode(entryId)}")

    suspend fun tunnelEdge(): TunnelEdge = decode(get("/tunnel/edge"))

    suspend fun trash(): TrashListResponse = decode(get("/trash"))

    suspend fun progressAll(): Map<String, ReadingProgress> = decode(get("/progress"))

    suspend fun createFolder(parent: String, name: String, kind: String): ActionResult =
        decode(post("/folders", ComiiJson.encodeToString(CreateFolderBody(parent, name, kind))))

    suspend fun setFolderKind(path: String, kind: String): ActionResult =
        decode(post("/folders/kind", ComiiJson.encodeToString(SetFolderKindBody(path, kind))))

    suspend fun rename(path: String, newName: String): ActionResult =
        decode(post("/rename", ComiiJson.encodeToString(RenameBody(path, newName))))

    suspend fun move(paths: List<String>, to: String): BatchResult =
        decode(post("/move", ComiiJson.encodeToString(MoveBody(paths, to))))

    suspend fun deleteItem(path: String): ActionResult =
        decode(delete("/items?path=${encode(path)}"))

    suspend fun deleteItems(paths: List<String>): BatchResult =
        decode(post("/items/delete", ComiiJson.encodeToString(DeleteBody(paths))))

    suspend fun restore(entryId: String): ActionResult =
        decode(post("/trash/$entryId/restore", ""))

    suspend fun purge(entryId: String): ActionResult =
        decode(delete("/trash/$entryId"))

    suspend fun saveProgress(path: String, page: Int, total: Int): ReadingProgress =
        decode(put("/progress", ComiiJson.encodeToString(ProgressBody(path, page, total))))

    suspend fun upload(multipart: MultipartBody): ImportResult = run {
        val request = Request.Builder().url(api("/upload")).post(multipart).build()
        decode(execute(request))
    }

    fun pdfPageUrl(path: String, page: Int, width: Int): String =
        api("/media/pdf?path=${encode(path)}&page=$page&w=$width")

    suspend fun pdfInfo(path: String): PdfInfo = decode(get("/pdf/info?path=${encode(path)}"))

    fun imageUrl(path: String, name: String): String =
        api("/media/image?path=${encode(path)}&name=${encode(name)}")

    /** Page image downscaled to [width] pixels on the server (0 = original). */
    fun viewUrl(path: String, name: String, width: Int): String =
        if (width <= 0) imageUrl(path, name)
        else api("/media/view?path=${encode(path)}&name=${encode(name)}&w=$width")

    suspend fun tags(): TagsResponse = decode(get("/tags"))

    suspend fun seriesTags(path: String): SeriesTags =
        decode(get("/tags/series?path=${encode(path)}"))

    suspend fun saveTags(paths: List<String>, tags: List<String>, mode: String = "add"): SeriesTags =
        decode(put("/tags", ComiiJson.encodeToString(TagsBody(paths, tags, mode))))

    suspend fun createTag(name: String, group: String): TagCount =
        decode(post("/tags/create", ComiiJson.encodeToString(TagCreateBody(name, group))))

    suspend fun tagged(tag: String): TaggedResponse =
        decode(get("/tagged?tag=${encode(tag)}"))

    fun thumbUrl(path: String, name: String): String =
        api("/media/thumb?path=${encode(path)}&name=${encode(name)}")

    fun videoUrl(path: String, name: String): String =
        api("/media/video?path=${encode(path)}&name=${encode(name)}")

    fun videoThumbUrl(path: String, name: String): String =
        api("/media/video_thumb?path=${encode(path)}&name=${encode(name)}")

    fun resolve(relative: String?): String? {
        if (relative.isNullOrBlank()) return null
        return if (relative.startsWith("http")) relative else url(relative)
    }

    fun exportUrl(path: String): String = api("/export?path=${encode(path)}")

    suspend fun probePing(): PingResponse = decode(
        execute(Request.Builder().url(api("/ping")).get().build(), Http.probeClient)
    )

    /** True when the URL answers a Comii ping. */
    suspend fun isComiiServer(): Boolean = runCatching { probePing().status == "ok" }.getOrDefault(false)

    fun requestBuilder(path: String): Request.Builder = Request.Builder().url(api(path))

    fun rawRequest(path: String): Request = Request.Builder().url(api(path)).get().build()

    fun multipartBody(): MultipartBody.Builder = MultipartBody.Builder().setType(MultipartBody.FORM)

    class UploadPart(val fileName: String, val body: RequestBody)

    fun buildUpload(parts: List<UploadPart>, folder: String, name: String, direct: Boolean = false): MultipartBody {
        val builder = multipartBody().addFormDataPart("folder", folder).addFormDataPart("name", name).addFormDataPart("direct", direct.toString())
        parts.forEach { part ->
            builder.addFormDataPart("files", part.fileName, part.body)
        }
        return builder.build()
    }

    suspend fun aiStateGet(): String = get("/ai/state")

    suspend fun aiStatePut(stateJson: String): String =
        put("/ai/state", "{\"state\":$stateJson}")
}
