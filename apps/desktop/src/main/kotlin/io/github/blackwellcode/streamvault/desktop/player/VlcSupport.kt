package io.github.blackwellcode.streamvault.desktop.player

import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.concurrent.thread

/**
 * Finds libVLC: first the copy bundled with the app (`<resources>/vlc`), then a
 * system-wide VLC installation. Returns true when libVLC can be loaded.
 *
 * vlcj's Windows strategy also searches `jna.library.path` and sets
 * VLC_PLUGIN_PATH to `<dir>/plugins` itself.
 */
object VlcSupport {
    private val log = Logger.getLogger(VlcSupport::class.java.name)

    @Volatile
    private var discovered: Boolean? = null

    /** Stays open until the app exits, so that libVLC keeps its plugins loaded. */
    @Volatile
    private var warmFactory: MediaPlayerFactory? = null

    /**
     * Loads the more than 300 VLC plugins in the background. Without this, the first stream after a longer
     * break blocks the whole UI for several seconds.
     */
    fun warmUp(): Thread = thread(name = "vlc-warmup", isDaemon = true) {
        if (warmFactory != null || !discover()) return@thread
        val started = System.nanoTime()
        try {
            warmFactory = MediaPlayerFactory()
            log.info("libVLC preloaded in ${(System.nanoTime() - started) / 1_000_000} ms")
        } catch (e: RuntimeException) {
            log.log(Level.WARNING, "libVLC could not be preloaded", e)
        } catch (e: LinkageError) {
            log.log(Level.WARNING, "libVLC could not be preloaded", e)
        }
    }

    fun bundledDir(): File? {
        val resources = System.getProperty("compose.application.resources.dir") ?: return null
        val dir = File(resources, "vlc")
        return dir.takeIf { File(it, "libvlc.dll").isFile }
    }

    @Synchronized
    fun discover(): Boolean {
        discovered?.let { return it }
        val bundled = bundledDir()
        if (bundled != null) {
            val existing = System.getProperty("jna.library.path")
            System.setProperty(
                "jna.library.path",
                if (existing.isNullOrBlank()) bundled.absolutePath else bundled.absolutePath + File.pathSeparator + existing,
            )
        }
        val ok = NativeDiscovery().discover()
        if (!ok) log.severe("libVLC not found (bundled: ${bundled?.path ?: "no"})")
        discovered = ok
        return ok
    }
}
