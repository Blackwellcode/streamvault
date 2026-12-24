package io.github.blackwellcode.streamvault.platform

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Small replacement for Android's `SharedPreferences` (strings only), stored as a
 * properties file. Writes are atomic via a temp file. With `file = null`, in-memory only
 * (tests); [onApply] notifies tests of each write.
 */
class Prefs internal constructor(private val file: File?, private val onApply: () -> Unit) {

    constructor(file: File?) : this(file, {})

    private val lock = Any()

    /** File exists but could not be read: until that works, changes stay in memory and never overwrite it. */
    private var unread = false
    private val removedWhileUnread = mutableSetOf<String>()
    private val values: MutableMap<String, String> = load()

    private fun load(): MutableMap<String, String> {
        val map = linkedMapOf<String, String>()
        if (file == null || !file.isFile) return map
        try {
            val props = BusyFiles.retry { Properties().also { p -> file.reader(Charsets.UTF_8).use { p.load(it) } } }
            for (name in props.stringPropertyNames()) map[name] = props.getProperty(name)
        } catch (e: IOException) {
            unread = true
            Log.e(TAG, "Settings unreadable: ${file.path}", e)
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Settings corrupted: ${file.path}", e)
            try {
                Files.move(file.toPath(), File(file.parentFile, "${file.name}.bad").toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (moveError: IOException) {
                Log.e(TAG, "Could not back up corrupted settings: ${file.path}", moveError)
            }
        }
        return map
    }

    fun getString(key: String, default: String?): String? = synchronized(lock) { values[key] ?: default }

    fun contains(key: String): Boolean = synchronized(lock) { values.containsKey(key) }

    val all: Map<String, String> get() = synchronized(lock) { values.toMap() }

    fun edit(): Editor = Editor()

    inner class Editor internal constructor() {
        private val puts = linkedMapOf<String, String>()
        private val removes = linkedSetOf<String>()

        fun putString(key: String, value: String): Editor = apply { removes -= key; puts[key] = value }

        fun remove(key: String): Editor = apply { puts -= key; removes += key }

        fun apply() {
            synchronized(lock) {
                for (k in removes) values -= k
                values.putAll(puts)
                if (unread) {
                    removedWhileUnread += removes
                    removedWhileUnread -= puts.keys
                    mergeFromFile()
                }
                if (!unread) persist()
                onApply()
            }
        }
    }

    /** Makes up for the failed read; own changes since then take precedence. */
    private fun mergeFromFile() {
        unread = false
        val saved = load()
        if (unread) return
        for ((k, v) in saved) if (k !in removedWhileUnread) values.putIfAbsent(k, v)
        removedWhileUnread.clear()
    }

    private fun persist() {
        val target = file ?: return
        try {
            val props = Properties()
            for ((k, v) in values) props.setProperty(k, v)
            BusyFiles.replace(target) { tmp -> tmp.writer(Charsets.UTF_8).use { props.store(it, null) } }
        } catch (e: IOException) {
            Log.e(TAG, "Settings could not be saved: ${target.path}", e)
        }
    }

    companion object {
        private const val TAG = "Prefs"

        /** File `<name>.properties` in the app's data folder. */
        fun named(name: String): Prefs = Prefs(File(AppDirs.dataDir, "$name.properties"))
    }
}
