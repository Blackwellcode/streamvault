package io.github.blackwellcode.streamvault.player

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ClipJob
import io.github.blackwellcode.streamvault.data.ClipResult
import io.github.blackwellcode.streamvault.data.ClipStatus

class ClipControllerTest {
    private lateinit var scope: CoroutineScope
    private lateinit var api: FakeClipApi
    private lateinit var saver: FakeClipSaver

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        api = FakeClipApi()
        saver = FakeClipSaver()
    }

    @After fun tearDown() { scope.cancel() }

    @Test fun liveClipMovesFromWorkingToSavedWithGalleryUri() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.DONE))
        val saveGate = CompletableDeferred<Unit>()
        saver.gate = saveGate
        val controller = ClipController(api, saver, scope)

        controller.clipLive("somechannel")
        assertTrue(controller.state.value is ClipUiState.Working)
        saveGate.complete(Unit)
        await { controller.state.value is ClipUiState.Saved }

        val saved = controller.state.value as ClipUiState.Saved
        assertEquals("content://gallery/clip", saved.galleryUri)
        assertFalse(saved.trimmed)
    }

    @Test fun errorJobBecomesFailedWithServerMessage() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.ERROR, message = "Encoder error"))
        val controller = ClipController(api, saver, scope)
        controller.clipLive("somechannel")
        await { controller.state.value is ClipUiState.Failed }
        assertEquals("Encoder error", (controller.state.value as ClipUiState.Failed).message)
    }

    @Test fun pollingTimeoutBecomesFailed() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.RUNNING))
        api.jobResult = ClipResult.Ok(job(ClipStatus.RUNNING))
        var clock = 0L
        val controller = ClipController(api, saver, scope, nowMs = { clock })
        controller.clipLive("somechannel")
        await { api.jobCalls > 0 }
        clock = Long.MAX_VALUE
        await { controller.state.value is ClipUiState.Failed }
        assertEquals("Clip takes too long", (controller.state.value as ClipUiState.Failed).message)
    }

    @Test fun threeConsecutivePollingErrorsBecomeFailed() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.RUNNING))
        api.jobResults = ArrayDeque(List(3) { ClipResult.Failed("Polling error") })
        val controller = ClipController(api, saver, scope)
        controller.clipLive("somechannel")
        await(timeoutMs = 10_000) { controller.state.value is ClipUiState.Failed }
        assertEquals("Polling error", (controller.state.value as ClipUiState.Failed).message)
        assertEquals(3, api.jobCalls)
    }

    @Test fun loggedOutDuringPollingFailsImmediately() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.RUNNING))
        api.jobResults = ArrayDeque(listOf(ClipResult.LoggedOut, ClipResult.Ok(job(ClipStatus.RUNNING))))
        val controller = ClipController(api, saver, scope)
        controller.clipLive("somechannel")
        await { controller.state.value is ClipUiState.Failed }
        assertEquals("Signed out, please sign in again", (controller.state.value as ClipUiState.Failed).message)
        assertEquals(1, api.jobCalls)
    }

    @Test fun runtimeExceptionBecomesFailed() = runBlocking {
        api.startException = IllegalStateException("Unexpected")
        val logged = mutableListOf<Throwable>()
        val controller = ClipController(api, saver, scope, logError = { _, e -> logged += e })
        controller.clipLive("somechannel")
        await { controller.state.value is ClipUiState.Failed }
        assertEquals("Clip failed: Unexpected", (controller.state.value as ClipUiState.Failed).message)
        assertEquals(1, logged.size)
    }

    @Test fun saverIOExceptionBecomesFailedWithServerCopyMessage() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.DONE))
        saver.failure = IOException("Storage full")
        val controller = ClipController(api, saver, scope)
        controller.clipLive("somechannel")
        await { controller.state.value is ClipUiState.Failed }
        assertTrue((controller.state.value as ClipUiState.Failed).message.startsWith("Clip is on the server"))
    }

    @Test fun secondCallWhileBusyIsIgnored() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.RUNNING))
        api.jobResult = ClipResult.Ok(job(ClipStatus.RUNNING))
        val controller = ClipController(api, saver, scope)
        controller.clipLive("somechannel")
        await { api.jobCalls > 0 }
        controller.clipLive("another")
        assertEquals(1, api.startCalls)
    }

    @Test fun trimReturnsFalseWhileBusyAndCallsApiWithRangeWhenAvailable() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.RUNNING))
        api.jobResult = ClipResult.Ok(job(ClipStatus.RUNNING))
        val controller = ClipController(api, saver, scope)
        controller.clipLive("somechannel")
        await { api.jobCalls > 0 }
        assertFalse(controller.trim(job(ClipStatus.DONE), 1.25, 4.5))

        scope.cancel()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        api = FakeClipApi().apply { startResult = ClipResult.Ok(job(ClipStatus.DONE)) }
        val trimController = ClipController(api, saver, scope)
        assertTrue(trimController.trim(job(ClipStatus.DONE), 1.25, 4.5))
        await { trimController.state.value is ClipUiState.Saved }
        assertEquals(listOf("streamer", "clip.mp4", 1.25, 4.5), api.trimArguments)
    }

    @Test fun dismissReturnsToIdleWhenNotBusy() = runBlocking {
        api.startResult = ClipResult.Forbidden
        val controller = ClipController(api, saver, scope)
        controller.clipLive("somechannel")
        await { controller.state.value is ClipUiState.Failed }
        controller.dismiss()
        assertEquals(ClipUiState.Idle, controller.state.value)
    }

    @Test fun loggedOutAndForbiddenStartResultsBecomeFailed() = runBlocking {
        for ((result, expected) in listOf(
            ClipResult.LoggedOut to "Signed out, please sign in again",
            ClipResult.Forbidden to "Clips are for admins only",
        )) {
            api.startResult = result
            val controller = ClipController(api, saver, scope)
            controller.clipLive("somechannel")
            await { controller.state.value is ClipUiState.Failed }
            assertEquals(expected, (controller.state.value as ClipUiState.Failed).message)
        }
    }

    private suspend fun await(timeoutMs: Long = 3_000, condition: () -> Boolean) = withTimeout(timeoutMs) {
        while (!condition()) delay(1)
    }

    private fun job(status: ClipStatus, message: String = "") = ClipJob(
        id = "job-1", status = status, message = message, streamer = "streamer",
        clipFilename = "clip.mp4", mediaUrl = "/clip/media/a/b.mp4", durationSec = 10.0,
    )

    private class FakeClipApi : ClipApi {
        var startResult: ClipResult = ClipResult.Failed("not set")
        var jobResult: ClipResult = ClipResult.Failed("not set")
        var startCalls = 0
        var jobCalls = 0
        var jobResults = ArrayDeque<ClipResult>()
        var startException: RuntimeException? = null
        var trimArguments: List<Any>? = null
        override suspend fun startClip(channel: String, vodFilename: String?, positionSec: Double?): ClipResult {
            startCalls++
            startException?.let { throw it }
            return startResult
        }
        override suspend fun trimClip(streamer: String, clipFilename: String, startSec: Double, endSec: Double): ClipResult {
            trimArguments = listOf(streamer, clipFilename, startSec, endSec)
            return ClipResult.Ok(ClipJob("trim", ClipStatus.DONE, "", streamer, clipFilename, "/clip/media/a/b.mp4", 3.25))
        }
        override suspend fun clipJob(jobId: String): ClipResult {
            jobCalls++
            return if (jobResults.isEmpty()) jobResult else jobResults.removeFirst()
        }
        override suspend fun downloadClip(mediaUrl: String, sink: java.io.OutputStream): Long {
            val bytes = byteArrayOf(1)
            sink.write(bytes)
            return bytes.size.toLong()
        }
    }

    @Test fun resetAfterSignOutStopsRunningClipAndRemovesMessage() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.DONE))
        val saveGate = CompletableDeferred<Unit>()
        saver.gate = saveGate
        val controller = ClipController(api, saver, scope)
        controller.clipLive("demo_channel")
        await { controller.state.value is ClipUiState.Working }

        controller.reset()
        saveGate.complete(Unit)
        assertEquals(ClipUiState.Idle, controller.state.value)
        assertFalse(controller.busy)

        controller.clipLive("demo_channel")
        await { controller.state.value is ClipUiState.Saved }
        controller.reset()
        assertEquals(ClipUiState.Idle, controller.state.value)
    }

    /** Cancelling does not stop blocking code; its late result belongs to the old account. */
    @Test fun lateResultAfterResetIsIgnored() = runBlocking {
        api.startResult = ClipResult.Ok(job(ClipStatus.DONE))
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val done = java.util.concurrent.CountDownLatch(1)
        val blocking = ClipSaver { _, _ ->
            entered.countDown()
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            done.countDown()
            throw IOException("connection closed")
        }
        val controller = ClipController(api, blocking, CoroutineScope(kotlinx.coroutines.Job() + Dispatchers.IO))
        controller.clipLive("demo_channel")
        assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        controller.reset()
        release.countDown()
        assertTrue(done.await(5, java.util.concurrent.TimeUnit.SECONDS))
        kotlinx.coroutines.delay(200)
        assertEquals(ClipUiState.Idle, controller.state.value)
    }

    private class FakeClipSaver : ClipSaver {
        var failure: IOException? = null
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun save(job: ClipJob, write: suspend (java.io.OutputStream) -> Unit): String {
            gate?.await()
            failure?.let { throw it }
            write(ByteArrayOutputStream())
            return "content://gallery/clip"
        }
    }
}
