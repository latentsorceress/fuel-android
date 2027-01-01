package app.fuel

import org.junit.Assert.assertEquals
import org.junit.Test

class StepMathTest {
    private val h = 3_600_000L
    private val mid = 1000 * h                               // midnight that starts "today"
    private fun total(s: StepState) = (s.carry + s.last - s.base).toInt()
    private fun yesterday(base: Float, last: Float, at: Long) = StepState("d1", base, 0f, last, at)
    private fun next(o: StepState?, raw: Float, now: Long, boot: Long, repair: Boolean = false, live: Boolean = false) =
        StepMath.next(o, raw, now, boot, "d2", mid, repair, live)

    @Test fun firstReadingStartsAtZero() = assertEquals(0, total(next(null, 7000f, mid + 9 * h, mid - 50 * h).state))
    @Test fun sameDayAddsUp() = assertEquals(500, total(next(StepState("d2", 100f, 0f, 400f, mid + h), 600f, mid + 2 * h, mid - 50 * h).state))
    @Test fun bootOnAnEarlierDayIsNotToday() = assertEquals(0, total(next(yesterday(0f, 90f, mid - 170 * h), 7512f, mid + 8 * h, mid - 90 * h).state))
    @Test fun bootTodayCounts() = assertEquals(300, total(next(yesterday(0f, 900f, mid - 2 * h), 300f, mid + 8 * h, mid + h).state))
    @Test fun rebootSameDayCarries() = assertEquals(350, total(next(StepState("d2", 100f, 0f, 400f, mid + h), 50f, mid + 5 * h, mid + 4 * h).state))
    @Test fun repairDropsOldCount() = assertEquals(0, total(next(StepState("d2", 0f, 0f, 7512f, mid + h), 7520f, mid + 2 * h, mid - 90 * h, repair = true).state))
    @Test fun staleReadingWithoutService() = assertEquals(0, total(next(yesterday(1000f, 5000f, mid - 4 * h), 5600f, mid + 8 * h, mid - 90 * h).state))

    /** Last step at 20:00, then asleep; first batch the next morning. Nothing may be lost when the service watched all night. */
    @Test fun serviceKeepsTheMorning() {
        val r = next(yesterday(1000f, 5000f, mid - 4 * h), 5600f, mid + 8 * h, mid - 90 * h, live = true)
        assertEquals(600, total(r.state)); assertEquals(4000, r.closed)
    }
    @Test fun serviceStillSeesAReboot() = assertEquals(0, total(next(yesterday(1000f, 5000f, mid - 9 * h), 200f, mid + 8 * h, mid - 3 * h, live = true).state))

    /** A changed clock makes the boot time look later than the last reading; a running service knows better. */
    @Test fun clockChangeIsNotAReboot() = assertEquals(500, total(next(yesterday(1000f, 1800f, mid - 15 * h), 2300f, mid + 8 * h, mid + 7 * h, live = true).state))
}
