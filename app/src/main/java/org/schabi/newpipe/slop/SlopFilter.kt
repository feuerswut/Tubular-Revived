package org.schabi.newpipe.slop

import android.content.Context
import org.schabi.newpipe.extractor.stream.AiContentLabel

/** The slop [ContentFilter]: settings + the active rule set from [SlopRuleStore]. */
object SlopFilter : ContentFilter {
    override fun isEnabled(context: Context, surface: FilterSurface): Boolean =
        SlopSettings.filterEnabled(context) && SlopSettings.surfaceEnabled(context, surface)

    override fun evaluate(context: Context, subject: FilterSubject): FilterVerdict {
        SlopRuleStore.maybeAutoUpdate(context)
        val effective = if (SlopSettings.useAiLabel(context)) {
            subject
        } else {
            subject.copy(aiLabel = AiContentLabel.UNKNOWN)
        }
        return SlopRuleStore.engine(context).evaluate(
            effective,
            SlopSettings.strength(context),
            SlopSettings.allowHide(context)
        )
    }

    /** Score only (for reporting); independent of whether filtering is switched on. */
    @JvmStatic
    fun score(context: Context, subject: FilterSubject): FilterVerdict =
        SlopRuleStore.engine(context).evaluate(subject, 1.0, false)
}
