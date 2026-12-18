package io.github.reosam.rex.data

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import kotlin.experimental.ExperimentalNativeApi
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Instant

/** The app's Application Support folder, where iPhone keeps Rex's own files out of the user's sight. */
@OptIn(ExperimentalForeignApi::class)
fun applicationSupportDir(): String {
    val dir = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
        .firstOrNull() as? String ?: error("No Application Support folder")
    NSFileManager.defaultManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
    return dir
}

/**
 * iPhone: crash reports as files in [dir] (Application Support/crashes), one per crash, the last [keep]
 * kept, in the same form as on Android so Settings → Crash reports reads them the same way. Exception
 * messages are left out, as on Android: they can quote a link, the server's address or a post's text.
 */
@OptIn(ExperimentalForeignApi::class)
class IosCrashLog(
    private val dir: String = "${applicationSupportDir()}/crashes",
    private val keep: Int = KEEP,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : CrashReports {
    private val files get() = NSFileManager.defaultManager

    /** Writes the crash. Called from the crash hook, so it never throws. */
    fun record(error: Throwable, info: CrashInfo) {
        try {
            files.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
            val time = now()
            val name = "crash-${time.toString().padStart(15, '0')}-${Random.nextInt(100_000)}.txt"
            @Suppress("CAST_NEVER_SUCCEEDS")
            (iosCrashText(error, info, time) as NSString)
                .writeToFile("$dir/$name", atomically = true, encoding = NSUTF8StringEncoding, error = null)
            names().drop(keep).forEach { files.removeItemAtPath("$dir/$it", null) }
        } catch (_: Throwable) {
        }
    }

    override fun list(): List<CrashReport> = names().mapNotNull { name ->
        val time = name.removePrefix("crash-").substringBefore('-').toLongOrNull() ?: return@mapNotNull null
        val text = NSString.stringWithContentsOfFile("$dir/$name", NSUTF8StringEncoding, null) ?: return@mapNotNull null
        CrashReport(name, time, text)
    }

    override fun deleteAll() {
        files.contentsOfDirectoryAtPath(dir, null)?.filterIsInstance<String>()
            ?.filter { it.startsWith("crash-") }?.forEach { files.removeItemAtPath("$dir/$it", null) }
    }

    /** Newest first. */
    private fun names(): List<String> = files.contentsOfDirectoryAtPath(dir, null).orEmpty()
        .filterIsInstance<String>().filter { it.startsWith("crash-") && it.endsWith(".txt") }.sortedDescending()

    companion object {
        const val KEEP = 20
    }
}

/**
 * Saves every exception nothing caught to [log] through Kotlin/Native's unhandled-exception hook, then
 * hands it to the hook that was there before; the app then closes as it would have.
 */
@OptIn(ExperimentalNativeApi::class)
fun installCrashHandler(log: IosCrashLog, info: CrashInfo) {
    var previous: ReportUnhandledExceptionHook? = null
    previous = setUnhandledExceptionHook { error ->
        log.record(error, info)
        previous?.invoke(error)
    }
}

private const val MAX_FRAMES = 80
private const val MAX_CAUSES = 8

/** The report's text: a header, then each exception's type and stack frames, causes after. */
@OptIn(ExperimentalNativeApi::class)
fun iosCrashText(error: Throwable, info: CrashInfo, time: Long): String = buildString {
    appendLine("Rex crash report")
    appendLine("Time: ${Instant.fromEpochMilliseconds(time)}")
    appendLine("App version: ${info.appVersion}")
    appendLine("iOS version: ${info.androidVersion}")
    appendLine("Device model: ${info.deviceModel}")
    appendLine("(Exception messages are left out: they can hold links or text from posts.)")
    appendLine()
    append(CrashReport.EXCEPTION_PREFIX)
    appendThrowable(error, mutableSetOf(), 0)
}

@OptIn(ExperimentalNativeApi::class)
private fun StringBuilder.appendThrowable(t: Throwable, seen: MutableSet<Throwable>, depth: Int) {
    val type = t::class.qualifiedName ?: t::class.simpleName ?: "Throwable"
    if (!seen.add(t)) { appendLine("[$type, seen above]"); return }
    appendLine(type)
    // Each frame as Kotlin/Native prints it: image, address and function, never the message
    val frames = t.getStackTrace()
    frames.take(MAX_FRAMES).forEach { appendLine("    at ${it.trim()}") }
    if (frames.size > MAX_FRAMES) appendLine("    ... ${frames.size - MAX_FRAMES} more")
    t.suppressedExceptions.forEach { append("Suppressed: "); appendThrowable(it, seen, depth + 1) }
    val cause = t.cause
    if (cause != null && depth < MAX_CAUSES) { append("Caused by: "); appendThrowable(cause, seen, depth + 1) }
}
