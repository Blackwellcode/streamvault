package io.github.blackwellcode.streamvault.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import java.util.concurrent.ConcurrentLinkedQueue
import javax.swing.SwingUtilities
import kotlin.coroutines.CoroutineContext

/**
 * Collects the tasks of a test scene and runs them on the test thread. With the
 * `Dispatchers.Unconfined` setting, they would keep running in other threads after every wait, while drawing was happening.
 */
internal class SceneDispatcher : CoroutineDispatcher() {
    private val queue = ConcurrentLinkedQueue<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue += block
    }

    /** Only what is pending now; what is queued later runs on the next call. */
    fun runPending() = repeat(queue.size) { queue.poll()?.run() }
}

/**
 * Runs [block] on the Swing thread, without a window. Compose posts part of its layout bookkeeping there;
 * a scene drawn on the test thread now and then collides with it ("not found in RectList").
 */
internal fun onSwingThread(block: () -> Unit) {
    var failure: Throwable? = null
    SwingUtilities.invokeAndWait {
        try {
            block()
        } catch (e: Throwable) {
            failure = e // Thrown again below so that the test reports it itself.
        }
    }
    failure?.let { throw it }
}
