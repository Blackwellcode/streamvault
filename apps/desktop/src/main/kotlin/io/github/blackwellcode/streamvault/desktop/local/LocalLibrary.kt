package io.github.blackwellcode.streamvault.desktop.local

import org.json.JSONException
import org.json.JSONObject
import io.github.blackwellcode.streamvault.platform.Log
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

data class LocalVod(val relKey: String, val channel: String, val category: String, val file: File, val title: String, val game: String, val recordedAtMs: Long, val durationSec: Double?, val sizeBytes: Long, val chatFile: File?)

class LocalLibrary(val libraryDir: File) {
    private val tag = "LocalLibrary"
    private val metadata: Map<String, JSONObject> by lazy { readMetadata() }

    fun available(): Boolean = libraryDir.isDirectory

    fun scan(): List<LocalVod> {
        if (!available()) return emptyList()
        val chatFiles = mutableMapOf<String, File>()
        val videoFiles = mutableListOf<File>()
        val visited = HashSet<String>()
        fun walk(dir: File) {
            // Shortcuts/junctions can form loops: visit each real folder only once.
            val real = try { dir.canonicalPath } catch (e: IOException) {
                Log.e(tag, "Folder path cannot be resolved: ${dir.path}", e); return
            }
            if (!visited.add(real.lowercase(Locale.ROOT))) return
            val entries = try { dir.listFiles() } catch (e: SecurityException) {
                Log.e(tag, "Folder not readable: ${dir.path}", e); null
            }
            if (entries == null) {
                Log.e(tag, "Folder not readable: ${dir.path}")
                return
            }
            for (entry in entries) {
                val name = entry.name
                if (name.equals("\$RECYCLE.BIN", true) || name.equals("System Volume Information", true) || name.startsWith('.')) continue
                if (entry.isDirectory) {
                    if (name.equals("chat_logs", true)) {
                        indexChats(entry, chatFiles)
                    } else if (!name.equals("chat_chunks", true)) walk(entry)
                } else if (entry.isFile) {
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (ext in setOf("mp4", "mkv", "mov", "m4v", "webm") && !name.contains(".partial", true)) videoFiles += entry
                }
            }
        }
        walk(libraryDir)
        return videoFiles.mapNotNull { file ->
            if (!file.canRead()) {
                Log.e(tag, "File not readable: ${file.path}")
                return@mapNotNull null
            }
            try { toVod(file, chatFiles) } catch (e: IOException) {
                Log.e(tag, "File not readable: ${file.path}", e); null
            } catch (e: SecurityException) {
                Log.e(tag, "File not readable: ${file.path}", e); null
            }
        }.sortedByDescending { it.recordedAtMs }
    }

    fun channels(vods: List<LocalVod>): List<String> = vods.groupBy { it.channel.lowercase(Locale.ROOT) }
        .map { (_, items) -> items.first().channel to items.size }
        .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase(Locale.ROOT) })
        .map { it.first }

    private fun indexChats(dir: File, result: MutableMap<String, File>) {
        val entries = try { dir.listFiles() } catch (e: SecurityException) {
            Log.e(tag, "Chat folder not readable: ${dir.path}", e); null
        } ?: run { if (!dir.canRead()) Log.e(tag, "Chat folder not readable: ${dir.path}"); return }
        entries.forEach { f ->
            if (f.isDirectory && !f.name.startsWith('.')) indexChats(f, result)
            else if (f.isFile && f.extension.equals("jsonl", true)) result.putIfAbsent(f.nameWithoutExtension.lowercase(Locale.ROOT), f)
        }
    }

    private fun toVod(file: File, chats: Map<String, File>): LocalVod? {
        val relative = libraryDir.toPath().relativize(file.toPath()).toString().replace('\\', '/')
        val parts = relative.split('/')
        if (parts.size < 2) return null
        val channel = parts.first().trim('_')
        if (channel.isBlank()) return null
        val parent = file.parentFile?.name.orEmpty()
        val category = when {
            parent.equals("vods", true) -> "VODs"
            parent.equals("shorts", true) -> "Shorts"
            file.parentFile == libraryDir.resolve(parts.first()) -> "Recordings"
            else -> parent
        }
        val stem = file.nameWithoutExtension
        val meta = metadata[file.name.lowercase(Locale.ROOT)]
        val parsedName = filenameDate(stem)
        // The file name gives the start of the recording, started_at that of the stream: parts of a stream
        // would otherwise all carry the same time. The server also shows the time from the name.
        val at = parsedName ?: startedAtMs(meta?.opt("started_at")) ?: file.lastModified()
        val duration = meta?.optDouble("duration", Double.NaN)?.takeIf { it.isFinite() && it > 0 }
        val title = meta?.optString("title")?.takeIf { it.isNotBlank() } ?: fallbackTitle(stem)
        val game = meta?.optString("category").orEmpty()
        val size = try { file.length() } catch (e: SecurityException) {
            Log.e(tag, "File size not readable: ${file.path}", e); return null
        }
        return LocalVod(relative, channel, category, file, title, game, at, duration, size, chats[stem.lowercase(Locale.ROOT)])
    }

    private fun startedAtMs(value: Any?): Long? = when (value) {
        is Number -> (value.toDouble() * 1000).toLong()
        is String -> try { Instant.parse(value).toEpochMilli() } catch (_: DateTimeParseException) { null }
        else -> null
    }

    private fun filenameDate(stem: String): Long? {
        val match = Regex("_(?:tw|yt)_(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})$", RegexOption.IGNORE_CASE).find(stem)
            ?: return null
        return try { LocalDateTime.parse(match.groupValues[1], DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
        catch (_: DateTimeParseException) { null }
    }

    private fun fallbackTitle(stem: String): String {
        val match = Regex("^.+?_(tw|yt)_(\\d{4})-(\\d{2})-(\\d{2})_(\\d{2})-(\\d{2})-(\\d{2})$", RegexOption.IGNORE_CASE).find(stem)
        if (match != null) {
            val platform = match.groupValues[1]
            val month = match.groupValues[3]
            val day = match.groupValues[4]
            val hour = match.groupValues[5]
            val minute = match.groupValues[6]
            val label = if (platform.equals("yt", true)) "YouTube" else "Twitch"
            return "$label-Stream $day.$month.${match.groupValues[2]} $hour:$minute"
        }
        return stem.replace('_', ' ')
    }

    private fun readMetadata(): Map<String, JSONObject> {
        val file = File(libraryDir, ".meta/metadata.json").takeIf { it.isFile } ?: return emptyMap()
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            buildMap { for (key in root.keys()) root.optJSONObject(key)?.let { put(key.substringAfterLast('/').lowercase(Locale.ROOT), it) } }
        } catch (e: IOException) {
            Log.e(tag, "Metadata not readable: ${file.path}", e); emptyMap()
        } catch (e: JSONException) {
            Log.e(tag, "Corrupt metadata: ${file.path}", e); emptyMap()
        } catch (e: SecurityException) {
            Log.e(tag, "Metadata not readable: ${file.path}", e); emptyMap()
        }
    }
}
