package com.glooboo.umessage.ui.diag

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.glooboo.umessage.ui.lock.LockScope
import com.glooboo.umessage.ui.lock.LockTestApp
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** Batch B: the report screen is behind the app lock when it covers chosen parts. */
@RunWith(AndroidJUnit4::class)
@Config(application = LockTestApp::class)
class DiagnosticsLockScopeTest {

    @Test
    fun theDiagnosticsScreenIsCoveredByTheAppLock() {
        val activity = Robolectric.buildActivity(DiagnosticsActivity::class.java).create().get()
        LockScope.set(activity, LockScope.ChosenParts)

        assertThat(LockScope.isBlockedScreen(activity)).isTrue()
        assertThat(LockScope.lockApplies(activity)).isTrue()
    }
}
