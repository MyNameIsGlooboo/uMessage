package com.glooboo.umessage.spam.engine

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** T4 / SE-18: the real contact checker says UNKNOWN, never NOT_FOUND, when the contacts provider fails. */
@RunWith(AndroidJUnit4::class)
class SystemContactCheckerTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val normalizer = NumberNormalizer { "GB" }

    /** Answers both the bulk number query and PhoneLookup from [numbers]; throws everything when [broken]. */
    class FakeContactsProvider : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor {
            if (uri.pathSegments == BULK_PATH) {
                bulkQueries.incrementAndGet()
                onQuery?.invoke()
            }
            if (broken) error("contacts database busy")
            val cursor = MatrixCursor(arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER))
            val lookup = uri.pathSegments.firstOrNull() == "phone_lookup"
            val wanted = if (lookup) uri.lastPathSegment.orEmpty().filter(Char::isDigit).takeLast(9) else null
            numbers.filter { wanted == null || it.filter(Char::isDigit).endsWith(wanted) }.forEach { cursor.addRow(arrayOf(it)) }
            return cursor
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

        companion object {
            /** The bulk address-book query, as opposed to a per-number PhoneLookup. */
            val BULK_PATH = listOf("data", "phones")
            @Volatile var numbers: List<String> = emptyList()
            @Volatile var broken = false
            val bulkQueries = AtomicInteger()
            /** Test hook that runs inside the bulk query, to hold a load open or make two loads collide. */
            @Volatile var onQuery: (() -> Unit)? = null
        }
    }

    @Before fun grantContacts() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        FakeContactsProvider.numbers = emptyList()
        FakeContactsProvider.broken = false
        FakeContactsProvider.bulkQueries.set(0)
        FakeContactsProvider.onQuery = null
    }

    @Test fun providerMissingGivesUnknown() {
        val checker = SystemContactChecker(app, normalizer)
        assertEquals(ContactLookup.UNKNOWN, checker.lookup("+447121234567"))
    }

    @Test fun providerErrorGivesUnknown() {
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        FakeContactsProvider.broken = true
        val checker = SystemContactChecker(app, normalizer)
        assertEquals(ContactLookup.UNKNOWN, checker.lookup("+447121234567"))
    }

    @Test fun savedNumberIsFound() {
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        FakeContactsProvider.numbers = listOf("0712 123 4567")
        val checker = SystemContactChecker(app, normalizer)
        assertEquals(ContactLookup.FOUND, checker.lookup("+447121234567"))
    }

    @Test fun strangerIsNotFoundWhenTheProviderAnswers() {
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        FakeContactsProvider.numbers = listOf("0712 123 4567")
        val checker = SystemContactChecker(app, normalizer)
        assertEquals(ContactLookup.NOT_FOUND, checker.lookup("+447350000000"))
    }

    @Test fun senderIdsAreNeverContacts() {
        val checker = SystemContactChecker(app, normalizer)
        assertEquals(ContactLookup.NOT_FOUND, checker.lookup("VM-MYBANK"))
    }

    @Test fun twoParallelLookupsRunOneContactsQuery() {
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        FakeContactsProvider.numbers = listOf("07700 900123")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        FakeContactsProvider.onQuery = {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val checker = SystemContactChecker(app, normalizer)
        val executor = Executors.newFixedThreadPool(2)
        val secondThread = AtomicReference<Thread>()
        try {
            val first = executor.submit<ContactLookup> { checker.lookup("+44 7700 900123") }
            assertTrue("the first load started", started.await(5, TimeUnit.SECONDS))
            val second = executor.submit<ContactLookup> {
                secondThread.set(Thread.currentThread())
                checker.lookup("+44 7700 900123")
            }

            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (System.nanoTime() < deadline &&
                FakeContactsProvider.bulkQueries.get() < 2 &&
                secondThread.get()?.state != Thread.State.BLOCKED
            ) {
                Thread.sleep(10)
            }
            assertTrue(
                "the second lookup reached the load lock or the query",
                secondThread.get()?.state == Thread.State.BLOCKED ||
                    FakeContactsProvider.bulkQueries.get() >= 2,
            )
            release.countDown()
            assertEquals(ContactLookup.FOUND, first.get(5, TimeUnit.SECONDS))
            assertEquals(ContactLookup.FOUND, second.get(5, TimeUnit.SECONDS))
            assertEquals("one query for two callers", 1, FakeContactsProvider.bulkQueries.get())
        } finally {
            executor.shutdownNow()
            checker.close()
        }
    }

    @Test fun aChangeDuringALoadIsNotCached() {
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        FakeContactsProvider.numbers = listOf("07700 900123")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val releasedWithoutTheLock = AtomicBoolean(false)
        FakeContactsProvider.onQuery = {
            started.countDown()
            releasedWithoutTheLock.set(release.await(5, TimeUnit.SECONDS))
            assertTrue("the observer must not take the load lock", releasedWithoutTheLock.get())
        }
        val checker = SystemContactChecker(app, normalizer)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = executor.submit<ContactLookup> { checker.lookup("+44 7700 900123") }
            assertTrue("the first load started", started.await(5, TimeUnit.SECONDS))
            app.contentResolver.notifyChange(ContactsContract.Contacts.CONTENT_URI, null)
            shadowOf(Looper.getMainLooper()).idle()
            release.countDown()
            assertEquals(
                "the running load still answers its caller",
                ContactLookup.FOUND,
                first.get(5, TimeUnit.SECONDS),
            )
            assertTrue("the observer must not take the load lock", releasedWithoutTheLock.get())

            FakeContactsProvider.onQuery = null
            assertEquals(ContactLookup.FOUND, checker.lookup("+44 7700 900123"))
            assertEquals("the change dropped the loaded index", 2, FakeContactsProvider.bulkQueries.get())
        } finally {
            executor.shutdownNow()
            checker.close()
        }
    }

    @Test fun aFailedLoadIsRetried() {
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        FakeContactsProvider.broken = true
        val checker = SystemContactChecker(app, normalizer)
        try {
            assertEquals(ContactLookup.UNKNOWN, checker.lookup("+44 7700 900123"))
            FakeContactsProvider.broken = false
            FakeContactsProvider.numbers = listOf("07700 900123")
            assertEquals(ContactLookup.FOUND, checker.lookup("+44 7700 900123"))
            assertEquals("the failed load was tried again", 2, FakeContactsProvider.bulkQueries.get())
        } finally {
            checker.close()
        }
    }

    @Test fun aClosedOrThrowingRegionLoadIsNotCached() {
        Robolectric.setupContentProvider(FakeContactsProvider::class.java, ContactsContract.AUTHORITY)
        FakeContactsProvider.numbers = listOf("07700 900123")

        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        FakeContactsProvider.onQuery = {
            started.countDown()
            assertTrue("close() must not take the load lock", release.await(5, TimeUnit.SECONDS))
        }
        val closed = SystemContactChecker(app, normalizer)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = executor.submit<ContactLookup> { closed.lookup("+44 7700 900123") }
            assertTrue("the first load started", started.await(5, TimeUnit.SECONDS))
            closed.close()
            release.countDown()
            assertEquals(
                "the running load still answers its caller",
                ContactLookup.FOUND,
                first.get(5, TimeUnit.SECONDS),
            )
            FakeContactsProvider.onQuery = null
            assertEquals(ContactLookup.FOUND, closed.lookup("+44 7700 900123"))
            assertEquals("the load ran again after close", 2, FakeContactsProvider.bulkQueries.get())
        } finally {
            executor.shutdownNow()
            closed.close()
        }

        FakeContactsProvider.bulkQueries.set(0)
        var fail = true
        val regionNormalizer = NumberNormalizer { if (fail) error("region unavailable") else "GB" }
        val throwing = SystemContactChecker(app, regionNormalizer)
        try {
            throwing.lookup("+44 7700 900123")
            val afterFailedLoad = FakeContactsProvider.bulkQueries.get()
            fail = false
            assertEquals(ContactLookup.FOUND, throwing.lookup("+44 7700 900123"))
            assertEquals("the failed load was tried again", afterFailedLoad + 1, FakeContactsProvider.bulkQueries.get())
        } finally {
            throwing.close()
        }
    }
}
