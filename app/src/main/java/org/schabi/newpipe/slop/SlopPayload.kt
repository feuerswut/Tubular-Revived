package org.schabi.newpipe.slop

import kotlinx.serialization.Serializable

/*
 * THE ONLY DATA THAT IS EVER UPLOADED.
 *
 * Schema: server/hfs-slop/schema/ingest.schema.json. Privacy statement: docs/privacy.html.
 * Any field added here MUST be added to both, and the privacy statement version
 * (<meta name="slop-privacy-version">) MUST be increased so that users are asked again.
 */

@Serializable
data class IngestBatch(
    val schemaVersion: Int = 1,
    /** Random UUID, resettable in settings. Not derived from any device or account id. */
    val installToken: String,
    val app: AppInfo,
    val ruleSetVersion: Long,
    /** Send time rounded down to the full hour (UTC), ISO-8601. */
    val sentAtHour: String,
    val events: List<IngestEvent>
)

@Serializable
data class AppInfo(val name: String, val version: String)

@Serializable
data class IngestEvent(
    /** "list" or "page". */
    val type: String,
    /** "related", "search" or "list" for list events; "page" for page events. */
    val surface: String,
    /** related: URL of the opened video; list: URL of the channel/kiosk/playlist; search: null. */
    val contextUrl: String? = null,
    val items: List<IngestListItem>? = null,
    // page events only:
    val video: IngestVideo? = null,
    val description: String? = null,
    val category: String? = null,
    val tags: List<String>? = null,
    val aiLabelText: String? = null,
    val channelSubscriberCount: Long? = null,
    val slopScore: Double? = null,
    val matchedRules: List<String>? = null
)

@Serializable
data class IngestListItem(
    val position: Int,
    val video: IngestVideo,
    val slopScore: Double,
    val matchedRules: List<String>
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
    /** UNKNOWN, NOT_LABELED or ALTERED_OR_SYNTHETIC (platform-provided label). */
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
            aiLabel = s.aiLabel.name
        )
    }
}
