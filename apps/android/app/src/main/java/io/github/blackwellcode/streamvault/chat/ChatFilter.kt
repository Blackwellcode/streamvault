package io.github.blackwellcode.streamvault.chat

import android.content.SharedPreferences
import androidx.compose.runtime.compositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import io.github.blackwellcode.streamvault.data.ChatMessage

/**
 * Chat filter for replay and live chat: messages containing [highlightWords] (whole words, case-insensitive)
 * are highlighted; messages from [hiddenUsers], and known bots when [hideBots] is true, are hidden.
 * System lines (subscriptions, raids, …) always remain visible.
 */
data class ChatFilter(
    val highlightWords: List<String> = emptyList(),
    val hiddenUsers: Set<String> = emptySet(),
    val hideBots: Boolean = false,
    val hideCommands: Boolean = false,
) {
    private val highlightRegex: Regex? = highlightWords
        .filter { it.isNotBlank() }
        .takeIf { it.isNotEmpty() }
        ?.joinToString("|", prefix = "(?<![\\p{L}\\p{N}_])(?:", postfix = ")(?![\\p{L}\\p{N}_])") { Regex.escape(it) }
        ?.let { Regex(it, RegexOption.IGNORE_CASE) }

    private val hidesAnything: Boolean get() = hideBots || hiddenUsers.isNotEmpty() || hideCommands

    fun hides(message: ChatMessage): Boolean = !message.isNotice &&
        (hidesUser(message.user) || (hideCommands && isCommand(message.text)))

    /** Same hiding rule for compact search and index lines. */
    fun hidesLine(user: String, text: String, isNotice: Boolean): Boolean =
        !isNotice && (hidesUser(user) || (hideCommands && isCommand(text)))

    /** Whether to hide messages from this user (including search hits that lack a system line flag). */
    fun hidesUser(user: String): Boolean {
        val name = user.lowercase()
        return name in hiddenUsers || (hideBots && name in KNOWN_BOTS)
    }

    fun highlights(message: ChatMessage): Boolean =
        !message.isNotice && highlightRegex?.containsMatchIn(message.text) == true

    /** [messages] without hidden messages; unchanged if nothing is hidden. */
    fun apply(messages: List<ChatMessage>): List<ChatMessage> =
        if (hidesAnything) messages.filterNot(::hides) else messages

    companion object {
        /** Common Twitch bots (lowercase logins). */
        val KNOWN_BOTS: Set<String> = setOf(
            "nightbot", "streamelements", "streamlabs", "moobot", "fossabot", "wizebot", "sery_bot",
            "soundalerts", "kofistreambot", "botrixoficial", "pokemoncommunitygame", "commanderroot",
            "streamstickers", "blerp", "own3d", "tangiabot", "frostytoolsdotcom", "lumiastream",
        )

        private val COMMAND = Regex("^\\s*![\\p{L}\\p{N}_]")

        /** Twitch command followed immediately by a name; leading whitespace is ignored. */
        fun isCommand(text: String): Boolean = COMMAND.containsMatchIn(text)

        /** Parses input “a, b\nc” into a trimmed, deduplicated lowercase list. */
        fun parseList(raw: String?): List<String> =
            raw.orEmpty().split(',', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
    }
}

/** Saved chat filters (SharedPreferences `chat_filter`); [state] keeps Settings and chats in sync. */
class ChatFilterPrefs(private val prefs: SharedPreferences) {
    private val _state = MutableStateFlow(
        ChatFilter(
            highlightWords = ChatFilter.parseList(prefs.getString(KEY_HIGHLIGHT, null)),
            hiddenUsers = ChatFilter.parseList(prefs.getString(KEY_HIDDEN, null)).toSet(),
            hideBots = prefs.getBoolean(KEY_BOTS, false),
            hideCommands = prefs.getBoolean(KEY_COMMANDS, false),
        ),
    )
    val state: StateFlow<ChatFilter> = _state.asStateFlow()

    fun setHighlightWords(raw: String) {
        val next = _state.updateAndGet { it.copy(highlightWords = ChatFilter.parseList(raw)) }
        prefs.edit().putString(KEY_HIGHLIGHT, next.highlightWords.joinToString(",")).apply()
    }

    fun setHiddenUsers(raw: String) {
        val next = _state.updateAndGet { it.copy(hiddenUsers = ChatFilter.parseList(raw).toSet()) }
        prefs.edit().putString(KEY_HIDDEN, next.hiddenUsers.sorted().joinToString(",")).apply()
    }

    /** Hide or unhide a single user. */
    fun setUserHidden(user: String, hidden: Boolean) {
        val name = user.trim().lowercase()
        if (name.isEmpty()) return
        val next = _state.updateAndGet { it.copy(hiddenUsers = if (hidden) it.hiddenUsers + name else it.hiddenUsers - name) }
        prefs.edit().putString(KEY_HIDDEN, next.hiddenUsers.sorted().joinToString(",")).apply()
    }

    fun setHideBots(on: Boolean) {
        _state.updateAndGet { it.copy(hideBots = on) }
        prefs.edit().putBoolean(KEY_BOTS, on).apply()
    }

    fun setHideCommands(on: Boolean) {
        _state.updateAndGet { it.copy(hideCommands = on) }
        prefs.edit().putBoolean(KEY_COMMANDS, on).apply()
    }

    private companion object {
        const val KEY_HIGHLIGHT = "highlight_words"
        const val KEY_HIDDEN = "hidden_users"
        const val KEY_BOTS = "hide_bots"
        const val KEY_COMMANDS = "hide_commands"
    }
}

/** Active chat filter for ChatPane and live chat. */
val LocalChatFilter = compositionLocalOf { ChatFilter() }
