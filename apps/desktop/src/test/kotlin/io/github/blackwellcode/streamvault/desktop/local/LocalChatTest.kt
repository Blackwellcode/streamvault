package io.github.blackwellcode.streamvault.desktop.local

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalChatTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun toleratesBomSkipsBrokenAndMissingRelDeduplicatesAndSorts() {
        val file = temp.newFile()
        file.writeText("\uFEFF{\"rel\":2,\"user\":\"b\",\"msg\":\"later\"}\n{bad}\n{\"user\":\"x\",\"msg\":\"missing rel\"}\n{\"rel\":1,\"user\":\"a\",\"msg\":\"first\"}\n{\"rel\":1,\"user\":\"a\",\"msg\":\"first\"}\n")
        val messages = LocalChat.load(file)
        assertEquals(2, messages.size)
        assertEquals(listOf(1.0, 2.0), messages.map { it.relSec })
    }

    @Test fun missingFileReturnsEmpty() { assertTrue(LocalChat.load(File(temp.root, "missing.jsonl")).isEmpty()) }
}
