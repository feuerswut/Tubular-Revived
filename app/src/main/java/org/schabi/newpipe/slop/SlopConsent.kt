package org.schabi.newpipe.slop

import android.content.Context
import androidx.core.content.edit

/**
 * Consent for uploading data. Consent is bound to the version of the bundled privacy statement
 * (assets/slop/privacy.html, a verbatim copy of docs/privacy.html): if the statement changes,
 * the stored consent no longer matches and nothing is sent until the user agrees again.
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
        // a statement without a version can never be consented to
        val v = VERSION_META.find(html)?.groupValues?.get(1)?.toIntOrNull() ?: -1
        statementVersion = v
        return v
    }

    @JvmStatic
    fun isGranted(context: Context): Boolean {
        val p = SlopSettings.prefs(context)
        val version = statementVersion(context)
        return version > 0 &&
            p.getBoolean(SlopSettings.UPLOAD_ENABLED, false) &&
            p.getInt(SlopSettings.UPLOAD_CONSENT_VERSION, 0) == version
    }

    /** Only called from the consent screen's "I agree" button. */
    @JvmStatic
    fun grant(context: Context) {
        SlopSettings.prefs(context).edit {
            putInt(SlopSettings.UPLOAD_CONSENT_VERSION, statementVersion(context))
            putBoolean(SlopSettings.UPLOAD_ENABLED, true)
        }
    }

    /** Revokes consent and stops all sending immediately (queue dropped, in-flight call cancelled). */
    @JvmStatic
    fun revoke(context: Context) {
        SlopSettings.prefs(context).edit {
            remove(SlopSettings.UPLOAD_CONSENT_VERSION)
            putBoolean(SlopSettings.UPLOAD_ENABLED, false)
        }
        SlopReporter.clear()
    }

    /** Consent given and a server configured. */
    @JvmStatic
    fun uploadAllowed(context: Context): Boolean =
        isGranted(context) && SlopSettings.serverUrl(context) != null
}
