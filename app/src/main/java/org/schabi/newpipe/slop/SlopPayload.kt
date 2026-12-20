package org.schabi.newpipe.slop

import kotlinx.serialization.Serializable
import org.schabi.newpipe.extractor.stream.AiContentLabel

/*
 * THE ONLY DATA THAT IS EVER UPLOADED.
 *
 * Schema: the private repo feuerswut/hfs-tubular-antislop/schema/ingest.schema.json. Privacy statement: docs/privacy.html.
 * Any field added here MUST be added to both, and the privacy statement version
 * (<meta name="slop-privacy-version">) MUST be increased so that users are asked again.
 *
 * Anonymity by design: there is no identifier of the device, install, user or session, no
 * timestamp (the server only records the day of receipt), no search query, no list or page URL
 * and no "opened video" event. Items are deduplicated and shuffled per batch.
 */

@Serializable
data class IngestBatch(
    val schemaVersion: Int = SCHEMA_VERSION,
    val app: AppInfo,
    val ruleSet: RuleSetInfo,
    val items: List<IngestItem>
) {
    companion object {
        const val SCHEMA_VERSION = 2
    }
}

@Serializable
data class AppInfo(val name: String, val version: String)

/** Minimal debug info about the rule sets of this client. */
@Serializable
data class RuleSetInfo(
    /** Version of the rule set in use. */
    val active: Long,
    /** "bundled" or "remote" (signed update). */
    val source: String,
    /** Rule-set versions applied on this client so far (ascending, at most 10). */
    val applied: List<Long>,
    /** Fixed error codes of failed rule-set loads/updates since the last batch (at most 10). */
    val errors: List<String>
)

/** One shown video (or channel) with the client's classification. */
@Serializable
data class IngestItem(
    /** Coarse kind of list only: "search", "related" or "list". Never which page or list. */
    val surface: String,
    val video: IngestVideo,
    val slopScore: Double,
    val matchedRules: List<String>,
    val ruleSetVersion: Long
)

/** Public metadata of a video (or channel, when isChannel = true) as shown by the service. */
@Serializable
data class IngestVideo(
    val serviceId: Int,
    val url: String,
    val isChannel: Boolean = false,
    val title: String,
    val channelName: String? = null,
    val channelUrl: String? = null,
    val durationSeconds: Long? = null,
    val viewCount: Long? = null,
    /** yyyy-MM-dd of the upload, if known. */
    val uploadDate: String? = null,
    val isShort: Boolean? = null,
    val channelVerified: Boolean? = null,
    /**
     * UNKNOWN or ALTERED_OR_SYNTHETIC. NOT_LABELED is sent as UNKNOWN: it is only known for
     * videos the user opened, so sending it would reveal opened videos.
     */
    val aiLabel: String
) {
    companion object {
        @JvmStatic
        fun of(s: FilterSubject) = IngestVideo(
            serviceId = s.serviceId,
            url = s.url.take(2048),
            isChannel = s.isChannel,
            title = s.title.take(1000),
            channelName = s.channelName?.take(500),
            channelUrl = s.channelUrl?.take(2048),
            durationSeconds = s.durationSeconds,
            viewCount = s.viewCount,
            uploadDate = s.uploadDate,
            isShort = s.isShort,
            channelVerified = s.channelVerified,
            aiLabel = if (s.aiLabel == AiContentLabel.ALTERED_OR_SYNTHETIC) {
                AiContentLabel.ALTERED_OR_SYNTHETIC.name
            } else {
                AiContentLabel.UNKNOWN.name
            }
        )
    }
}
