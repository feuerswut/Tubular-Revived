package org.schabi.newpipe.slop

import android.content.Context
import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.schabi.newpipe.database.stream.StreamWithState
import org.schabi.newpipe.local.feed.item.StreamItem

/** Subscription feed hook. The feed is filtered locally only; it is never reported. */
object SlopFeed {
    private const val CADENCE_WINDOW_DAYS = 28L

    @JvmStatic
    fun toItems(context: Context, streams: List<StreamWithState>): List<StreamItem> {
        if (!ContentFilters.anyEnabled(context, FilterSurface.FEED)) {
            return streams.map { StreamItem(it) }
        }
        // uploads per week per channel, from what the feed database knows (last 28 days)
        val since = OffsetDateTime.now(ZoneOffset.UTC).minusDays(CADENCE_WINDOW_DAYS)
        val perChannel = streams.asSequence()
            .map { it.stream }
            .filter { it.uploaderUrl != null && it.uploadDate?.isAfter(since) == true }
            .groupingBy { it.uploaderUrl!! }
            .eachCount()
        return streams.mapNotNull { s ->
            val count = s.stream.uploaderUrl?.let { perChannel[it] }
            val perWeek = count?.let { it * 7.0 / CADENCE_WINDOW_DAYS }
            val verdict = ContentFilters.evaluate(context, FilterSubjects.fromEntity(s.stream, perWeek))
            when (verdict.action) {
                FilterAction.HIDE -> null
                FilterAction.BADGE -> StreamItem(s, slopBadge = true)
                FilterAction.NONE -> StreamItem(s)
            }
        }
    }
}
