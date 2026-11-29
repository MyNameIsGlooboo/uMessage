@file:Suppress("MagicNumber", "TooManyFunctions")

package com.glooboo.umessage.diag

import android.content.Context
import android.os.Build
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The diagnostic log facade. It never throws: a missing directory, a locked file or a broken event drops the line and
 * returns. On the main thread the write (and the first read of the "off" marker) goes to one background executor; off
 * the main thread it appends at once. [timed] returns the block's result and rethrows its exception unchanged.
 */
object Diag {
    const val DEFAULT_SLOW_MS = 1_000L

    private const val DIR_NAME = "diagnostics"
    private const val OFF_MARKER = "off"
    private const val EXIT_WATERMARK = "exit.watermark"
    private const val AUDIT_WATERMARK = "audit.watermark"
    private const val ATTACHMENT_MARKER = "--- attached message ---"
    private const val DEVICE_MAX = 40

    private val lock = Any()

    @Volatile private var clock: () -> Long = System::currentTimeMillis
    @Volatile private var dir: File? = null
    @Volatile private var store: DiagStore? = null
    @Volatile private var mainThread: Thread? = null
    @Volatile private var executor: ExecutorService? = null
    @Volatile private var enabled = true
    @Volatile private var enabledLoaded = false
    @Volatile private var generation = 0L

    @Volatile internal var exitWatermark: DiagExitWatermark? = null
        private set

    @Volatile internal var auditWatermark: DiagAuditWatermark? = null
        private set

