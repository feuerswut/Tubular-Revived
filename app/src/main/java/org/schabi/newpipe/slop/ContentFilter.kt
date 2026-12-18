package org.schabi.newpipe.slop

import android.content.Context
import org.schabi.newpipe.extractor.stream.AiContentLabel

/*
 * Generic content-filter seam.
 *
 * The list hooks (InfoListAdapter, FeedViewModel, stream holders) only talk to [ContentFilters].
 * The slop filter is one [ContentFilter]; a general keyword/regex filter can implement the same
 * interface and register itself in [ContentFilters.filters] without touching the hooks.
 */

/** Where an item is shown. Used by filters (per-surface settings) and by the reporter. */
enum class FilterSurface(val wireName: String) {
    FEED("feed"),
    SEARCH("search"),
    RELATED("related"),
    LIST("list"),
    PAGE("page"),
    UNKNOWN("unknown")
}

enum class FilterAction { NONE, BADGE, HIDE }

/** Everything a filter may look at. Null means "not known here"; rules on it never match. */
data class FilterSubject(
    val serviceId: Int,
    val url: String,
    val isChannel: Boolean,
    val title: String,
    val channelName: String?,
    val channelUrl: String?,
    val description: String?,
    val durationSeconds: Long?,
    val viewCount: Long?,
    val uploadAgeDays: Long?,
    /** Upload date as ISO date (yyyy-MM-dd), only used for reporting. */
    val uploadDate: String?,
    val isShort: Boolean?,
    val channelVerified: Boolean?,
    val aiLabel: AiContentLabel,
    val category: String?,
    /** Upload cadence computed locally (e.g. from the feed database). */
    val uploadsPerWeek: Double?,
    val surface: FilterSurface
)

data class FilterVerdict(
    val action: FilterAction,
    val score: Double = 0.0,
    val matchedRules: List<String> = emptyList()
) {
    companion object {
        @JvmField
        val NONE = FilterVerdict(FilterAction.NONE)
    }
}

interface ContentFilter {
    /** Cheap check; when false [evaluate] is not called. */
    fun isEnabled(context: Context, surface: FilterSurface): Boolean

    fun evaluate(context: Context, subject: FilterSubject): FilterVerdict
}

object ContentFilters {
    /** Registered filters. The general keyword filter should be added here when merged. */
    @JvmStatic
    val filters: MutableList<ContentFilter> = mutableListOf(SlopFilter)

    @JvmStatic
    fun anyEnabled(context: Context, surface: FilterSurface): Boolean =
        filters.any { it.isEnabled(context, surface) }

    /** Strongest action of all enabled filters wins; scores and rule ids are merged. */
    @JvmStatic
    fun evaluate(context: Context, subject: FilterSubject): FilterVerdict {
        var result = FilterVerdict.NONE
        for (filter in filters) {
            if (!filter.isEnabled(context, subject.surface)) {
                continue
            }
            val verdict = filter.evaluate(context, subject)
            result = FilterVerdict(
                action = maxOf(result.action, verdict.action),
                score = result.score + verdict.score,
                matchedRules = result.matchedRules + verdict.matchedRules
            )
        }
        return result
    }
}
