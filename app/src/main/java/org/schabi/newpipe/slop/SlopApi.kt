package org.schabi.newpipe.slop

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.schabi.newpipe.R

/**
 * The slop API endpoint. Not user-configurable: the base URL is defined in exactly one place,
 * the resource `slop_api_base_url` (res/values/slop.xml), set by the owner at build time.
 * Server side: the HFS plugin `tubular-antislop` (the private repo feuerswut/hfs-tubular-antislop), canonical path
 * `/~/plugins/tubular-antislop/`.
 */
object SlopApi {
    /** The single definition of the base URL; its value lives in res/values/slop.xml. */
    @JvmField
    val BASE_URL_RES = R.string.slop_api_base_url

    const val RULES_PATH = "v1/rules"
    const val INGEST_PATH = "v1/ingest"

    /**
     * Base URL ending with "/", or null when this build has no usable server: not https, or
     * still the `.invalid` placeholder. Null means no slop network access at all.
     */
    @JvmStatic
    fun baseUrl(context: Context): String? = check(context.getString(BASE_URL_RES))

    /** Pure check, separate for unit tests. */
    @JvmStatic
    fun check(raw: String): String? {
        val url = raw.trim().toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.host.endsWith(".invalid") || url.host == "invalid") {
            return null
        }
        val s = url.toString()
        return if (s.endsWith("/")) s else "$s/"
    }

    /** Optional shared key for the X-Slop-Key header (res `slop_api_access_key`), or null. */
    @JvmStatic
    fun accessKey(context: Context): String? = context.getString(R.string.slop_api_access_key).trim().takeIf { it.isNotEmpty() }
}
