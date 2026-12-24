package io.github.blackwellcode.streamvault.data

/** Kind of a system line in the chat; determines the color, icon and short label of the notice card. */
enum class NoticeKind { Sub, Gift, Raid, Streak, Announcement, Other, Ban, Timeout, Deleted, Cleared }

/**
 * Moderation event from `event.type` (server: CLEARCHAT/CLEARMSG). These lines have no
 * `event.text`; the finished notice text is in `msg`. null = no moderation event.
 */
fun classifyModeration(type: String?): NoticeKind? = when (type?.trim()?.lowercase()) {
    "ban" -> NoticeKind.Ban
    "timeout" -> NoticeKind.Timeout
    "delete" -> NoticeKind.Deleted
    "clear" -> NoticeKind.Cleared
    else -> null
}

private val subKinds = setOf("sub", "resub", "primepaidupgrade", "extendsub")
private val giftKinds = setOf(
    "subgift", "anonsubgift", "submysterygift", "anonsubmysterygift",
    "giftpaidupgrade", "anongiftpaidupgrade", "standardpayforward", "communitypayforward",
)
// Word start via (?<!\p{L}) instead of \b, because \b on the JVM does not count umlauts as letters.
// (?!\p{L}) at the end only where a longer word means something else (series, primetime).
private val giftWords = Regex("""(?<!\p{L})(verschenk|geschenk|gift)""")
private val raidWords = Regex("""(?<!\p{L})raid""")
private val subWords = Regex("""(?<!\p{L})(abonn|abos?(?!\p{L})|subscrib|prime(?!\p{L}))""")
private val streakWords = Regex("""(?<!\p{L})(streak|in folge|hintereinander|consecutive|serie(?!\p{L}))""")
private val announcementWords = Regex("""(?<!\p{L})(ankündigung|announcement)""")

/**
 * Classifies a system line: first by the Twitch kind ([kind], e.g. `resub`, `raid`),
 * otherwise by keywords in the text (German and English). Check gifts before subscriptions,
 * because gift texts also contain “subscription”; subscriptions before series, because resub texts mention “streak”.
 */
fun classifyNotice(kind: String?, text: String): NoticeKind {
    when (kind?.trim()?.lowercase()) {
        in subKinds -> return NoticeKind.Sub
        in giftKinds -> return NoticeKind.Gift
        "raid" -> return NoticeKind.Raid
        "viewermilestone" -> return NoticeKind.Streak
        "announcement" -> return NoticeKind.Announcement
    }
    val t = text.lowercase()
    return when {
        giftWords.containsMatchIn(t) -> NoticeKind.Gift
        raidWords.containsMatchIn(t) -> NoticeKind.Raid
        subWords.containsMatchIn(t) -> NoticeKind.Sub
        streakWords.containsMatchIn(t) -> NoticeKind.Streak
        announcementWords.containsMatchIn(t) -> NoticeKind.Announcement
        else -> NoticeKind.Other
    }
}
