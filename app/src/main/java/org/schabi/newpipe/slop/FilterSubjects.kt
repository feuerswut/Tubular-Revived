package org.schabi.newpipe.slop

import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import org.schabi.newpipe.database.stream.model.StreamEntity
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.stream.AiContentLabel
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

/** Builds [FilterSubject]s from the app's different item models. */
object FilterSubjects {
    private const val MAX_DESCRIPTION = 2000

    private fun ageDays(date: OffsetDateTime?): Long? =
        date?.let { Duration.between(it, OffsetDateTime.now(ZoneOffset.UTC)).toDays().coerceAtLeast(0) }

    private fun isoDate(date: OffsetDateTime?): String? =
        date?.withOffsetSameInstant(ZoneOffset.UTC)?.toLocalDate()?.toString()

    private fun positive(value: Long): Long? = if (value >= 0) value else null

    @JvmStatic
    fun from(item: InfoItem, surface: FilterSurface): FilterSubject? = when (item) {
        is StreamInfoItem -> fromStream(item, surface)
        is ChannelInfoItem -> fromChannel(item, surface)
        else -> null
    }

    @JvmStatic
    fun fromStream(item: StreamInfoItem, surface: FilterSurface, uploadsPerWeek: Double? = null): FilterSubject {
        val date = item.uploadDate?.offsetDateTime()
        return FilterSubject(
            serviceId = item.serviceId,
            url = item.url,
            isChannel = false,
            title = item.name.orEmpty(),
            channelName = item.uploaderName,
            channelUrl = item.uploaderUrl,
            description = item.shortDescription?.take(MAX_DESCRIPTION),
            durationSeconds = positive(item.duration),
            viewCount = positive(item.viewCount),
            uploadAgeDays = ageDays(date),
            uploadDate = isoDate(date),
            isShort = item.isShortFormContent,
            channelVerified = item.isUploaderVerified,
            aiLabel = SlopLabelCache.get(item.url),
            category = null,
            uploadsPerWeek = uploadsPerWeek,
            surface = surface
        )
    }

    @JvmStatic
    fun fromChannel(item: ChannelInfoItem, surface: FilterSurface): FilterSubject = FilterSubject(
        serviceId = item.serviceId,
        url = item.url,
        isChannel = true,
        title = item.name.orEmpty(),
        channelName = item.name,
        channelUrl = item.url,
        description = item.description?.take(MAX_DESCRIPTION),
        durationSeconds = null,
        viewCount = null,
        uploadAgeDays = null,
        uploadDate = null,
        isShort = null,
        channelVerified = item.isVerified,
        aiLabel = AiContentLabel.UNKNOWN,
        category = null,
        uploadsPerWeek = null,
        surface = surface
    )

    @JvmStatic
    fun fromEntity(entity: StreamEntity, uploadsPerWeek: Double?): FilterSubject = FilterSubject(
        serviceId = entity.serviceId,
        url = entity.url,
        isChannel = false,
        title = entity.title,
        channelName = entity.uploader,
        channelUrl = entity.uploaderUrl,
        description = null,
        durationSeconds = positive(entity.duration),
        viewCount = entity.viewCount?.let { positive(it) },
        uploadAgeDays = ageDays(entity.uploadDate),
        uploadDate = isoDate(entity.uploadDate),
        isShort = null,
        channelVerified = null,
        aiLabel = SlopLabelCache.get(entity.url),
        category = null,
        uploadsPerWeek = uploadsPerWeek,
        surface = FilterSurface.FEED
    )

    @JvmStatic
    fun fromStreamInfo(info: StreamInfo): FilterSubject {
        val date = info.uploadDate?.offsetDateTime()
        return FilterSubject(
            serviceId = info.serviceId,
            url = info.url,
            isChannel = false,
            title = info.name.orEmpty(),
            channelName = info.uploaderName,
            channelUrl = info.uploaderUrl,
            description = info.description?.content?.take(MAX_DESCRIPTION),
            durationSeconds = positive(info.duration),
            viewCount = positive(info.viewCount),
            uploadAgeDays = ageDays(date),
            uploadDate = isoDate(date),
            isShort = info.isShortFormContent,
            channelVerified = info.isUploaderVerified,
            aiLabel = info.aiContentLabel ?: AiContentLabel.UNKNOWN,
            category = info.category?.takeIf { it.isNotEmpty() },
            uploadsPerWeek = null,
            surface = FilterSurface.PAGE
        )
    }
}