    /** Installs under `noBackupFilesDir/diagnostics`; the first call in `Application.onCreate`, before super. */
    fun install(context: Context) {
        runCatching {
            val directory = File(context.noBackupFilesDir, DIR_NAME)
            val writer = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "uMessageDiag").apply { isDaemon = true }
            }
            install(directory, System::currentTimeMillis, Thread.currentThread(), writer)
        }
        runCatching { DiagCrashHandler.install() }
    }

    internal fun install(
        directory: File,
        now: () -> Long = System::currentTimeMillis,
        main: Thread? = null,
        writer: ExecutorService? = null,
    ) {
        synchronized(lock) {
            runCatching { executor?.shutdown() }
            dir = directory
            clock = now
            store = DiagStore(directory, now)
            mainThread = main
            executor = writer
            DiagSenderTags.install(directory)
            DiagAttachment.install(directory, now)
            exitWatermark = DiagExitWatermark(File(directory, EXIT_WATERMARK))
            auditWatermark = DiagAuditWatermark(File(directory, AUDIT_WATERMARK))
            enabled = true
            enabledLoaded = false
            generation++
        }
    }

    fun log(event: DiagEvent, error: Throwable? = null) {
        runCatching {
            if (store == null) return@runCatching
            val callGeneration = generation
            write(DiagFormatter.render(clock(), event, error), callGeneration, sync = false)
        }
    }

    fun <T> timed(op: SlowOp, thresholdMs: Long = DEFAULT_SLOW_MS, block: () -> T): T {
        val started = System.nanoTime()
        try {
            return block()
        } finally {
            runCatching {
                val elapsed = (System.nanoTime() - started) / 1_000_000
                if (elapsed >= thresholdMs) log(DiagEvent.SlowOpEvent(op, elapsed, thresholdMs))
            }
        }
    }

    /**
     * Turns logging off or on and persists the choice. Call off the main thread: it writes the marker file. False when
     * no directory is installed or the marker could not be written.
     */
    fun setEnabled(value: Boolean): Boolean = synchronized(lock) {
        enabled = value
        enabledLoaded = true
        val directory = dir
        if (directory == null) {
            false
        } else {
            val written = runCatching {
                val marker = File(directory, OFF_MARKER)
                if (value) {
                    !marker.exists() || marker.delete()
                } else {
                    directory.mkdirs()
                    marker.writeText("off")
                    true
                }
            }.getOrDefault(false)
            if (written) runCatching { auditWatermark?.set(clock()) }
            written
        }
    }

    /**
     * Empties the log and the attachment and rotates the tag key. The exit watermark stays. Call off the main thread:
     * it deletes files. False when a part could not be done.
     */
    fun clear(): Boolean = synchronized(lock) {
        generation++
        var ok = true
        if (!runCatching { store?.clear() ?: true }.getOrDefault(false)) ok = false
        if (!runCatching { DiagAttachment.remove() }.getOrDefault(false)) ok = false
        if (!runCatching { DiagSenderTags.rotate() }.getOrDefault(false)) ok = false
        runCatching { auditWatermark?.set(clock()) }
        ok
    }

    /** Every retained line, oldest first, then the attached message in its marked section. Never throws. */
    fun report(): String = runCatching {
        val lines = store?.read().orEmpty()
        val sorted = lines.sortedBy { DiagFormatter.timeOf(it) ?: Long.MAX_VALUE }
        val attached = DiagAttachment.get()
        val body = sorted.joinToString(separator = "\n")
        when {
            attached.isNullOrEmpty() -> body
            body.isEmpty() -> ATTACHMENT_MARKER + "\n" + attached
            else -> body + "\n" + ATTACHMENT_MARKER + "\n" + attached
        }
    }.getOrDefault("")

    /** The tag of [address]. Call off the main thread; a known [region] lets a national number use its E.164 form. */
    fun tag(address: String, region: String? = null): SenderTag? =
        runCatching { DiagSenderTags.tag(address, region) }.getOrNull()

    /** The persisted receipt-audit boundary. Never throws. */
    internal fun auditSince(): Long = runCatching { auditWatermark?.get() ?: 0L }.getOrDefault(0L)

    /** The oldest line still retained, or null when the log is empty. Never throws. */
    internal fun oldestRetainedLineTime(): Long? = runCatching {
        store?.read()?.mapNotNull { DiagFormatter.timeOf(it) }?.minOrNull()
    }.getOrNull()

    /** Positive saved provider row ids of retained SMS_RECEIVED and SMS_PENDING lines. Never throws. */
    internal fun savedRowIds(): List<Long> = runCatching {
        store?.read().orEmpty().mapNotNull { DiagFormatter.savedRowId(it) }.distinct()
    }.getOrDefault(emptyList())

    /** Moves the receipt-audit boundary after a restore, import or migration. Never throws. */
    internal fun markAuditBoundary(at: Long = clock()) {
        runCatching { auditWatermark?.set(at) }
    }

    internal fun startupWork(context: Context) {
        startupMaintenance()
        runCatching { DiagSnapshot.record(context) }
        runCatching { DiagExitReasons.record(context) }
    }

    internal fun startupMaintenance() {
        runCatching { store?.prune() }
        runCatching { DiagAttachment.expire() }
    }

    /** The two Build names only, read here and sanitized; no caller passes text. */
    internal fun logDevice() {
        runCatching {
            if (store == null) return@runCatching
            val callGeneration = generation
            val line = StringBuilder(96).append(clock()).append(" DEVICE")
            appendDevice(line, "mfr", Build.MANUFACTURER)
            appendDevice(line, "model", Build.MODEL)
            write(line.toString(), callGeneration, sync = false)
        }
    }

    /** The crash handler writes before the process dies, so it cannot wait for the executor. */
    internal fun logSync(event: DiagEvent, error: Throwable? = null) {
        runCatching {
            if (store == null) return@runCatching
            val callGeneration = generation
            write(DiagFormatter.render(clock(), event, error), callGeneration, sync = true)
        }
    }

    /**
     * Whether logging is on. Call off the main thread: the first call reads the marker file.
     */
    fun isEnabled(): Boolean {
        if (enabledLoaded) return enabled
        return synchronized(lock) {
            if (!enabledLoaded) {
                val directory = dir
                enabled = !(directory != null && File(directory, OFF_MARKER).isFile)
                enabledLoaded = true
            }
            enabled
        }
    }

    /**
     * Whether logging is on, without reading the off marker on the main thread: the cached switch when it is known,
     * else [isEnabled] off the main thread and the last switch value on it. Never throws.
     */
    fun isEnabledWithoutIo(): Boolean {
        if (enabledLoaded) return enabled
        val main = mainThread
        return if (main != null && Thread.currentThread() === main) enabled else isEnabled()
    }

    private fun appendDevice(line: StringBuilder, key: String, value: String?) {
        line.append(' ').append(key).append('=').append(DiagFormatter.sanitize(value.orEmpty(), DEVICE_MAX))
    }

    private fun write(line: String, callGeneration: Long, sync: Boolean) {
        val target = store ?: return
        val onMain = mainThread != null && Thread.currentThread() === mainThread
        val writer = executor
        if (!sync && onMain && writer != null) {
            runCatching {
                writer.execute {
                    runCatching { appendIfCurrent(target, line, callGeneration) }
                }
            }
        } else {
            appendIfCurrent(target, line, callGeneration)
        }
    }

    /** Checked and appended under the same lock [clear] holds, so a Clear can never leave a line from before it. */
    private fun appendIfCurrent(target: DiagStore, line: String, callGeneration: Long) {
        synchronized(lock) {
            if (callGeneration == generation && isEnabled()) target.append(line)
        }
    }

    internal fun installForTest(directory: File, now: () -> Long = System::currentTimeMillis) =
        install(directory, now, main = null, writer = null)
}
