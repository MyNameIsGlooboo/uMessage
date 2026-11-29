package com.glooboo.umessage.databases

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.glooboo.umessage.diag.Diag
import com.glooboo.umessage.testing.offMainThread
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Batch G: the database's on-disk schema version reaches the log, read off the main thread. */
@RunWith(AndroidJUnit4::class)
class DiagDatabaseVersionTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        val dir = context.getDatabasePath(DB).parentFile!!
        dir.listFiles { _, name -> name.startsWith(DB) }?.forEach { it.delete() }
    }

    @Test
    fun anOlderFileOnDiskIsLoggedWithItsVersionAndTheCurrentOne() {
        Diag.installForTest(folder.newFolder())
        val file = context.getDatabasePath(DB)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { it.version = OLD_VERSION }

        offMainThread { MessagesDatabase.build(context, DB) }

        assertThat(Diag.report())
            .contains(
                "DATABASE kind=MESSAGES stage=VERSION fromVersion=$OLD_VERSION toVersion=${MessagesDatabase.VERSION}"
            )
    }

    private companion object {
        const val DB = "diag_version_test.db"
        const val OLD_VERSION = 15
    }
}
