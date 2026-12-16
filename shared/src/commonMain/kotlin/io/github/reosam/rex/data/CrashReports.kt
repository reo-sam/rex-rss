package io.github.reosam.rex.data

/** One saved crash: when it happened and the report's plain text. */
data class CrashReport(val id: String, val time: Long, val text: String) {
    /** The exception's type, the line the list shows. */
    val summary: String get() = text.lineSequence().firstOrNull { it.startsWith(EXCEPTION_PREFIX) }
        ?.removePrefix(EXCEPTION_PREFIX).orEmpty().ifBlank { "Crash" }

    companion object {
        const val EXCEPTION_PREFIX = "Exception: "
    }
}

/** The phone, app and system a crash happened on. Nothing about the owner's posts, blogs or server. */
data class CrashInfo(val appVersion: String, val androidVersion: String, val deviceModel: String)

/** The crash reports kept on this device, newest first. Nothing is ever sent anywhere automatically. */
interface CrashReports {
    fun list(): List<CrashReport>
    fun deleteAll()
}

/** For an app with no crash log (tests that don't need one). */
object NoCrashReports : CrashReports {
    override fun list(): List<CrashReport> = emptyList()
    override fun deleteAll() {}
}
