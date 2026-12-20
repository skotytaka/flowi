package app.flowi.data.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.flowi.testutil.FakeDeviceClock
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LockoutTest {

    private lateinit var ctx: Context
    private val clock = FakeDeviceClock()

    /** A fresh object graph over the same file, as after the app is killed. */
    private fun tracker() = LockoutTracker(
        SecurityPrefs(ctx.getSharedPreferences(SecurityPrefs.FILE, Context.MODE_PRIVATE)), clock
    )

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences(SecurityPrefs.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun `schedule - five free tries, then 30 s, 1 min, 5, 15, 30 min, then 1 h each`() {
        val expected = listOf(0L, 0, 0, 0, 30_000, 60_000, 300_000, 900_000, 1_800_000, 3_600_000, 3_600_000, 3_600_000)
        assertEquals(expected, (1..12).map { LockoutPolicy.delayMs(it) })
        assertEquals(0L, LockoutPolicy.delayMs(0))
        assertEquals(listOf(5, 4, 1, 0, 0), listOf(0, 1, 4, 5, 9).map { LockoutPolicy.attemptsBeforeLockout(it) })
    }

    @Test fun `the wait counts down with elapsed time`() {
        val t = tracker()
        repeat(5) { t.recordFailure() }
        assertEquals(30_000L, t.remainingMs())
        clock.advance(10_000)
        assertEquals(20_000L, t.remainingMs())
        clock.advance(20_000)
        assertEquals(0L, t.remainingMs())
        assertEquals(5, t.failures)                // the count stays until a right PIN
        assertEquals(60_000L, t.recordFailure())
    }

    @Test fun `killing the app keeps the count and the wait`() {
        repeat(6) { tracker().recordFailure() }
        clock.advance(15_000)
        val after = tracker()
        assertEquals(6, after.failures)
        assertEquals(45_000L, after.remainingMs())
    }

    @Test fun `a reboot restarts the remaining wait instead of ending it`() {
        val t = tracker()
        repeat(7) { t.recordFailure() }            // 5 min
        clock.advance(60_000)
        t.checkpoint()                              // app goes to the background: 4 min left
        clock.reboot()
        assertEquals(240_000L, tracker().remainingMs())
        clock.advance(100_000)
        assertEquals(140_000L, tracker().remainingMs())
    }

    @Test fun `a reboot is noticed even when the phone does not report a boot count`() {
        clock.boot = -1
        val t = tracker()
        repeat(5) { t.recordFailure() }
        clock.advance(5_000)
        clock.reboot(knownBootCount = false)       // elapsedRealtime went backwards
        assertEquals(30_000L, tracker().remainingMs())
    }

    @Test fun `a right PIN clears the count and the wait`() {
        val t = tracker()
        repeat(8) { t.recordFailure() }
        t.recordSuccess()
        assertEquals(0, tracker().failures)
        assertEquals(0L, tracker().remainingMs())
        assertEquals(0L, t.recordFailure())
    }
}
