package com.glooboo.umessage.diag

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.lang.reflect.Modifier
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Batch A: the event/value types, the grammar, the store, the facade, the crash handler, tags and masking. */
class DiagCoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val now = 1_800_000_000_000L

    private fun tempDir(): File = folder.newFolder()

    private fun validLine(time: Long = now): String =
        DiagFormatter.render(time, DiagEvent.ProcessEvent(DiagProcessPhase.START, 1))

    private val subclassPattern = Regex(""":\s*DiagEvent\s*\(\s*\)""")

    @Test
    fun everyDiscoveredEventRendersEveryFieldAndHasNoExternalSubclass() {
        val eventClasses = DiagEvent::class.java.declaredClasses
            .filter { DiagEvent::class.java.isAssignableFrom(it) }
        assertThat(eventClasses.toList()).isNotEmpty()
        for (type in eventClasses) {
            val constructors = type.declaredConstructors.filter { !it.isSynthetic }
            assertThat(constructors.toList()).isNotEmpty()
            for (constructor in constructors) {
                for (parameter in constructor.parameterTypes) {
                    assertThat(allowed(parameter)).isTrue()
                }
            }
            val constructor = constructors.maxByOrNull { it.parameterCount }!!
            constructor.isAccessible = true
            val args = constructor.parameterTypes.map { sample(it) }.toTypedArray()
            val event = constructor.newInstance(*args) as DiagEvent
            val line = DiagFormatter.render(now, event)
            val fields = type.declaredFields
                .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
            assertThat(fields.toList()).isNotEmpty()
            for (field in fields) {
                field.isAccessible = true
                assertThat(field.get(event)).isNotNull()
                assertThat(line).contains(" ${field.name}=")
            }
        }

        val valueClasses = DiagValue::class.java.declaredClasses
            .filter { DiagValue::class.java.isAssignableFrom(it) }
        assertThat(valueClasses.toList()).isNotEmpty()
        for (type in valueClasses) {
            for (constructor in type.declaredConstructors.filter { !it.isSynthetic }) {
                for (parameter in constructor.parameterTypes) {
                    assertThat(allowed(parameter)).isTrue()
                }
            }
        }

        val roots = listOf(
            File("src/main/kotlin"),
            File("app/src/main/kotlin"),
            File(System.getProperty("user.dir"), "app/src/main/kotlin"),
            File(System.getProperty("user.dir"), "src/main/kotlin"),
            File("..", "app/src/main/kotlin"),
        )
        val root = roots.firstOrNull { it.isDirectory }
        assertThat(root).isNotNull()
        val external = root!!.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "DiagEvent.kt" }
            .filter { file -> file.readLines().any { subclassPattern.containsMatchIn(it) } }
            .toList()
        assertThat(external).isEmpty()
    }

    private fun sample(type: Class<*>): Any = when {
        type == Int::class.javaPrimitiveType || type == java.lang.Integer::class.java -> 3
        type == Long::class.javaPrimitiveType || type == java.lang.Long::class.java -> 4L
        type == Boolean::class.javaPrimitiveType || type == java.lang.Boolean::class.java -> true
        type.isEnum -> type.enumConstants?.first() ?: error("Enum without constants: $type")
        SenderTag::class.java.isAssignableFrom(type) -> SenderTag(5)
        Class::class.java.isAssignableFrom(type) -> IllegalStateException::class.java
        else -> error("Unsupported event field type: $type")
    }

    private fun allowed(type: Class<*>): Boolean = when {
        type == Int::class.javaPrimitiveType -> true
        type == java.lang.Integer::class.java -> true
        type == Long::class.javaPrimitiveType -> true
        type == java.lang.Long::class.java -> true
        type == Boolean::class.javaPrimitiveType -> true
        type == java.lang.Boolean::class.java -> true
        type.isEnum -> true
        java.lang.Enum::class.java.isAssignableFrom(type) -> true
        SenderTag::class.java.isAssignableFrom(type) -> true
        Class::class.java.isAssignableFrom(type) -> true
        else -> false
    }

    @Test
    fun anExceptionMessageAndCauseNeverReachTheLine() {
        val canary = "482913"
        val cause = IllegalStateException("cause $canary")
        val error = RuntimeException("message $canary", cause)

        val line = DiagFormatter.render(now, DiagEvent.CrashEvent(now), error)

        assertThat(line).doesNotContain(canary)
        assertThat(line).contains("error=java.lang.RuntimeException")
        assertThat(line).contains("cause1=java.lang.IllegalStateException")
        assertThat(line).contains("frame0=")
        assertThat(DiagFormatter.isValid(line)).isTrue()

        val deepCause = IllegalStateException("deep cause")
        deepCause.stackTrace = Array(40) { StackTraceElement("pkg.C", "cause$it", null, it) }
        val deep = RuntimeException("deep", deepCause)
        deep.stackTrace = Array(40) { StackTraceElement("pkg.C", "top$it", null, it) }
        val deepLine = DiagFormatter.render(now, DiagEvent.CrashEvent(now), deep)
        assertThat(deepLine).contains("cause1=")
        assertThat(deepLine).contains("frame29=")
        assertThat(deepLine).doesNotContain("frame30=")

        val single = RuntimeException("single")
        single.stackTrace = Array(40) { StackTraceElement("pkg.C", "only$it", null, it) }
        val singleLine = DiagFormatter.render(now, DiagEvent.CrashEvent(now), single)
        assertThat(singleLine).contains("frame29=")
        assertThat(singleLine).doesNotContain("frame30=")
    }

    @Test
    fun aForgedOrDamagedStoredLineIsDropped() {
        val store = DiagStore(tempDir()) { now }
        val good = validLine()
        store.append(good)
        store.append("forged line without grammar")
        store.append("$now BAD no-equals")
        store.append("$now PROCESS phase=START extra=bad value")

        assertThat(store.read()).containsExactly(good)
    }

    @Test
    fun rotationKeepsTheTotalWithinOneMegabyte() {
        val dir = tempDir()
        val store = DiagStore(dir) { now }
        val pad = "a".repeat(700)
        repeat(2_000) { index ->
            store.append("$now TEST n=$index pad=$pad")
        }

        val total = dir.listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() }

        assertThat(total).isAtMost(1_048_576L)
        assertThat(store.read()).isNotEmpty()
    }

    @Test
    fun linesOlderThanSevenDaysArePrunedAndNotRead() {
        val dir = tempDir()
        val store = DiagStore(dir) { now }
        val old = now - 8L * 24 * 60 * 60 * 1000
        val fresh = now - 60 * 60 * 1000
        store.append(validLine(old))
        store.append(validLine(fresh))
        val temp0 = File(dir, "diag-0.log.tmp").apply { writeText("x") }
        val temp1 = File(dir, "diag-1.log.tmp").apply { writeText("x") }

        assertThat(store.read()).hasSize(1)
        store.prune()

        val lines = store.read()
        assertThat(lines).hasSize(1)
        assertThat(DiagFormatter.timeOf(lines.single())).isEqualTo(fresh)
        assertThat(temp0.exists()).isFalse()
        assertThat(temp1.exists()).isFalse()
    }

    @Test
    fun concurrentWritersLeaveEveryLineWhole() {
        val store = DiagStore(tempDir()) { now }
        val threads = (0 until 8).map { writer ->
            Thread {
                repeat(100) { index ->
                    store.append("$now TEST t=$writer n=$index")
                }
            }.apply { start() }
        }
        threads.forEach { it.join() }

        val lines = store.read()
        assertThat(lines).hasSize(800)
        assertThat(lines.all { DiagFormatter.isValid(it) }).isTrue()
        assertThat(lines.toSet()).hasSize(800)
    }

    @Test
    fun anUnwritableDirectoryDoesNotThrow() {
        val notADirectory = folder.newFile("not-a-directory")
        val store = DiagStore(notADirectory) { now }

        store.append(validLine())
        store.prune()
        assertThat(store.clear()).isTrue()

        assertThat(store.read()).isEmpty()
    }

    @Test
    fun offRecordsNothingAndClearEmptiesLogAttachmentAndTags() {
        var clockNow = now
        val dir = tempDir()
        val off = File(dir, "off")
        val attachmentFile = File(dir, "attachment.txt")
        Diag.installForTest(dir) { clockNow }
        assertThat(Diag.setEnabled(false)).isTrue()
        assertThat(off.isFile).isTrue()
        assertThat(Diag.auditSince()).isEqualTo(clockNow)
        Diag.log(DiagEvent.ProcessEvent(DiagProcessPhase.START, 1))
        assertThat(Diag.report()).isEmpty()

        assertThat(Diag.setEnabled(true)).isTrue()
        assertThat(off.exists()).isFalse()
        assertThat(Diag.isEnabled()).isTrue()
        Diag.log(DiagEvent.ProcessEvent(DiagProcessPhase.START, 1))
        Diag.log(
            DiagEvent.SmsReceivedEvent(
                parts = 1,
                subscriptionId = 1,
                sender = null,
                smscTimeUsable = true,
                arrivalMinusSmscMs = 0,
                queuedId = 1,
                save = DiagSaveOutcome.SAVED,
                savedRowId = 101,
                durationMs = 1,
                retried = false,
                lost = false,
            ),
        )
        Diag.log(
            DiagEvent.SmsPendingEvent(
                stage = DiagPendingStage.REPLAYED,
                queuedId = 2,
                ageMs = 1,
                subscriptionId = 1,
                sender = null,
                savedRowId = 202,
                save = DiagSaveOutcome.SAVED,
            ),
        )
        Diag.log(
            DiagEvent.SmsPendingEvent(
                stage = DiagPendingStage.REPLAYED,
                queuedId = 3,
                ageMs = 1,
                subscriptionId = 1,
                sender = null,
                savedRowId = -1,
                save = DiagSaveOutcome.SAVED,
            ),
        )
        assertThat(Diag.savedRowIds()).containsExactly(101L, 202L)
        assertThat(Diag.oldestRetainedLineTime()).isEqualTo(clockNow)
        assertThat(DiagAttachment.add("attached")).isTrue()
        assertThat(Diag.report()).isNotEmpty()
        val tagBefore = Diag.tag("+15550001234")
        assertThat(tagBefore).isNotNull()
        val temp0 = File(dir, "diag-0.log.tmp").apply { writeText("x") }
        val temp1 = File(dir, "diag-1.log.tmp").apply { writeText("x") }

        assertThat(Diag.clear()).isTrue()

        assertThat(temp0.exists()).isFalse()
        assertThat(temp1.exists()).isFalse()
        assertThat(attachmentFile.exists()).isFalse()
        assertThat(Diag.report()).isEmpty()
        assertThat(Diag.savedRowIds()).isEmpty()
        assertThat(Diag.oldestRetainedLineTime()).isNull()
        assertThat(Diag.auditSince()).isEqualTo(clockNow)
        assertThat(DiagAttachment.get()).isNull()
        assertThat(Diag.tag("+15550001234")).isNotEqualTo(tagBefore)
    }

    @Test
    fun theCrashHandlerAlwaysCallsThePreviousOneAndWrapsOnce() {
        DiagCrashHandler.resetForTest()
        var installed: Thread.UncaughtExceptionHandler? = null
        var installs = 0
        val getter = { installed }
        val setter: (Thread.UncaughtExceptionHandler) -> Unit = { handler ->
            installs++
            installed = handler
        }

        assertThat(DiagCrashHandler.install(getter, setter) {}).isTrue()
        assertThat(DiagCrashHandler.install(getter, setter) {}).isFalse()
        assertThat(installs).isEqualTo(1)

        var previousCalled = false
        val wrapper = DiagCrashHandler.wrap(
            previous = Thread.UncaughtExceptionHandler { _, _ -> previousCalled = true },
            write = { throw IllegalStateException("write failed") },
        )
        wrapper.uncaughtException(Thread.currentThread(), RuntimeException("boom"))

        assertThat(previousCalled).isTrue()
    }

    @Test
    fun aRepeatedExitRecordIsWrittenOnceAndTheAuditBoundaryPersists() {
        val file = folder.newFile("exit.watermark")
        val watermark = DiagExitWatermark(file)
        val first = DiagExitRecord(1_000L, DiagExitReason.CRASH, 1, 100)

        assertThat(watermark.newSince(listOf(first))).containsExactly(first)
        assertThat(watermark.newSince(listOf(first))).isEmpty()
        assertThat(DiagExitWatermark(file).newSince(listOf(first))).isEmpty()

        val second = first.copy(at = 2_000L, reason = DiagExitReason.ANR)
        assertThat(watermark.newSince(listOf(first, second))).containsExactly(second)

        val auditFile = folder.newFile("audit.watermark")
        val audit = DiagAuditWatermark(auditFile)
        assertThat(audit.get()).isEqualTo(0L)
        assertThat(audit.set(1_234L)).isTrue()
        assertThat(DiagAuditWatermark(auditFile).get()).isEqualTo(1_234L)

        Diag.installForTest(tempDir()) { 5_000L }
        Diag.markAuditBoundary(9_000L)
        assertThat(Diag.auditSince()).isEqualTo(9_000L)
    }

    @Test
    fun maskingCoversEveryDigitScriptIncludingSupplementaryDigits() {
        val supplementary = String(Character.toChars(0x1D7CE))
        val input = "12 ۳۴ ١٢ １２ 𝟘𝟙 $supplementary"
        val masked = DiagAttachment.mask(input)

        assertThat(masked).isEqualTo("## ## ## ## ## #")
        assertThat(DiagAttachment.mask(supplementary)).isEqualTo("#")
        assertThat(DiagAttachment.mask("+15550001234")).isEqualTo("+###########")
    }

    @Test
    fun aTagIsStableAndDiffersAcrossKeys() {
        val keyOne = ByteArray(32) { 1 }
        val keyTwo = ByteArray(32) { 2 }

        val first = DiagSenderTags.tagFor("+15550001234", keyOne)
        val again = DiagSenderTags.tagFor("+1 555 000 1234", keyOne)
        val persian = DiagSenderTags.tagFor("+۱۵۵۵۰۰۰۱۲۳۴", keyOne)
        val unknownRegion = DiagSenderTags.tagFor("+15550001234", keyOne, region = "")
        val knownRegion = DiagSenderTags.tagFor("+15550001234", keyOne, region = "US")
        val other = DiagSenderTags.tagFor("+15550001234", keyTwo)

        assertThat(first).isEqualTo(again)
        assertThat(first).isEqualTo(persian)
        assertThat(first).isEqualTo(unknownRegion)
        assertThat(unknownRegion).isEqualTo(knownRegion)
        assertThat(first).isNotEqualTo(other)
        assertThat(first.hex()).matches("[0-9a-f]{6}")
        assertThat(first.value).isAtLeast(0)
        assertThat(first.value).isAtMost(0xFFFFFF)
    }

    @Test
    fun anAttachmentExpiresAtStartupWithoutReport() {
        var clockNow = now
        val dir = tempDir()
        Diag.installForTest(dir) { clockNow }
        val pairAtTheLimit = "x".repeat(9_999) + String(Character.toChars(0x1F600)) + "y"
        assertThat(DiagAttachment.limitLength(pairAtTheLimit)).isEqualTo("x".repeat(9_999))
        assertThat(DiagAttachment.add("x".repeat(10_001))).isTrue()
        assertThat(DiagAttachment.get()?.length).isEqualTo(10_000)
        assertThat(DiagAttachment.add("a message")).isTrue()
        val file = File(dir, "attachment.txt")
        assertThat(file.isFile).isTrue()

        clockNow += 8L * 24 * 60 * 60 * 1000
        Diag.startupMaintenance()

        assertThat(file.exists()).isFalse()
    }

    @Test
    fun timedReturnsTheValueAndRethrowsTheSameException() {
        Diag.installForTest(tempDir()) { now }
        assertThat(Diag.timed(SlowOp.SEND, thresholdMs = 1_000L) { 7 }).isEqualTo(7)

        val boom = IllegalStateException("boom")
        val thrown = runCatching {
            Diag.timed(SlowOp.SEND, thresholdMs = 0L) { throw boom }
        }.exceptionOrNull()

        assertThat(thrown).isSameInstanceAs(boom)
        assertThat(Diag.report()).contains("SLOW_OP")
    }

    @Test
    fun mainThreadLogGoesThroughTheExecutor() {
        val dir = tempDir()
        val executor = RecordingExecutor()
        Diag.install(dir, { now }, main = Thread.currentThread(), writer = executor)

        Diag.log(DiagEvent.ProcessEvent(DiagProcessPhase.START, 1))

        assertThat(Diag.report()).isEmpty()
        assertThat(executor.tasks).hasSize(1)
        executor.tasks.single().run()
        assertThat(Diag.report()).contains("PROCESS")
    }

    private class RecordingExecutor : AbstractExecutorService() {
        val tasks = mutableListOf<Runnable>()

        override fun execute(command: Runnable) {
            tasks += command
        }

        override fun shutdown() = Unit

        override fun shutdownNow(): MutableList<Runnable> = mutableListOf()

        override fun isShutdown(): Boolean = false

        override fun isTerminated(): Boolean = false

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
    }
}
