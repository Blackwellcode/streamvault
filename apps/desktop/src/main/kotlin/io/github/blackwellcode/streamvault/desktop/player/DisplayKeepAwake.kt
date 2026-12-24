package io.github.blackwellcode.streamvault.desktop.player

import com.sun.jna.LastErrorException
import com.sun.jna.platform.win32.Kernel32
import io.github.blackwellcode.streamvault.platform.Log
import java.util.concurrent.Executors

/**
 * Tracks which players are currently playing; while any is running, the display and system stay awake
 * (no screensaver, no monitor sleep). [apply] only receives state changes.
 */
internal class KeepAwakeHolders(private val apply: (awake: Boolean) -> Unit) {
    private val holders = HashSet<Any>()

    @Synchronized
    fun hold(owner: Any) {
        if (holders.add(owner) && holders.size == 1) apply(true)
    }

    @Synchronized
    fun release(owner: Any) {
        if (holders.remove(owner) && holders.isEmpty()) apply(false)
    }
}

/** Windows binding: `SetThreadExecutionState` is per thread, so always use the same thread. */
internal object DisplayKeepAwake {
    private const val TAG = "DisplayKeepAwake"
    private const val ES_CONTINUOUS = 0x80000000.toInt()
    private const val ES_SYSTEM_REQUIRED = 0x00000001
    private const val ES_DISPLAY_REQUIRED = 0x00000002

    private val thread = Executors.newSingleThreadExecutor { r ->
        Thread(r, "keep-awake").apply { isDaemon = true }
    }

    private val holders = KeepAwakeHolders { awake ->
        thread.execute {
            val flags = if (awake) ES_CONTINUOUS or ES_SYSTEM_REQUIRED or ES_DISPLAY_REQUIRED else ES_CONTINUOUS
            try {
                if (Kernel32.INSTANCE.SetThreadExecutionState(flags) == 0) {
                    Log.w(TAG, "SetThreadExecutionState rejected (awake=$awake)")
                }
            } catch (e: LastErrorException) {
                Log.e(TAG, "SetThreadExecutionState failed", e)
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "kernel32 could not be loaded", e)
            }
        }
    }

    fun hold(owner: Any) = holders.hold(owner)

    fun release(owner: Any) = holders.release(owner)
}
