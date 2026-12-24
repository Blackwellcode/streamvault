package io.github.blackwellcode.streamvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class ChatTextPartsTest {
    @Test fun plainAndEmptyText() {
        assertEquals(listOf(ChatTextPart.Plain("hello")), chatTextParts("hello"))
        assertEquals(emptyList<ChatTextPart>(), chatTextParts(""))
    }

    @Test fun recognizesMentionsOnlyAtBoundaries() {
        assertEquals(listOf(ChatTextPart.Plain("hi "), ChatTextPart.Mention("@Bob", "Bob"), ChatTextPart.Plain(", come")), chatTextParts("hi @Bob, come"))
        for (text in listOf("a@bob.de", "@", "@x")) assertEquals(listOf(ChatTextPart.Plain(text)), chatTextParts(text))
    }

    @Test fun recognizesLinksAndTrimsSentencePunctuation() {
        assertEquals(listOf(ChatTextPart.Plain("see "), ChatTextPart.Link("https://example.org/a"), ChatTextPart.Plain(".")), chatTextParts("see https://example.org/a."))
        assertTrueLink("www.example.org")
        assertEquals(listOf(ChatTextPart.Plain("("), ChatTextPart.Link("https://example.org"), ChatTextPart.Plain(")")), chatTextParts("(https://example.org)"))
        assertEquals(listOf(ChatTextPart.Link("https://example.org/a_(b)")), chatTextParts("https://example.org/a_(b)"))
        assertEquals(2, chatTextParts("https://a.example www.b.example").count { it is ChatTextPart.Link })
    }

    @Test fun partsAlwaysReconstructOriginalText() {
        listOf("", "plain", "hi @Bob, come", "a@bob.de", "https://example.org/a.", "😀 Olá @José", "日本語 (www.example.org)").forEach { text ->
            assertEquals(text, chatTextParts(text).joinToString("") { it.text })
        }
    }

    @Test fun onlySafeWebLinksAreAccepted() {
        listOf("http://example.org", "https://example.org", "www.example.org").forEach { assertNotNull(chatLinkUri(it)) }
        listOf("javascript:alert(1)", "file:///tmp/a", "ftp://example.org", "https://twitch.tv@foreign.de", "https://a|b").forEach { assertNull(chatLinkUri(it)) }
    }

    @Test fun acceptsValidTwitchLogins() {
        assertEquals("https://www.twitch.tv/bob_1", twitchProfileUri("Bob_1").toString())
        listOf("a b", "日本", "", "a/b").forEach { assertNull(twitchProfileUri(it)) }
    }

    private fun assertTrueLink(text: String) = assertEquals(listOf(ChatTextPart.Link(text)), chatTextParts(text))

    @Test fun recognizesBareDomainsWithKnownEnding() {
        for (text in listOf("twitch.tv/alice", "clips.twitch.tv/Abc-1", "youtube.com/watch?v=1", "example.com:8080/x", "Example.AT")) assertTrueLink(text)
        assertEquals("https://twitch.tv/alice", chatLinkUri("twitch.tv/alice").toString())
        for (text in listOf("Hello.How", "ok.thanks", "a@bob.de", "max.sample@gmx.de", "1.5", "picture.png", "foo.de.vu", "www.")) {
            assertEquals(text, listOf(ChatTextPart.Plain(text)), chatTextParts(text))
        }
    }

    @Test fun unusualCharactersInTheAddressAreEncoded() {
        assertEquals("https://x.de/?q=50%25", chatLinkUri("https://x.de/?q=50%").toString())
        assertEquals("https://x.de/%5Ba%5D%20", chatLinkUri("https://x.de/[a]%20").toString())
        assertEquals("https://www.x.de:8080/a", chatLinkUri("www.x.de:8080/a").toString())
        assertNull(chatLinkUri("https://twitch.tv\\@foreign.de"))
        assertEquals(listOf(ChatTextPart.Plain("„"), ChatTextPart.Link("https://x.de"), ChatTextPart.Plain("“")), chatTextParts("„https://x.de“"))
    }
}
