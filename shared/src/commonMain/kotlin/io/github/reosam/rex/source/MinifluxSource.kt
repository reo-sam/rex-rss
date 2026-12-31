package io.github.reosam.rex.source

import io.github.reosam.rex.data.MAX_ICON_BYTES
import io.github.reosam.rex.data.base64Picture
import io.github.reosam.rex.data.withoutInlineTags

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Instant

/**
 * [FeedSource] for the Miniflux REST API (checked against Miniflux 2.3.6), authenticated with an API key.
 * Uses `/v1/me`, `/v1/feeds`, `/v1/icons/{id}`, `/v1/categories`, `GET /v1/entries`, `PUT /v1/entries`,
 * `POST /v1/discover`, `POST /v1/feeds`, `DELETE /v1/feeds/{id}`, `GET /v1/entries?search=`, `GET /v1/entries/{id}`, `PUT /v1/entries/{id}/bookmark` and `GET /v1/entries/{id}/fetch-content`.
 *
 * @param baseUrl the server address as the user typed it, e.g. `http://100.101.102.103:8080`
 */
class MinifluxSource(
    baseUrl: String,
    private val apiKey: String,
    engineClient: HttpClient = defaultHttpClient(),
) : FeedSource {
    private val base = normalizeServerUrl(baseUrl)

    private val client = engineClient.config {
        defaultRequest { header("X-Auth-Token", apiKey) }
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 120_000
            socketTimeoutMillis = 60_000
        }
    }

    override suspend fun me(): RemoteAccount {
        val me: MeJson = call { client.get("$base/v1/me") }
        if (me.username.isEmpty()) throw SourceException.NotMiniflux("no user in the answer to /v1/me")
        return RemoteAccount(me.id, me.username)
    }

    override suspend fun feeds(): List<RemoteFeed> =
        call<List<FeedJson>> { client.get("$base/v1/feeds") }.map {
            RemoteFeed(it.id, it.title, it.siteUrl, it.feedUrl, it.category?.id, it.icon?.iconId?.takeIf { id -> id > 0 }?.let { id -> ICON_KEY + id })
        }

    /**
     * `GET /v1/icons/{id}`: `{"id": 7, "mime_type": "image/png", "data": "image/png;base64,iVBOR…"}`. Miniflux keeps
     * each picture once, by a hash of it, so blogs with the same picture have the same icon id.
     */
    override suspend fun icon(key: String): ByteArray? {
        val id = key.removePrefix(ICON_KEY).toLongOrNull() ?: return null
        val most = MAX_ICON_BYTES * 3L / 2 // in base64, with room for the rest
        val answer = send {
            client.prepareGet("$base/v1/icons/$id").execute { response ->
                if (response.status.value == 404 && response.headers["Content-Type"].orEmpty().contains("json")) return@execute null
                checkStatus(response)
                response.bodyAsChannel().readBuffer(most + 1).takeIf { it.size <= most }?.readByteArray()?.decodeToString()
            }
        } ?: return null
        val data = try {
            json.decodeFromString<IconJson>(answer).data
        } catch (e: IllegalArgumentException) { // SerializationException is one
            throw SourceException.NotMiniflux("unexpected answer")
        }
        return base64Picture(data)
    }

    override suspend fun categories(): List<RemoteCategory> =
        call<List<CategoryJson>> { client.get("$base/v1/categories") }.map { RemoteCategory(it.id, it.title) }

    override suspend fun entries(query: EntryQuery): EntryPage {
        require(query.limit in 1..EntryQuery.MAX_PAGE) { "limit must be 1 to ${EntryQuery.MAX_PAGE}" }
        val page: EntriesJson = call {
            client.get("$base/v1/entries") {
                parameter("order", "id")
                parameter("direction", "asc")
                parameter("limit", query.limit)
                parameter("offset", query.offset)
                query.afterEntryId?.let { parameter("after_entry_id", it) }
                query.changedAfterEpochSeconds?.let { parameter("changed_after", it) }
            }
        }
        return EntryPage(page.total, page.entries.map { it.toRemote() })
    }

    override suspend fun setRead(entryIds: List<Long>, read: Boolean) {
        if (entryIds.isEmpty()) return
        // Miniflux takes many ids at once; keep requests modest
        entryIds.chunked(500).forEach { chunk ->
            val response = send {
                client.put("$base/v1/entries") {
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(StatusJson.serializer(), StatusJson(chunk, if (read) "read" else "unread")))
                }
            }
            checkStatus(response)
        }
    }

    override suspend fun isStarred(entryId: Long): Boolean? {
        val response = send { client.get("$base/v1/entries/$entryId") }
        if (response.status.value == 404) return null
        checkStatus(response)
        return try {
            json.decodeFromString<EntryJson>(response.bodyAsText()).starred
        } catch (e: SerializationException) {
            throw SourceException.NotMiniflux("unexpected answer")
        } catch (e: IllegalArgumentException) {
            throw SourceException.NotMiniflux("unexpected answer")
        }
    }

    /** `PUT /v1/entries/{id}/bookmark`: Miniflux 2.3.6 sets `starred = NOT starred` and answers 204. */
    override suspend fun toggleStarred(entryId: Long) {
        checkStatus(send { client.put("$base/v1/entries/$entryId/bookmark") })
    }

    /**
     * Miniflux's "fetch original content", the API behind the web interface's button of the same name
     * (`GET /v1/entries/{id}/fetch-content`, checked in the 2.3.6 source). Miniflux downloads the post's
     * page, extracts the article with its scraper rules, sanitises it and returns it. Without
     * `update_content=true` it doesn't save the result; the web interface's button does. Rex keeps the
     * article locally and leaves the server's copy as the feed sent it.
     */
    override suspend fun fullArticle(entryId: Long): String {
        val answer: ContentJson = call { client.get("$base/v1/entries/$entryId/fetch-content") }
        if (answer.content.isBlank()) throw SourceException.Server(200, "no article on the page")
        return answer.content
    }

    /**
     * `GET /v1/entries?search=`: Miniflux matches the text with PostgreSQL's `websearch_to_tsquery`, so it
     * is sent as typed and keeps the server's own syntax (quotes, minus, "or").
     */
    override suspend fun search(text: String, limit: Int): List<RemoteEntry> {
        val page: EntriesJson = call {
            client.get("$base/v1/entries") {
                parameter("search", text)
                parameter("order", "published_at")
                parameter("direction", "desc")
                parameter("limit", limit.coerceIn(1, EntryQuery.MAX_PAGE))
            }
        }
        return page.entries.map { it.toRemote() }
    }

    /**
     * `POST /v1/discover`: Miniflux opens the page and looks for feeds as its own "Add feed" page does. Where
     * it finds none it answers 404 with its usual JSON error, which any other server's 404 doesn't have.
     */
    override suspend fun discover(address: String): List<RemoteFoundFeed> {
        val response = send {
            client.post("$base/v1/discover") {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(DiscoverJson.serializer(), DiscoverJson(address)))
            }
        }
        if (response.status.value == 404 && response.headers["Content-Type"].orEmpty().contains("json")) return emptyList()
        return decode<List<FoundJson>>(response).map { RemoteFoundFeed(it.url, it.title) }
    }

    /** `POST /v1/feeds`: Miniflux fetches the feed before it answers, so its posts are there for the next sync. */
    override suspend fun createFeed(feedUrl: String, categoryId: Long?): Long = call<CreatedJson> {
        client.post("$base/v1/feeds") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(CreateFeedJson.serializer(), CreateFeedJson(feedUrl, categoryId)))
        }
    }.feedId

    /**
     * `DELETE /v1/feeds/{id}`: Miniflux 2.3.6 deletes the feed's row and answers 204; its database deletes with it
     * every post of the feed, whatever its status or star, and their enclosures. A feed it doesn't have gets a 404
     * with its usual JSON error, which any other server's 404 doesn't have.
     */
    override suspend fun deleteFeed(feedId: Long) {
        val response = send { client.delete("$base/v1/feeds/$feedId") }
        if (response.status.value == 404 && response.headers["Content-Type"].orEmpty().contains("json")) return
        checkStatus(response)
    }

    /** `GET /v1/feeds/{id}/entries?starred=true`, of which only the total is wanted. */
    override suspend fun starredCount(feedId: Long): Int = call<EntriesJson> {
        client.get("$base/v1/feeds/$feedId/entries") {
            parameter("starred", true)
            parameter("limit", 1)
        }
    }.total.toInt()

    private suspend inline fun <reified T> call(request: () -> HttpResponse): T {
        return decode(send(request))
    }

    private suspend inline fun <reified T> decode(response: HttpResponse): T {
        checkStatus(response)
        val text = response.bodyAsText()
        return try {
            json.decodeFromString<T>(text)
        } catch (e: SerializationException) {
            throw SourceException.NotMiniflux("unexpected answer")
        } catch (e: IllegalArgumentException) {
            throw SourceException.NotMiniflux("unexpected answer")
        }
    }

    private suspend inline fun <T> send(request: () -> T): T = try {
        request()
    } catch (e: CancellationException) {
        throw e
    } catch (e: SourceException) {
        throw e
    } catch (e: Exception) {
        throw SourceException.Unreachable(e)
    }

    private suspend fun checkStatus(response: HttpResponse) {
        val status = response.status.value
        if (status == 401 || status == 403) throw SourceException.Unauthorized()
        if (status == 404) throw SourceException.NotMiniflux("no Miniflux API at this address")
        if (!response.status.isSuccess()) {
            val detail = runCatching { json.decodeFromString<ErrorJson>(response.bodyAsText()).errorMessage }
                .getOrNull()?.takeIf { it.isNotEmpty() } ?: response.status.description
            throw SourceException.Server(status, detail)
        }
        val type = response.headers["Content-Type"].orEmpty()
        if (status != 204 && !type.contains("json")) {
            throw SourceException.NotMiniflux("the answer isn't JSON")
        }
    }

    companion object {
        internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** What comes before the server's icon id in [RemoteFeed.icon]. */
        private const val ICON_KEY = "miniflux-"
    }
}

