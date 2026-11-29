package com.glooboo.umessage.diag

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Batch G: which inbox SMS rows the receipt audit counts, without touching the store or the log. */
class DiagReceiptAuditTest {

    private val now = 1_800_000_000_000L
    private val since = now - DiagReceiptAudit.WINDOW_MS
    private val until = now - DiagReceiptAudit.GRACE_MS

    @Test
    fun aRecentRowWithNoReceiptIsAGap() {
        val rows = listOf(DiagSmsRow(id = 7, date = now - 600_000), DiagSmsRow(id = 8, date = now - 900_000))

        val gaps = DiagReceiptAudit.gaps(rows, savedIds = setOf(8), since = since, until = until)

        assertThat(gaps).containsExactly(DiagSmsRow(id = 7, date = now - 600_000))
    }

    @Test
    fun rowsBeforeTheBoundaryOrInTheGracePeriodAreNotGaps() {
        val rows = listOf(
            DiagSmsRow(id = 1, date = now - DiagReceiptAudit.WINDOW_MS - 1),
            DiagSmsRow(id = 2, date = now - 30_000),
        )

        val gaps = DiagReceiptAudit.gaps(rows, savedIds = emptySet(), since = since, until = until)

        assertThat(gaps).isEmpty()
    }

    @Test
    fun aRowOlderThanTheAuditBoundaryIsNotAGap() {
        // A restore, an import or a migration moved the boundary to after these rows.
        val boundary = now - 600_000
        val rows = listOf(DiagSmsRow(id = 3, date = now - 900_000), DiagSmsRow(id = 4, date = now - 300_000))

        val gaps = DiagReceiptAudit.gaps(rows, savedIds = emptySet(), since = boundary, until = until)

        assertThat(gaps).containsExactly(DiagSmsRow(id = 4, date = now - 300_000))
    }
}
