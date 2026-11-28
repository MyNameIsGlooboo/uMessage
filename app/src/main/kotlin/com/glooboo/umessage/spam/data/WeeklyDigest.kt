package com.glooboo.umessage.spam.data

import com.glooboo.umessage.helpers.MessageCategories
import com.glooboo.umessage.helpers.MessageCategory
import com.glooboo.umessage.spam.engine.OtpDetector

/**
 * I08: the numbers of the weekly summary. [held] is the main number: the week's blocked-event count, the same count
 * the Spam tab shows (the text-only [computeTexts] fills it with the texts it counts). [important] is how many of the
 * week's Spam texts still in the cache look like a verification code or a bank alert, the kinds of text a person would
 * not want to miss, and never more than [held]. Counts only: the summary never carries a message text or a number.
 * Pure JVM.
 */
data class WeeklyDigest(val held: Int, val important: Int) {

    companion object {
        const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

        /** H-15: how much earlier than its chat's spam_since a text may be dated and still count (an MMS download). */
        const val ARRIVAL_GRACE_MS = 10L * 60 * 1000
        private const val SECOND_MS = 1000L

        /**
         * Provider truth (section 5): the digest of the received [texts] of the chats in Spam, as of [nowMillis]. Only
         * texts of the last week count, and of those only the ones that arrived while their chat was in Spam
         * ([SpamText.since]); the wording stays as it is for now (U18). H-15: a stored text is dated in whole seconds
         * and an MMS by its own date, before its download put the chat in Spam, so the comparison is in seconds and
         * allows [ARRIVAL_GRACE_MS]: the text that put its chat in Spam counts.
         */
        fun computeTexts(texts: List<SpamText>, nowMillis: Long): WeeklyDigest {
            val recent = recentTexts(texts, nowMillis)
            return WeeklyDigest(held = recent.size, important = recent.count(::looksImportant))
        }

        /**
         * The digest of the week's [held] events, with [important] still taken from the [texts] as [computeTexts]
         * does, but never above [held]. The event count keeps texts the user deleted or marked Not spam, so [held] can
         * be larger than what the cache still holds; a text that is gone simply adds nothing to [important].
         */
        fun computeTexts(texts: List<SpamText>, nowMillis: Long, held: Int): WeeklyDigest {
            val important = recentTexts(texts, nowMillis).count(::looksImportant)
            return WeeklyDigest(held = held, important = important.coerceAtMost(held))
        }

        /** The texts of the last week that arrived while their chat was in Spam, with the H-15 grace. */
        private fun recentTexts(texts: List<SpamText>, nowMillis: Long): List<SpamText> = texts.filter {
            it.receivedAt >= nowMillis - WEEK_MS && it.receivedAt <= nowMillis &&
                it.receivedAt / SECOND_MS >= (it.since - ARRIVAL_GRACE_MS) / SECOND_MS
        }

        /** Codes (also with a link) and bank alerts without a link: phishing copies the latter (see Blocked tab). */
        private fun looksImportant(text: SpamText): Boolean =
            OtpDetector.looksLikeOtp(text.body) ||
                (
                    !OtpDetector.containsUrl(text.body) &&
                        MessageCategories.classify(text.address, text.body, isContact = false) ==
                        MessageCategory.Transactions
                    )
    }

    /**
     * One received text the digest counts: who sent it, its text and when it arrived (milliseconds). [since] is when
     * its chat entered Spam; a text from before does not count. Held only while the digest is counted.
     */
    data class SpamText(val address: String, val body: String, val receivedAt: Long, val since: Long = 0L)
}
