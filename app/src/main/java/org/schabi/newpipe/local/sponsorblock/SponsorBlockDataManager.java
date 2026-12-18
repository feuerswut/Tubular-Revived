package org.schabi.newpipe.local.sponsorblock;

import android.content.Context;

import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockSegment;

import java.util.List;

import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * Uploader whitelist and persisted custom segments, backed by {@link LocalSponsorBlockStore}.
 */
public class SponsorBlockDataManager {
    private final LocalSponsorBlockStore store;

    public SponsorBlockDataManager(final Context context) {
        store = LocalSponsorBlockStore.get(context);
    }

    public Maybe<Long> addToWhitelist(final String uploader) {
        return Maybe.fromCallable(() -> {
            store.addToWhitelist(uploader);
            return 1L;
        }).subscribeOn(Schedulers.io());
    }

    public Completable removeFromWhitelist(final String uploader) {
        return Completable.fromAction(() -> store.removeFromWhitelist(uploader))
                .subscribeOn(Schedulers.io());
    }

    public Single<Boolean> isWhiteListed(final String uploader) {
        return Single.fromCallable(() -> store.isWhitelisted(uploader))
                .subscribeOn(Schedulers.io());
    }

    public Completable clearWhitelist() {
        return Completable.fromAction(store::clearWhitelist).subscribeOn(Schedulers.io());
    }

    public Completable saveCustomSegment(final String videoUrl, final SponsorBlockSegment s) {
        return Completable.fromAction(() -> store.saveSegment(videoUrl, s))
                .subscribeOn(Schedulers.io());
    }

    /**
     * Adds the persisted custom segments of a video to the given list, skipping ones that
     * the SponsorBlock server already returned.
     *
     * @param context  the context
     * @param videoUrl the video url
     * @param target   the segments the extractor found
     */
    public static void mergeInto(final Context context, final String videoUrl,
                                 final List<SponsorBlockSegment> target) {
        for (final SponsorBlockSegment local : LocalSponsorBlockStore.get(context)
                .getSegments(videoUrl)) {
            boolean duplicate = false;
            for (final SponsorBlockSegment s : target) {
                if (s.category == local.category && Math.abs(s.startTime - local.startTime) < 500
                        && Math.abs(s.endTime - local.endTime) < 500) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                target.add(local);
            }
        }
    }
}