/** Adds http:// when no scheme was typed and drops trailing slashes. */
fun normalizeServerUrl(raw: String): String {
    var url = raw.trim().trimEnd('/')
    if (!url.contains("://")) url = "http://$url"
    return url
}

internal expect fun defaultHttpClient(): HttpClient

/** Miniflux sends times as RFC 3339 with an offset; a few feeds send nonsense, which becomes 0. */
internal fun parseTime(value: String): Long = runCatching { Instant.parse(value).toEpochMilliseconds() }.getOrDefault(0L)

@Serializable
private data class MeJson(val id: Long = 0, val username: String = "")

@Serializable
private data class CategoryJson(val id: Long, val title: String = "")

@Serializable
private data class FeedJson(
    val id: Long,
    val title: String = "",
    @SerialName("site_url") val siteUrl: String = "",
    @SerialName("feed_url") val feedUrl: String = "",
    val category: CategoryJson? = null,
    val icon: FeedIconJson? = null,
)

@Serializable
private data class FeedIconJson(@SerialName("icon_id") val iconId: Long = 0)

@Serializable
private data class IconJson(val data: String = "")

@Serializable
private data class EntriesJson(val total: Long = 0, val entries: List<EntryJson> = emptyList())

@Serializable
private data class EntryJson(
    val id: Long,
    @SerialName("feed_id") val feedId: Long,
    val status: String = "unread",
    val title: String = "",
    val url: String = "",
    val author: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    @SerialName("changed_at") val changedAt: String = "",
    val content: String = "",
    val starred: Boolean = false,
    val tags: List<String>? = null,
) {
    fun toRemote() = RemoteEntry(
        id = id,
        feedId = feedId,
        title = withoutInlineTags(title),
        url = url,
        author = author,
        published = parseTime(publishedAt),
        changedAt = parseTime(changedAt),
        content = content,
        read = status == "read",
        starred = starred,
        tags = tags.orEmpty(),
    )
}

@Serializable
private data class StatusJson(@SerialName("entry_ids") val entryIds: List<Long>, val status: String)

@Serializable
private data class DiscoverJson(val url: String)

@Serializable
private data class FoundJson(val url: String, val title: String = "")

/** Without a category (left out when null), Miniflux uses its first. */
@Serializable
private data class CreateFeedJson(@SerialName("feed_url") val feedUrl: String, @SerialName("category_id") val categoryId: Long? = null)

@Serializable
private data class CreatedJson(@SerialName("feed_id") val feedId: Long)

@Serializable
private data class ContentJson(val content: String = "")

@Serializable
private data class ErrorJson(@SerialName("error_message") val errorMessage: String = "")
