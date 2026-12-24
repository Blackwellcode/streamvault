package io.github.blackwellcode.streamvault.platform

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.logging.FileHandler
import java.util.logging.Level
import java.util.logging.Logger
import java.util.logging.SimpleFormatter

private const val LOG_FILE_LIMIT_BYTES = 2 * 1024 * 1024
private const val LOG_FILE_COUNT = 5

/** Determines the persistent log folder; environment values can be injected for tests. */
internal fun resolveLogDirectory(
    localAppData: String? = System.getenv("LOCALAPPDATA"),
    userHome: String = System.getProperty("user.home"),
): File = if (!localAppData.isNullOrBlank()) {
    File(localAppData, "StreamVault-Desktop/logs")
} else {
    File(userHome, ".streamvault-desktop/logs")
}

private class TimestampFormatter : SimpleFormatter() {
    private val timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
        .withZone(ZoneId.systemDefault())

    override fun format(record: java.util.logging.LogRecord): String = buildString {
        append(timestamp.format(Instant.ofEpochMilli(record.millis)))
        append(" [").append(record.level.name).append("] ")
        append(record.loggerName).append(" - ").append(formatMessage(record)).appendLine()
        record.thrown?.let { error ->
            append(error.stackTraceToString())
        }
    }
}

/**
 * Replacement for `android.util.Log` on the JVM, so that the data layer taken over from the Android app
 * can remain unchanged. Writes via java.util.logging.
 */
object Log {
    init {
        configureFileLogging()
        try {
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                Logger.getLogger("streamvault.uncaught").log(
                    Level.SEVERE,
                    "Uncaught exception in thread '${thread.name}'",
                    error,
                )
            }
        } catch (error: SecurityException) {
            System.err.println("StreamVault: Could not set up exception handler: ${error.message}")
        }
    }

    internal fun configureFileLogging(directory: File = resolveLogDirectory()) {
        try {
            if (!directory.exists() && !directory.mkdirs()) {
                throw IOException("Could not create log directory: $directory")
            }
            val handler = FileHandler(File(directory, "streamvault-%g.log").path, LOG_FILE_LIMIT_BYTES, LOG_FILE_COUNT, true)
            handler.encoding = "UTF-8"
            handler.formatter = TimestampFormatter()
            Logger.getLogger("").addHandler(handler)
        } catch (error: IOException) {
            System.err.println("StreamVault: Could not set up file logging: ${error.message}")
        } catch (error: SecurityException) {
            System.err.println("StreamVault: Could not set up file logging: ${error.message}")
        }
    }

    /** Forces logger initialization at application startup. */
    fun initialize() = Unit

    private fun logger(tag: String): Logger = Logger.getLogger("streamvault.$tag")

    fun e(tag: String, msg: String, tr: Throwable? = null): Int {
        logger(tag).log(Level.SEVERE, msg, tr)
        return 0
    }

    fun w(tag: String, msg: String, tr: Throwable? = null): Int {
        logger(tag).log(Level.WARNING, msg, tr)
        return 0
    }

    fun i(tag: String, msg: String): Int {
        logger(tag).info(msg)
        return 0
    }

    fun d(tag: String, msg: String): Int {
        logger(tag).fine(msg)
        return 0
    }
}
