package io.github.reosam.rex.data

import java.io.File
import kotlin.time.Instant

/**
 * Crash reports as files in [dir], one per crash, the last [keep] kept. Each holds the time, the app
 * version, the Android version, the device model and the stack trace.
 *
 * Exception messages are left out: they can quote a link, the server's address, a blog's name or a
 * post's text. The report keeps each exception's type and where in Rex's code (and the libraries') it
 * was thrown, which is what a fix needs.
 */
class FileCrashLog(
    private val dir: File,
    private val keep: Int = KEEP,
    private val now: () -> Long = System::currentTimeMillis,
) : CrashReports {

    /** Writes the crash. Called from the crash handler, so it never throws. */
    fun record(error: Throwable, info: CrashInfo) {
        try {
            dir.mkdirs()
            val time = now()
            val name = "crash-${time.toString().padStart(15, '0')}-${System.nanoTime() % 100_000}.txt"
            val partial = File(dir, "$name.part")
            partial.writeText(crashText(error, info, time))
            partial.renameTo(File(dir, name))
            files().drop(keep).forEach { it.delete() }
        } catch (_: Throwable) {
        }
    }

    override fun list(): List<CrashReport> = files().mapNotNull { f ->
        val time = f.name.removePrefix("crash-").substringBefore('-').toLongOrNull() ?: return@mapNotNull null
        runCatching { CrashReport(f.name, time, f.readText()) }.getOrNull()
    }

    override fun deleteAll() {
        dir.listFiles()?.filter { it.name.startsWith("crash-") }?.forEach { it.delete() }
    }

    /** Newest first. */
    private fun files(): List<File> =
        dir.listFiles { f -> f.name.startsWith("crash-") && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.name }.orEmpty()

    companion object {
        const val KEEP = 20
    }
}

/** Saves every uncaught exception to [log], then lets the system handle it as before (the app closes). */
fun installCrashHandler(log: FileCrashLog, info: CrashInfo) {
    Thread.setDefaultUncaughtExceptionHandler(crashHandler(log, info, Thread.getDefaultUncaughtExceptionHandler()))
}

fun crashHandler(log: FileCrashLog, info: CrashInfo, next: Thread.UncaughtExceptionHandler?) =
    Thread.UncaughtExceptionHandler { thread, error ->
        log.record(error, info)
        next?.uncaughtException(thread, error)
    }

private const val MAX_FRAMES = 80
private const val MAX_CAUSES = 8

/** The report's text: a header, then each exception's type and stack frames, causes after. */
fun crashText(error: Throwable, info: CrashInfo, time: Long): String = buildString {
    appendLine("Rex crash report")
    appendLine("Time: ${Instant.fromEpochMilliseconds(time)}")
    appendLine("App version: ${info.appVersion}")
    appendLine("Android version: ${info.androidVersion}")
    appendLine("Device model: ${info.deviceModel}")
    appendLine("(Exception messages are left out: they can hold links or text from posts.)")
    appendLine()
    append(CrashReport.EXCEPTION_PREFIX)
    appendThrowable(error, mutableSetOf(), 0)
}

private fun StringBuilder.appendThrowable(t: Throwable, seen: MutableSet<Throwable>, depth: Int) {
    if (!seen.add(t)) { appendLine("[${t.javaClass.name}, seen above]"); return }
    appendLine(t.javaClass.name)
    val frames = t.stackTrace
    frames.take(MAX_FRAMES).forEach { appendLine("    at ${frameText(it)}") }
    if (frames.size > MAX_FRAMES) appendLine("    ... ${frames.size - MAX_FRAMES} more")
    t.suppressed.forEach { append("Suppressed: "); appendThrowable(it, seen, depth + 1) }
    val cause = t.cause
    if (cause != null && depth < MAX_CAUSES) { append("Caused by: "); appendThrowable(cause, seen, depth + 1) }
}

/** Class, method, file and line only (no class loader or module names). */
private fun frameText(e: StackTraceElement): String {
    val where = when {
        e.isNativeMethod -> "Native Method"
        e.fileName == null -> "Unknown Source"
        e.lineNumber >= 0 -> "${e.fileName}:${e.lineNumber}"
        else -> e.fileName
    }
    return "${e.className}.${e.methodName}($where)"
}
