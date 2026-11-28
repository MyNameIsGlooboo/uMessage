package com.glooboo.umessage.ui.thread

import android.content.Context
import android.provider.Telephony
import com.glooboo.umessage.extensions.clearExpiredScheduledMessages
import com.glooboo.umessage.extensions.config
import com.glooboo.umessage.extensions.filterNotInByKey
import com.glooboo.umessage.extensions.getMessages
import com.glooboo.umessage.extensions.getOlderThreadMessages
import com.glooboo.umessage.extensions.messagesDB
import com.glooboo.umessage.extensions.toSortedMessages
import com.glooboo.umessage.helpers.MESSAGES_LIMIT
import com.glooboo.umessage.models.Message

/** Where the thread screen reads its messages from: the app's database and the phone's SMS/MMS provider. */
interface ThreadMessageSource {
    /** The "recycle bin" setting: deleted messages wait there instead of being removed. */
    val useRecycleBin: Boolean

    /** The app's own copy of the thread, shown at once while the provider is read. */
    fun cached(threadId: Long, recycleBin: Boolean): List<Message>

    /** Deletes scheduled messages among [cached] whose time is long past. */
    fun clearExpiredScheduled(threadId: Long, cached: List<Message>)

    /** The newest page from the provider (and the app's scheduled messages, when [includeScheduled]). */
    fun newest(threadId: Long, includeScheduled: Boolean = true, limit: Int = MESSAGES_LIMIT): List<Message>

    fun recycled(threadId: Long): List<Message>
    fun scheduled(threadId: Long): List<Message>

    /** The page of messages before [cutoff] (seconds), leaving out those already [loaded]. */
    fun older(threadId: Long, cutoff: Int, loaded: List<Message>): List<Message>

    /** Whether the provider has anything before [cutoff]; null when it could not answer. */
    fun hasOlder(threadId: Long, cutoff: Int): Boolean?
}

/**
 * The thread's loaded messages and how they change: the cached copy, the provider's newest page, older pages while
 * scrolling up, the refresh after every new message, and single messages added, replaced or removed. Every change
 * goes through one [ThreadMessageList], whichever background thread makes it. Messages are told apart by
 * [Message.key] (SMS 57 and MMS 57 are different messages).
 */
class ThreadMessagesRepository(
    private val source: ThreadMessageSource,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val store = ThreadMessageList()

    val current: List<Message> get() = store.current

    /** True once paging reached the start of the thread; a refresh clears it again. */
    @Volatile
    var allFetched = false

    /** True while an older page (or a jump to a search result) is being loaded. */
    @Volatile
    var loadingOlder = false

    fun isEmpty() = current.isEmpty()

    /** Everything is scheduled: the thread exists only in the app until its first message is sent. */
    fun hasOnlyScheduled(): Boolean = current.let { it.isNotEmpty() && it.all { m -> m.isScheduled } }

    /**
     * M-UI3: which chat the list belongs to; [reset] bumps it. A background load reads it when it starts and passes
     * it on, so what it loaded is dropped once another chat replaced this one meanwhile.
     */
    val generation: Int get() = store.generation

    /** True when another chat was loaded in place since [generation] was [expected]. */
    fun isStale(expected: Int): Boolean = expected != store.generation

    /**
     * M-UI3: runs [write] (a screen field set for this chat) only while the list still belongs to [expected], atomic
     * against [reset]; returns whether it ran. See [ThreadMessageList.runIf].
     */
    fun ifCurrent(expected: Int, write: () -> Unit): Boolean = store.runIf(expected, write)

    /**
     * Empties the list for another chat. [beforeBump] clears the screen's fields of the old chat in the same lock and
     * before the new [generation] can be read (J5-4): whoever reads the new generation sees those fields cleared.
     */
    fun reset(beforeBump: () -> Unit = {}) {
        store.clear(beforeBump)
        allFetched = false
        loadingOlder = false
    }

    fun update(transform: (List<Message>) -> List<Message>): List<Message> = store.update(transform)

    /**
     * Shows the app's cached copy: expired scheduled messages are dropped. A normal chat keeps at most one page;
     * the bin view keeps every binned row.
     */
    fun loadCached(threadId: Long, recycleBin: Boolean, expected: Int = generation): List<Message> {
        var cached = runCatching { source.cached(threadId, recycleBin) }.getOrDefault(emptyList())
        source.clearExpiredScheduled(threadId, cached)
        cached = cached.filterNot { it.isExpiredScheduled(now()) }.toSortedMessages()
        if (!recycleBin && cached.size > MESSAGES_LIMIT) cached = cached.takeLast(MESSAGES_LIMIT)
        store.setIf(expected, cached)
        return cached
    }

    /** Replaces the list with the provider's newest page, without messages waiting in the recycle bin. */
    fun loadNewest(threadId: Long, expected: Int = generation): List<Message> {
        var fresh = source.newest(threadId)
        if (source.useRecycleBin) {
            val recycled = source.recycled(threadId)
            fresh = fresh.filterNotInByKey(recycled) { it.getStableId() }
        }
        return fresh.toSortedMessages().also { store.setIf(expected, it) }
    }

    /**
     * Pages in the messages before [cutoff]. An empty page marks the history as complete only when the provider
     * confirms nothing older exists, so a provider hiccup is retried on the next scroll.
     */
    fun fetchOlder(
        threadId: Long,
        cutoff: Int,
        expected: Int = generation,
        recycleBin: Boolean = false,
    ): List<Message> {
        if (recycleBin) {
            store.runIf(expected) { allFetched = true }
            return emptyList()
        }
        val older = source.older(threadId, cutoff, current)
        if (older.isEmpty()) {
            val exhausted = isHistoryExhausted(pageSize = 0, probeHasOlder = source.hasOlder(threadId, cutoff))
            // K2-2: atomic against reset, which clears the flag for the chat loaded in place.
            store.runIf(expected) { allFetched = exhausted }
            return older
        }
        store.updateIf(expected) { loaded ->
            (older.filterNotInByKey(loaded) { it.getStableId() } + loaded).toSortedMessages()
        }
        return older
    }

    /** The cutoff for the next older page: the oldest loaded message's date, or null with nothing loaded. */
    fun oldestDate(): Int? = current.toSortedMessages().firstOrNull()?.date

    /** The provider's newest [limit] messages that are not loaded yet: what a send just added. */
    fun newProviderRows(threadId: Long, limit: Int): List<Message> {
        val loaded = current.toSortedMessages()
        return source.newest(threadId, limit = limit).filterNotInByKey(loaded) { it.getStableId() }
    }

    /** The provider's newest page without scheduled messages, for [refresh]. */
    fun newestFromProvider(threadId: Long): List<Message> = source.newest(threadId, includeScheduled = false)

    /**
     * After a new message or a delivery report: merges [fresh] (the provider's newest page, without scheduled
     * messages) with the scheduled ones, keeping older history already paged in, and drops recycled messages.
     */
    fun refresh(
        threadId: Long,
        fresh: List<Message>,
        expected: Int = generation,
        recycleBin: Boolean = false,
    ): List<Message> {
        if (recycleBin) return current
        allFetched = false
        val freshIsWholeThread = fresh.size < MESSAGES_LIMIT
        val scheduled = source.scheduled(threadId).filterNot { it.isExpiredScheduled(now()) }
        val recycled = if (source.useRecycleBin) source.recycled(threadId).mapTo(HashSet()) { it.key } else emptySet()
        return store.updateIf(expected) { loaded ->
            mergeRefreshedMessages(loaded, fresh + scheduled, freshIsWholeThread)
                .filterNot { it.key in recycled }
                .toSortedMessages()
        } ?: current
    }

    /** Adds [message], or replaces the loaded one with the same key; null when [expected] is stale (M-UI3). */
    fun upsert(message: Message, expected: Int = generation): List<Message>? = store.updateIf(expected) { loaded ->
        val updated = loaded.toSortedMessages().toMutableList()
        val index = updated.indexOfFirst { it.key == message.key }
        if (index != -1) updated[index] = message else updated.add(message)
        updated.toSortedMessages()
    }

    /** Adds messages that moved into this thread (scheduled ones adopted from a temporary thread). */
    fun addAll(messages: List<Message>, expected: Int = generation) {
        store.updateIf(expected) { loaded ->
            (loaded.filterNotInByKey(messages) { it.getStableId() } + messages).toSortedMessages()
        }
    }

    fun remove(messages: Collection<Message>): List<Message> {
        val keys = messages.mapTo(HashSet()) { it.key }
        return store.update { loaded -> loaded.toSortedMessages().filterNot { it.key in keys } }
    }

    /** Marks every loaded message read; returns whether any was unread. */
    fun markAllRead(threadId: Long): Boolean {
        val hadUnread = current.any { !it.read && it.threadId == threadId }
        if (hadUnread) store.update { loaded -> loaded.map { if (it.read) it else it.copy(read = true) } }
        return hadUnread
    }
}

