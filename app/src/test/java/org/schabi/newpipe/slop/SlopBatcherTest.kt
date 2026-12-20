package org.schabi.newpipe.slop

import java.time.LocalDate
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlopBatcherTest {
    private var day = LocalDate.of(2026, 12, 20)

    private fun batcher(min: Int = 5, max: Int = 500) = SlopBatcher(minBatch = min, maxBatch = max, random = Random(1), today = { day })

    private fun item(n: Int, ruleSetVersion: Long = 1) = IngestItem(
        "search",
        IngestVideo(serviceId = 0, url = "https://www.youtube.com/watch?v=$n", title = "t$n", aiLabel = "UNKNOWN"),
        0.0,
        emptyList(),
        ruleSetVersion
    )

    @Test
    fun `nothing is released below the minimum batch size`() {
        val b = batcher()
        repeat(4) { b.offer(item(it)) }
        assertFalse(b.ready)
        assertNull(b.take())
        b.offer(item(4))
        assertTrue(b.ready)
        assertEquals(5, b.take()!!.size)
        assertEquals(0, b.size)
    }

    @Test
    fun `each video once per day, again on the next day or with a new rule set`() {
        val b = batcher()
        assertTrue(b.offer(item(1)))
        assertFalse(b.offer(item(1)))
        b.clear()
        assertFalse("seen-cache survives a cleared queue", b.offer(item(1)))
        assertTrue("new classification", b.offer(item(1, ruleSetVersion = 2)))
        b.clear()
        day = day.plusDays(1)
        assertTrue(b.offer(item(1)))
    }

    @Test
    fun `batch is deduplicated and shuffled`() {
        val b = batcher(min = 50)
        val offered = (0 until 100).map { item(it) }
        offered.forEach { b.offer(it) }
        offered.forEach { b.offer(it) }
        val taken = b.take()!!
        assertEquals(100, taken.size)
        assertEquals(100, taken.map { it.video.url }.toSet().size)
        assertNotEquals(offered.map { it.video.url }, taken.map { it.video.url })
    }

    @Test
    fun `batch size is capped`() {
        val b = batcher(min = 5, max = 10)
        repeat(25) { b.offer(item(it)) }
        assertEquals(10, b.take()!!.size)
        assertEquals(15, b.size)
    }
}
