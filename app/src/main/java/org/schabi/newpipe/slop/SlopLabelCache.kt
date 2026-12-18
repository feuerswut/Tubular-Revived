package org.schabi.newpipe.slop

import android.util.LruCache
import org.schabi.newpipe.extractor.stream.AiContentLabel

/**
 * In-memory cache of platform AI labels seen on watch pages, so that a video opened once is
 * also recognised in lists (list items do not carry the label). Never persisted.
 */
object SlopLabelCache {
    private val cache = LruCache<String, AiContentLabel>(2000)

    @JvmStatic
    fun put(url: String?, label: AiContentLabel?) {
        if (url != null && label != null && label != AiContentLabel.UNKNOWN) {
            cache.put(url, label)
        }
    }

    @JvmStatic
    fun get(url: String?): AiContentLabel =
        url?.let { cache.get(it) } ?: AiContentLabel.UNKNOWN
}