/** [ThreadMessageSource] on the real database and telephony provider. */
class ContextThreadMessageSource(private val context: Context) : ThreadMessageSource {
    override val useRecycleBin: Boolean get() = context.config.useRecycleBin

    override fun cached(threadId: Long, recycleBin: Boolean): List<Message> = when {
        // PF1: only the newest page is read; older messages come from the provider while scrolling. The bin has no
        // provider history, so it reads every binned row (the bin view never pages).
        recycleBin -> context.messagesDB.getThreadMessagesFromRecycleBin(threadId)
        context.config.useRecycleBin -> context.messagesDB.getNewestNonRecycledThreadMessages(threadId, MESSAGES_LIMIT)
        else -> context.messagesDB.getNewestThreadMessages(threadId, MESSAGES_LIMIT)
    }

    override fun clearExpiredScheduled(threadId: Long, cached: List<Message>) =
        context.clearExpiredScheduledMessages(threadId, cached)

    override fun newest(threadId: Long, includeScheduled: Boolean, limit: Int): List<Message> =
        context.getMessages(threadId, includeScheduledMessages = includeScheduled, limit = limit)

    override fun recycled(threadId: Long): List<Message> = context.messagesDB.getThreadMessagesFromRecycleBin(threadId)

    override fun scheduled(threadId: Long): List<Message> = context.messagesDB.getScheduledThreadMessages(threadId)

    override fun older(threadId: Long, cutoff: Int, loaded: List<Message>): List<Message> =
        context.getOlderThreadMessages(threadId, cutoff, loaded)

    /** Asks the SMS and MMS tables directly; SMS dates are in milliseconds, MMS dates in seconds. */
    override fun hasOlder(threadId: Long, cutoff: Int): Boolean? = try {
        val args = arrayOf(threadId.toString())
        val resolver = context.contentResolver
        val sms = resolver.query(
            Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms._ID),
            "${Telephony.Sms.THREAD_ID} = ? AND ${Telephony.Sms.DATE} < ${cutoff.toLong() * 1000}", args, null
        )?.use { it.count > 0 }
        val mms = resolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID),
            "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.DATE} < $cutoff", args, null
        )?.use { it.count > 0 }
        if (sms == null || mms == null) null else sms || mms
    } catch (e: Exception) {
        null
    }
}
