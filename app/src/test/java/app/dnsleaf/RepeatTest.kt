package app.dnsleaf

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class RepeatTest {
    @Test fun oneShortcutForTheNewestOfEachRepeatedAppHostAndType() {
        val hit = Lookup(7, "test.example", 12345, 1, true, 3)
        val rows = listOf(
            hit,
            hit.copy(type = 28),
            hit.copy(host = "other.example"),
            hit.copy(uid = 54321),
            hit.copy(time = 3),
            hit.copy(uid = -1),
            hit.copy(uid = -1),
            hit.copy(time = 1, denied = false, code = 0)
        )
        assertArrayEquals(intArrayOf(3, 1, 1, 1, 0, 0, 0, 0), repeatCountsFor(rows))
        assertArrayEquals(intArrayOf(1, 1), repeatCountsFor(rows.take(2)))
    }
}
