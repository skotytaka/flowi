package app.flowi.ui

import android.app.Activity
import android.view.WindowManager
import app.flowi.ui.lock.RecentsMode
import app.flowi.ui.lock.RecentsPolicy
import app.flowi.ui.lock.applyHideInRecents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class RecentsModeTest {

    private fun secure(a: Activity) = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test fun `mode by Android version`() {
        assertEquals(RecentsMode.FLAG_SECURE, RecentsPolicy.mode(26, true))
        assertEquals(RecentsMode.FLAG_SECURE, RecentsPolicy.mode(32, true))
        assertEquals(RecentsMode.NO_SCREENSHOT, RecentsPolicy.mode(33, true))
        assertEquals(RecentsMode.NO_SCREENSHOT, RecentsPolicy.mode(35, true))
        assertEquals(RecentsMode.SHOWN, RecentsPolicy.mode(32, false))
        assertEquals(RecentsMode.SHOWN, RecentsPolicy.mode(33, false))
        assertTrue(RecentsPolicy.blocksScreenshots(32))
        assertFalse(RecentsPolicy.blocksScreenshots(33))
    }

    @Test @Config(sdk = [32])
    fun `Android 12L and older use FLAG_SECURE`() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        a.applyHideInRecents(true)
        assertTrue(secure(a))
        a.applyHideInRecents(false)
        assertFalse(secure(a))
    }

    @Test @Config(sdk = [33])
    fun `Android 13 and newer only hide the recents thumbnail`() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        a.applyHideInRecents(true)
        assertFalse(secure(a))                      // screenshots still allowed
        a.applyHideInRecents(false)
        assertFalse(secure(a))
    }
}
