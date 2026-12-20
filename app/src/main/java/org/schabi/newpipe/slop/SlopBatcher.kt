package org.schabi.newpipe.slop

import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Random

/**
 * Pure batching logic of [SlopReporter], free of Android so it can be unit-tested.
 *
 * - Each video is accepted at most once per UTC day per rule-set version (seen-cache, memory
 *   only, cleared when the day changes).
 * - The queue is deduplicated by video.
 * - A batch is only produced once at least [minBatch] items are waiting; it is shuffled so the
 *   order does not reveal what was shown when or next to what.
 */
class SlopBatcher(
    val minBatch: Int = MIN_BATCH,
    private val maxBatch: Int = MAX_BATCH,
    private val maxQueue: Int = MAX_QUEUE,
    private val maxSeen: Int = MAX_SEEN,
    private val random: Random = SecureRandom(),
    private val today: () -> LocalDate = { LocalDate.now(ZoneOffset.UTC) }
) {
    private val queue = LinkedHashMap<String, IngestItem>()
    private val seen = HashSet<String>()
    private var seenDay: LocalDate? = null

    val size: Int
        @Synchronized get() = queue.size

    /** @return true if the item was queued (not seen today, queue not full) */
    @Synchronized
    fun offer(item: IngestItem): Boolean {
        val day = today()
        if (day != seenDay) {
            seen.clear()
            seenDay = day
        }
        val videoKey = "${item.video.serviceId}|${item.video.url}"
        if (queue.size >= maxQueue || queue.containsKey(videoKey) || seen.size >= maxSeen) {
            return false
        }
        if (!seen.add("$videoKey|${item.ruleSetVersion}")) {
            return false
        }
        queue[videoKey] = item
        return true
    }

    val ready: Boolean
        @Synchronized get() = queue.size >= minBatch

    /** Shuffled batch of up to maxBatch items, or null if fewer than [minBatch] are waiting. */
    @Synchronized
    fun take(): List<IngestItem>? {
        if (queue.size < minBatch) {
            return null
        }
        val all = queue.values.toMutableList()
        all.shuffle(random)
        val batch = all.take(maxBatch)
        batch.forEach { queue.remove("${it.video.serviceId}|${it.video.url}") }
        return batch
    }

    /** Drops the queue (the seen-cache stays, so nothing is re-queued the same day). */
    @Synchronized
    fun clear() {
        queue.clear()
    }

    companion object {
        const val MIN_BATCH = 50
        const val MAX_BATCH = 500
        const val MAX_QUEUE = 1000
        const val MAX_SEEN = 20000
    }
}
