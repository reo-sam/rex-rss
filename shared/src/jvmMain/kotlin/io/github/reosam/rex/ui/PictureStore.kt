package io.github.reosam.rex.ui

import androidx.compose.runtime.staticCompositionLocalOf
import io.github.reosam.rex.source.MOBILE_USER_AGENT
import io.github.reosam.rex.source.defaultHttpClient
import io.github.reosam.rex.source.isWebAddress
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

/** At most this much is kept on disk, so a post opened again shows its pictures at once. */
private const val PICTURES_KEPT_BYTES = 200L * 1024 * 1024

/** A picture kept longer than this is fetched again when a post next shows it; some blogs replace one in place. */
private const val PICTURES_KEPT_MS = 7L * 24 * 60 * 60 * 1000

/** How many pictures are fetched at once. */
private const val AT_ONCE = 6

/** What the desktop asks a server for: Skia, which draws them, has no AVIF, so a server that can choose sends another. */
private const val DESKTOP_IMAGE_KINDS = "image/webp,image/png,image/svg+xml,image/jpeg,image/gif,image/*;q=0.5,*/*;q=0.3"

/**
 * The desktop's pictures, for the reader and the viewer: fetched with the app's HTTP client from the addresses
 * the post gives, and kept in a folder.
 */
class PictureStore internal constructor(
    private val kept: ImageFolder?,
    private val fetch: suspend (url: String, referer: String) -> ByteArray,
) {
    /** The app's own, keeping its pictures in [folder]. */
    constructor(folder: File) : this(ImageFolder(folder, PICTURES_KEPT_BYTES), overHttp())

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val permits = Semaphore(AT_ONCE)
    private val running = mutableMapOf<String, Deferred<ByteArray>>()

    /** The picture at [url], from the folder or else the web. Throws when there is none to be had. */
    internal suspend fun bytes(url: String, referer: String): ByteArray {
        if (url.startsWith("data:", ignoreCase = true)) return dataUrlBytes(url)
        if (!isWebAddress(url)) throw ImageProblem("not a web address")
        val here = withContext(Dispatchers.IO) { kept?.read(url) }
        if (here != null && here.age < PICTURES_KEPT_MS) return here.bytes
        return try {
            download(url, referer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // An old copy is better than none, offline above all
            here?.bytes ?: throw e
        }
    }

    /** One download however many ask, which goes on when they stop asking: the picture is then there next time. */
    private suspend fun download(url: String, referer: String): ByteArray {
        val job = synchronized(running) {
            running.getOrPut(url) {
                scope.async {
                    try {
                        permits.withPermit {
                            // It may have come since the folder was looked in
                            fresh(url) ?: fetch(url, referer).also { kept?.write(url, it) }
                        }
                    } finally {
                        synchronized(running) { running.remove(url) }
                    }
                }
            }
        }
        return job.await()
    }

    private fun fresh(url: String): ByteArray? = kept?.read(url)?.takeIf { it.age < PICTURES_KEPT_MS }?.bytes

    /** Forgets every picture, when the person signs out or starts over. */
    fun clear() {
        kept?.clear()
    }
}

private fun overHttp(): suspend (String, String) -> ByteArray {
    val client by lazy {
        defaultHttpClient().config {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 20_000
                requestTimeoutMillis = 120_000
            }
        }
    }
    return { url, referer -> client.fetchImage(url, referer, DESKTOP_IMAGE_KINDS, MOBILE_USER_AGENT).first }
}

/**
 * The store the reader draws from; the app's window provides one (desktopApp's Main.kt). Without one no
 * picture loads, so no test ever fetches any.
 */
val LocalPictureStore = staticCompositionLocalOf<PictureStore?> { null }

/** The folder for what Rex can fetch again: XDG's cache on Linux, %LOCALAPPDATA% on Windows. */
fun desktopCacheDir(): File {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    val home = System.getProperty("user.home")
    return when {
        // Not "Rex", where the installer puts the app itself
        os.contains("win") -> File(System.getenv("LOCALAPPDATA") ?: "$home\\AppData\\Local", "Rex cache")
        os.contains("mac") -> File(home, "Library/Caches/Rex")
        else -> File(System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotEmpty() } ?: "$home/.cache", "rex")
    }
}

/**
 * Pictures as files in [dir], at most [limit] bytes of them: past that, those fetched longest ago go first. A
 * disk that can't be written to keeps nothing, and the pictures still show.
 */
internal class ImageFolder(private val dir: File, private val limit: Long, private val now: () -> Long = System::currentTimeMillis) {
    class Kept(val bytes: ByteArray, val age: Long)

    /** Bytes in the folder; counted when first needed. */
    private var total = -1L

    @Synchronized
    fun read(url: String): Kept? {
        val file = file(url)
        return try {
            if (file.isFile) Kept(file.readBytes(), now() - file.lastModified()) else null
        } catch (e: IOException) {
            null
        }
    }

    @Synchronized
    fun write(url: String, bytes: ByteArray) {
        if (bytes.size > limit) return
        try {
            dir.mkdirs()
            if (total < 0) total = files().sumOf { it.length() }
            val file = file(url)
            val before = file.length()
            // Whole or not at all, even if Rex is closed half-way
            val part = File(dir, file.name + ".part")
            part.writeBytes(bytes)
            part.setLastModified(now())
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            total += bytes.size - before
            if (total > limit) trim()
        } catch (e: IOException) {
            total = -1
        }
    }

    @Synchronized
    fun clear() {
        files().forEach { it.delete() }
        total = -1
    }

    private fun trim() {
        val oldest = files().map { Triple(it, it.lastModified(), it.length()) }.sortedBy { it.second }
        total = oldest.sumOf { it.third }
        // A little further than the limit, so that not every new picture has the folder gone through again
        val aim = limit - limit / 20
        for ((file, _, size) in oldest) {
            if (total <= aim) break
            if (file.delete()) total -= size
        }
    }

    /** Only what Rex put there. */
    private fun files(): List<File> = dir.listFiles { f -> NAME.matches(f.name) }.orEmpty().toList()

    private fun file(url: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(url.encodeToByteArray())
        return File(dir, hash.joinToString("") { "%02x".format(it) })
    }

    private companion object {
        val NAME = Regex("[0-9a-f]{64}(\\.part)?")
    }
}

/** The bytes of a picture written into the post itself. */
internal fun dataUrlBytes(url: String): ByteArray {
    val comma = url.indexOf(',')
    if (comma < 0) throw ImageProblem("not a data address")
    val data = url.substring(comma + 1)
    // A plus sign is itself here, not a space
    val plain = if ('%' in data) URLDecoder.decode(data.replace("+", "%2B"), Charsets.ISO_8859_1) else data
    return if (url.substring(0, comma).endsWith(";base64", ignoreCase = true)) Base64.getMimeDecoder().decode(plain)
    else plain.toByteArray(Charsets.ISO_8859_1)
}
