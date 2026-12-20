package org.schabi.newpipe.slop

import android.content.Context
import androidx.core.content.edit

/**
 * The slop filter and the anonymous data contribution are one feature. It can only be switched
 * on after the user accepted the privacy notice (assets/slop/privacy.html, a verbatim copy of
 * docs/privacy.html). Acceptance is bound to the statement version: if the statement changes,
 * the filter is off (and nothing is sent) until the user accepts the new version.
 */
object SlopConsent {
    const val PRIVACY_ASSET = "slop/privacy.html"
    private val VERSION_META = Regex("""<meta\s+name="slop-privacy-version"\s+content="(\d+)"""")

    @Volatile
    private var statementVersion: Int? = null

    @JvmStatic
    fun statementVersion(context: Context): Int {
        statementVersion?.let { return it }
        val html = context.assets.open(PRIVACY_ASSET).use { String(it.readBytes(), Charsets.UTF_8) }
        // a statement without a version can never be accepted
        val v = VERSION_META.find(html)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        statementVersion = v
        return v
    }

    /** The current version of the privacy notice was accepted. */
    @JvmStatic
    fun isAccepted(context: Context): Boolean {
        val version = statementVersion(context)
        return version > 0 && SlopSettings.prefs(context).getInt(SlopSettings.NOTICE_VERSION, 0) == version
    }

    /** Only called from the notice screen's accept button: records acceptance and enables the filter. */
    @JvmStatic
    fun accept(context: Context) {
        SlopSettings.prefs(context).edit {
            putInt(SlopSettings.NOTICE_VERSION, statementVersion(context))
            putBoolean(SlopSettings.FILTER_ENABLED, true)
        }
    }

    /** Switches the feature off and stops all sending at once (queue dropped, call cancelled). */
    @JvmStatic
    fun disable(context: Context) {
        SlopSettings.prefs(context).edit { putBoolean(SlopSettings.FILTER_ENABLED, false) }
        SlopReporter.clear()
    }

    /** Feature on (notice accepted) and this build has a server. */
    @JvmStatic
    fun uploadAllowed(context: Context): Boolean = SlopSettings.filterEnabled(context) && SlopApi.baseUrl(context) != null
}
