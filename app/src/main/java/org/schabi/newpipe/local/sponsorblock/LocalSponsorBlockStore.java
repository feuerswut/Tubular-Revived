package org.schabi.newpipe.local.sponsorblock;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.NonNull;

import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockAction;
import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockCategory;
import org.schabi.newpipe.extractor.sponsorblock.SponsorBlockSegment;

import java.util.ArrayList;
import java.util.List;

/**
 * Persists user-made SponsorBlock segments and the uploader whitelist in a small separate
 * database. It is deliberately not part of the NewPipe database, so that backups stay
 * importable by vanilla NewPipe.
 */
public final class LocalSponsorBlockStore extends SQLiteOpenHelper {
    private static final String NAME = "sponsorblock_local.db";
    private static final int VERSION = 1;

    private static LocalSponsorBlockStore instance;

    private LocalSponsorBlockStore(final Context context) {
        super(context.getApplicationContext(), NAME, null, VERSION);
    }

    public static synchronized LocalSponsorBlockStore get(final Context context) {
        if (instance == null) {
            instance = new LocalSponsorBlockStore(context);
        }
        return instance;
    }

    @Override
    public void onCreate(final SQLiteDatabase db) {
        db.execSQL("CREATE TABLE custom_segments (uuid TEXT PRIMARY KEY NOT NULL,"
                + " video_url TEXT NOT NULL, start_ms REAL NOT NULL, end_ms REAL NOT NULL,"
                + " category TEXT NOT NULL, action TEXT NOT NULL)");
        db.execSQL("CREATE INDEX idx_custom_segments_video ON custom_segments(video_url)");
        db.execSQL("CREATE TABLE whitelist (uploader TEXT PRIMARY KEY NOT NULL)");
    }

    @Override
    public void onUpgrade(final SQLiteDatabase db, final int oldVersion, final int newVersion) {
        // nothing yet
    }

    public void saveSegment(@NonNull final String videoUrl,
                            @NonNull final SponsorBlockSegment segment) {
        final ContentValues values = new ContentValues();
        values.put("uuid", segment.uuid);
        values.put("video_url", videoUrl);
        values.put("start_ms", segment.startTime);
        values.put("end_ms", segment.endTime);
        values.put("category", segment.category.name());
        values.put("action", segment.action.name());
        getWritableDatabase().insertWithOnConflict("custom_segments", null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void deleteSegment(@NonNull final String uuid) {
        getWritableDatabase().delete("custom_segments", "uuid = ?", new String[] {uuid});
    }

    @NonNull
    public List<SponsorBlockSegment> getSegments(@NonNull final String videoUrl) {
        final List<SponsorBlockSegment> result = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("custom_segments",
                new String[] {"uuid", "start_ms", "end_ms", "category", "action"},
                "video_url = ?", new String[] {videoUrl}, null, null, "start_ms")) {
            while (c.moveToNext()) {
                try {
                    result.add(new SponsorBlockSegment(c.getString(0), c.getDouble(1),
                            c.getDouble(2), SponsorBlockCategory.valueOf(c.getString(3)),
                            SponsorBlockAction.valueOf(c.getString(4))));
                } catch (final IllegalArgumentException ignored) {
                    // unknown category/action from a different version: skip the row
                }
            }
        }
        return result;
    }

    public void addToWhitelist(@NonNull final String uploader) {
        final ContentValues values = new ContentValues();
        values.put("uploader", uploader);
        getWritableDatabase().insertWithOnConflict("whitelist", null, values,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    public void removeFromWhitelist(@NonNull final String uploader) {
        getWritableDatabase().delete("whitelist", "uploader = ?", new String[] {uploader});
    }

    public boolean isWhitelisted(@NonNull final String uploader) {
        try (Cursor c = getReadableDatabase().query("whitelist", new String[] {"uploader"},
                "uploader = ?", new String[] {uploader}, null, null, null)) {
            return c.moveToFirst();
        }
    }

    public void clearWhitelist() {
        getWritableDatabase().delete("whitelist", null, null);
    }
}
