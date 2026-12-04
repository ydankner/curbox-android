package neth.iecal.curbox.relay

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class RelayScheduleTest {
    private fun next(now: String) = Instant.ofEpochMilli(RelaySchedule.nextTimeMs(Instant.parse(now).toEpochMilli())).toString()

    @Test
    fun picksTheNextTimeToday() {
        assertEquals("2026-12-04T04:40:00Z", next("2026-12-04T01:00:00Z"))
        assertEquals("2026-12-04T05:25:00Z", next("2026-12-04T04:40:00Z"))
        assertEquals("2026-12-04T06:15:00Z", next("2026-12-04T05:30:00Z"))
    }

    @Test
    fun rollsOverToTomorrow() {
        assertEquals("2026-12-05T04:40:00Z", next("2026-12-04T06:15:00Z"))
        assertEquals("2026-12-05T04:40:00Z", next("2026-12-04T23:59:59Z"))
    }
}
