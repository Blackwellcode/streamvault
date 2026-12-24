package io.github.blackwellcode.streamvault.desktop.system

import io.github.blackwellcode.streamvault.desktop.link.StreamVaultLink
import io.github.blackwellcode.streamvault.platform.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.util.concurrent.TimeUnit

/**
 * At most one running app per user. The first instance holds a file lock and listens
 * on 127.0.0.1; a second start sends it "show" (or "live <login>" for a
 * `streamvault://` link) and exits again.
 * Reason: autostart puts the app in the tray; clicking the shortcut should then show the
 * existing window instead of a second app with its own cookie and settings file.
 */
class SingleInstance private constructor(
    /** null: the lock file could not be opened; the app then runs without this protection. */
    private val lock: FileLock?,
    private val lockFile: RandomAccessFile?,
    private val server: ServerSocket,
    private val portFile: File,
) : AutoCloseable {

    /**
     * Starts receiving. [onShow] fires for "show window", [onOpenLive] with a validated
     * Twitch login for a `streamvault://live/<login>` start; both on a background thread.
     */
    // onShow last: `listen { … }` remains "show window".
    fun listen(onOpenLive: (String) -> Unit = {}, onShow: () -> Unit) {
        Thread({
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        // Short read timeout and fixed maximum length: a silent or chatty
                        // local client must not block receiving.
                        when (val message = parseMessage(readLine(socket))) {
                            Message.Show -> onShow()
                            is Message.OpenLive -> onOpenLive(message.login)
                            null -> Log.w(TAG, "Discarded unknown signal from a second instance")
                        }
                    }
                } catch (e: IOException) {
                    if (!server.isClosed) Log.e(TAG, "Signal from a second instance could not be read", e)
                }
            }
        }, "streamvault-single-instance").apply { isDaemon = true }.start()
    }

    override fun close() {
        try {
            server.close()
            // Without its own lock, the port file may belong to another running instance.
            if (lock != null && !portFile.delete() && portFile.exists()) Log.w(TAG, "Port file not deleted: $portFile")
            lock?.release()
            lockFile?.close()
        } catch (e: IOException) {
            Log.e(TAG, "Instance lock not released cleanly", e)
        }
    }

    companion object {
        private const val TAG = "SingleInstance"
        private const val SHOW = "show"
        private const val LIVE_PREFIX = "live "
        private const val MAX_MESSAGE_BYTES = 64
        private const val CONNECT_TIMEOUT_MS = 2_000
        private const val READ_TIMEOUT_MS = 1_000

        /** A second start searches for that long for an instance that has not yet published its port. */
        private const val SIGNAL_TIMEOUT_MS = 5_000L
        private const val SIGNAL_RETRY_MS = 100L

        /** Signal to the running instance: show window. */
        fun showMessage(): String = SHOW

        /** Signal to the running instance: open [login] in the live player (window included). */
        fun openLiveMessage(login: String): String {
            require(StreamVaultLink.isValidLogin(login)) { "Invalid Twitch login" }
            return LIVE_PREFIX + login
        }

        /**
         * First instance: returns the lock. If one is already running: sends it [message] (default:
         * show window) and returns null (caller exits).
         */
        fun acquire(dir: File, message: String = SHOW): SingleInstance? {
            dir.mkdirs()
            // Windows locks the whole file even against reading; the port is therefore in a separate file.
            val portFile = File(dir, "instance.port")
            val file = try {
                RandomAccessFile(File(dir, "instance.lock"), "rw")
            } catch (e: IOException) {
                // Better to start without protection against a second start than not at all.
                Log.e(TAG, "Lock file not usable", e)
                return SingleInstance(null, null, ServerSocket().apply { close() }, portFile)
            }
            val lock = try {
                file.channel.tryLock()
            } catch (e: IOException) {
                Log.e(TAG, "Locking not possible", e)
                file.close()
                return SingleInstance(null, null, ServerSocket().apply { close() }, portFile)
            } catch (e: OverlappingFileLockException) {
                Log.e(TAG, "Lock already held in the same process", e)
                null
            }
            if (lock == null) {
                file.close()
                // Only the process started by the user may grant foreground; otherwise only the taskbar flashes.
                ForegroundGrant.allowAny()
                signalUntilDelivered(portFile, message)
                return null
            }
            var opened: ServerSocket? = null
            val server = try {
                ServerSocket(0, 4, InetAddress.getLoopbackAddress()).also {
                    opened = it
                    portFile.writeText(it.localPort.toString())
                }
            } catch (e: IOException) {
                opened?.close()
                // Without receiving, the app still runs; only showing via a second start is missing.
                Log.e(TAG, "Receiving for a second instance is not possible", e)
                // The old port no longer belongs to anyone (or to an unrelated program).
                if (!portFile.delete() && portFile.exists()) Log.w(TAG, "Old port file not deleted: $portFile")
                ServerSocket().apply { close() }
            }
            return SingleInstance(lock, file, server, portFile)
        }

        /**
         * The running instance holds the lock briefly before its port is in the file; until then
         * the file is missing or names the port of a crashed run. Therefore retry several times.
         */
        private fun signalUntilDelivered(portFile: File, message: String) {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(SIGNAL_TIMEOUT_MS)
            while (true) {
                val port = readPort(portFile)
                if (port != null && signal(port, message)) return
                if (System.nanoTime() >= deadline) break
                Thread.sleep(SIGNAL_RETRY_MS)
            }
            Log.e(TAG, "Running instance not reachable, signal discarded")
        }

        private fun readPort(file: File): Int? = try {
            if (file.exists()) file.readText().trim().toIntOrNull()?.takeIf { it in 1..65_535 } else null
        } catch (e: IOException) {
            Log.e(TAG, "Port of the running instance could not be read", e)
            null
        }

        /**
         * Reads a line up to `\n`, end of file or [MAX_MESSAGE_BYTES]; the rest is ignored.
         * [READ_TIMEOUT_MS] applies to the whole line, not per byte.
         */
        private fun readLine(socket: Socket): String {
            val input = socket.getInputStream()
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(READ_TIMEOUT_MS.toLong())
            val out = ByteArrayOutputStream(MAX_MESSAGE_BYTES)
            while (out.size() < MAX_MESSAGE_BYTES) {
                val leftMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (leftMs <= 0) throw SocketTimeoutException("Signal not complete in time")
                socket.soTimeout = leftMs.toInt()
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                out.write(b)
            }
            return out.toString(Charsets.US_ASCII).trimEnd('\r')
        }

        internal sealed interface Message {
            data object Show : Message
            data class OpenLive(val login: String) : Message
        }

        /** Only known signals with a valid login; everything else is null. */
        internal fun parseMessage(line: String): Message? = when {
            line == SHOW -> Message.Show
            line.startsWith(LIVE_PREFIX) -> line.removePrefix(LIVE_PREFIX)
                .takeIf(StreamVaultLink::isValidLogin)
                ?.let { Message.OpenLive(it) }
            else -> null
        }

        private fun signal(port: Int, message: String): Boolean {
            return try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_TIMEOUT_MS)
                    socket.getOutputStream().write("$message\n".toByteArray(Charsets.US_ASCII))
                }
                true
            } catch (e: IOException) {
                Log.w(TAG, "Running instance not yet reachable: $e")
                false
            }
        }
    }
}
