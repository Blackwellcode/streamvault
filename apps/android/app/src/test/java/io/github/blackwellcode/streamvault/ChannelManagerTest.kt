package io.github.blackwellcode.streamvault

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.blackwellcode.streamvault.data.ChannelServer
import io.github.blackwellcode.streamvault.data.ServerResult
import io.github.blackwellcode.streamvault.data.SourceFlags

/** Toggling recording: always displays the state reported by the server afterwards. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelManagerTest {

    private class FakeServer : ChannelServer {
        val stored = mutableMapOf<String, SourceFlags>()
        val calls = mutableListOf<String>()
        var writeResult: ServerResult<Unit> = ServerResult.Ok(Unit)
        var sourcesResult: ServerResult<Map<String, SourceFlags>>? = null
        var loseAnswer = false
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun sources() = sourcesResult ?: ServerResult.Ok(stored.toMap())
        override suspend fun addSource(login: String, record: Boolean) =
            write("add $login $record") { stored[login] = SourceFlags(record) }
        override suspend fun setRecord(login: String, on: Boolean) =
            write("record $login $on") { stored[login] = stored.getValue(login).copy(record = on) }

        private suspend fun write(call: String, change: () -> Unit): ServerResult<Unit> {
            calls += call
            gate?.await()
            val result = writeResult
            if (result is ServerResult.Ok || loseAnswer) change()
            return result
        }
    }

    private fun TestScope.manager(server: FakeServer) = ChannelManager(server, backgroundScope, logError = {})

    @Test
    fun knownChannelIsSwitchedNotAdded() = runTest {
        val server = FakeServer().apply { stored["anna"] = SourceFlags(record = false) }
        val manager = manager(server)
        manager.setRecord("anna", "Anna", true)
        runCurrent()
        assertEquals(listOf("record anna true"), server.calls)
        assertEquals(SourceFlags(true), manager.state.value.sources?.get("anna"))
        assertEquals("Anna is now being recorded.", manager.state.value.message)
        assertTrue(manager.state.value.busy.isEmpty())
    }

    @Test
    fun missingChannelIsAdded() = runTest {
        val server = FakeServer()
        val manager = manager(server)
        manager.setRecord("bert", "Bert", true)
        runCurrent()
        assertEquals(listOf("add bert true"), server.calls)
        assertEquals("Bert is now being recorded.", manager.state.value.message)
    }

    @Test
    fun alreadyInWantedStateWritesNothing() = runTest {
        val server = FakeServer().apply { stored["anna"] = SourceFlags(record = true) }
        val manager = manager(server)
        manager.setRecord("anna", "Anna", true)
        manager.setRecord("missing", "Missing", false)
        runCurrent()
        assertEquals(emptyList<String>(), server.calls)
    }

    @Test
    fun unreadableStateBlocksWriting() = runTest {
        val server = FakeServer().apply { sourcesResult = ServerResult.Failed("No connection to the server") }
        val manager = manager(server)
        manager.setRecord("anna", "Anna", true)
        runCurrent()
        assertEquals(emptyList<String>(), server.calls)
        assertEquals("Anna: Recording not toggled. No connection to the server", manager.state.value.message)
    }

    @Test
    fun forbiddenKeepsOldState() = runTest {
        val server = FakeServer().apply {
            stored["anna"] = SourceFlags(record = false)
            writeResult = ServerResult.Forbidden
        }
        val manager = manager(server)
        manager.setRecord("anna", "Anna", true)
        runCurrent()
        assertEquals(false, manager.state.value.sources?.get("anna")?.record)
        assertEquals("Anna: Recording not toggled. Only admins can do that.", manager.state.value.message)
    }

    @Test
    fun lostAnswerIsJudgedByServerState() = runTest {
        val server = FakeServer().apply {
            stored["anna"] = SourceFlags(record = false)
            writeResult = ServerResult.Failed("No connection to the server")
            loseAnswer = true
        }
        val manager = manager(server)
        manager.setRecord("anna", "Anna", true)
        runCurrent()
        assertEquals(true, manager.state.value.sources?.get("anna")?.record)
        assertEquals("Anna is now being recorded.", manager.state.value.message)
    }

    @Test
    fun secondTapWhileBusyIsIgnored() = runTest {
        val server = FakeServer().apply {
            stored["anna"] = SourceFlags(record = false)
            gate = CompletableDeferred()
        }
        val manager = manager(server)
        manager.setRecord("anna", "Anna", true)
        runCurrent()
        manager.setRecord("anna", "Anna", false)
        assertEquals(setOf("anna"), manager.state.value.busy)
        server.gate?.complete(Unit)
        runCurrent()
        assertEquals(listOf("record anna true"), server.calls)
    }

    @Test
    fun resetForgetsEverything() = runTest {
        val server = FakeServer().apply { stored["anna"] = SourceFlags(record = true) }
        val manager = manager(server)
        manager.load()
        runCurrent()
        assertEquals(1, manager.state.value.sources?.size)
        manager.reset()
        assertNull(manager.state.value.sources)
    }
}
