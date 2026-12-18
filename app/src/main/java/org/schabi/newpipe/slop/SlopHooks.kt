package org.schabi.newpipe.slop

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import java.util.Collections
import java.util.WeakHashMap
import org.schabi.newpipe.R
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Entry points used by existing UI code; keeps the edits there to one line each. */
object SlopHooks {
    /** Verdicts of items currently shown, for badging. Identity-keyed, weakly held. */
    private val verdicts: MutableMap<InfoItem, FilterVerdict> =
        Collections.synchronizedMap(WeakHashMap())

    /** Supplies the surface and context URL of a list (implemented by list fragments). */
    interface Source {
        fun getFilterSurface(): FilterSurface
        fun getFilterContextUrl(): String?
    }

    /**
     * Filters items about to be added to a list and reports them (only with consent).
     * @return the items to show (HIDE verdicts removed)
     */
    @JvmStatic
    fun <T : InfoItem> process(
        context: Context,
        source: Source?,
        firstPosition: Int,
        items: List<T>
    ): List<T> {
        val surface = source?.getFilterSurface() ?: FilterSurface.UNKNOWN
        val filtering = ContentFilters.anyEnabled(context, surface)
        val reporting = SlopReporter.wants(context, surface)
        if (!filtering && !reporting) {
            return items
        }
        val subjects = ArrayList<FilterSubject>(items.size)
        val shown = ArrayList<T>(items.size)
        for (item in items) {
            val subject = FilterSubjects.from(item, surface)
            if (subject == null) {
                shown.add(item)
                continue
            }
            subjects.add(subject)
            if (filtering) {
                val verdict = ContentFilters.evaluate(context, subject)
                if (verdict.action == FilterAction.HIDE) {
                    continue
                }
                if (verdict.action == FilterAction.BADGE) {
                    verdicts[item] = verdict
                }
            }
            shown.add(item)
        }
        if (reporting) {
            // what the service recommended, including items hidden locally
            SlopReporter.reportList(context, surface, source?.getFilterContextUrl(), firstPosition, subjects)
        }
        return shown
    }

    @JvmStatic
    fun isBadged(item: InfoItem): Boolean = verdicts[item]?.action == FilterAction.BADGE

    /** Title with a "slop?" badge prefix if the item was badged, otherwise the title itself. */
    @JvmStatic
    fun decorateTitle(context: Context, item: InfoItem, title: CharSequence?): CharSequence? =
        if (title != null && isBadged(item)) badge(context, title, R.string.slop_badge) else title

    @JvmStatic
    fun badge(context: Context, title: CharSequence, badgeRes: Int): CharSequence {
        val label = context.getString(badgeRes)
        val sb = SpannableStringBuilder(label).append(' ').append(title)
        sb.setSpan(StyleSpan(Typeface.BOLD), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(
            ForegroundColorSpan(context.getColor(R.color.slop_badge_color)),
            0,
            label.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        return sb
    }

    /** Watch page: remember the platform label, report (with consent), return the title to show. */
    @JvmStatic
    fun onStreamInfo(context: Context, info: StreamInfo): CharSequence? {
        SlopLabelCache.put(info.url, info.aiContentLabel)
        SlopReporter.reportPage(context, info)
        val labeled = info.aiContentLabel == org.schabi.newpipe.extractor.stream.AiContentLabel.ALTERED_OR_SYNTHETIC
        val showLabel = labeled && SlopSettings.filterEnabled(context) && SlopSettings.useAiLabel(context)
        return if (showLabel && info.name != null) badge(context, info.name, R.string.slop_badge_ai_label) else info.name
    }
}
