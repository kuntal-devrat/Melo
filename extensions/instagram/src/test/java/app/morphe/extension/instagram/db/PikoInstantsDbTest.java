/*
 * Copyright (C) 2026 piko <https://github.com/crimera/piko>
 *
 * See the included NOTICE file for GPLv3 §7(b) terms that apply to this code.
 */

package app.morphe.extension.instagram.db;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, manifest = Config.NONE)
public class PikoInstantsDbTest {
    private PikoInstantsDb db;

    @Before
    public void openDatabase() {
        db = PikoInstantsDb.getInstance(RuntimeEnvironment.getApplication());
    }

    @After
    public void closeDatabase() {
        db.close();
        ReflectionHelpers.setStaticField(PikoInstantsDb.class, "sInstance", null);
    }

    @Test
    public void duplicateCaptureKeepsOriginal() {
        String image = "https://example.invalid/first.jpg";
        String video = "https://example.invalid/first.mp4";
        db.insertOrIgnore("first", "author", "42", image, video, true, 1234L, "original");
        db.insertOrIgnore("first", "author", "42", "https://example.invalid/other.jpg",
                "https://example.invalid/other.mp4", true, 5678L, "replacement");
        db.close();

        List<PikoInstantsDb.SavedInstant> saved = db.getAll();
        assertEquals(1, saved.size());
        PikoInstantsDb.SavedInstant instant = saved.get(0);
        assertEquals("first", instant.mediaId);
        assertEquals(image, instant.imageUrl);
        assertEquals(video, instant.videoUrl);
        assertEquals("1234", instant.takenAtMillis);
        assertEquals("original", instant.shortcode);

        db.insertOrIgnore("second", "author", "42", image, null, false, null, null);
        db.delete("first");
        assertFalse(db.has("first"));
        assertTrue(db.has("second"));
    }

    @Test
    public void purgeUsesPlaybackExpiry() {
        String future = Long.toHexString(System.currentTimeMillis() / 1000 + 86_400);
        String image = "https://example.invalid/thumbnail.jpg";
        db.insertOrIgnore("valid-video", "author", "42", image + "?oe=1",
                "https://example.invalid/valid-video.mp4?oe=" + future, true, null, null);
        db.insertOrIgnore("expired-video", "author", "42", image + "?oe=" + future,
                "https://example.invalid/expired-video.mp4?oe=1", true, null, null);
        db.insertOrIgnore("expired-image-fallback", "author", "42",
                "https://example.invalid/fallback.jpg?oe=1", "", true, null, null);
        db.insertOrIgnore("unknown-expiry", "author", "42",
                "https://example.invalid/unknown.jpg", null, false, null, null);
        assertEquals(4, db.getAll().size());

        assertEquals(2, db.purgeExpired());
        assertTrue(db.has("valid-video"));
        assertTrue(db.has("unknown-expiry"));
        assertFalse(db.has("expired-video"));
        assertFalse(db.has("expired-image-fallback"));
        assertEquals(0, db.purgeExpired());
    }

    @Test
    public void duplicateAssetWithDifferentMediaIdIsDeduplicatedAndBackfillsSender() {
        String future = Long.toHexString(System.currentTimeMillis() / 1000 + 86_400);
        String firstUrl = "https://scontent-a.cdninstagram.com/v/t51.2885-15/123456_n.jpg?oh=aaa&oe=" + future;
        String secondUrl = "https://scontent-b.fbcdn.net/v/t51.2885-15/s640x640/123456_n.jpg?oh=bbb&oe=" + future;

        db.insertOrIgnore("id-1", null, null, firstUrl, null, false, null, null);
        db.insertOrIgnore("id-2", "alice", "99", secondUrl, null, false, 1234L, "abc");

        List<PikoInstantsDb.SavedInstant> saved = db.getAll();
        assertEquals(1, saved.size());
        assertEquals("id-1", saved.get(0).mediaId);
        assertEquals("alice", saved.get(0).username);
        assertEquals("99", saved.get(0).userId);
    }

    @Test
    public void expiredAssetIsRefreshedByNewerCaptureWithSameAssetKey() {
        String future = Long.toHexString(System.currentTimeMillis() / 1000 + 86_400);
        String expiredUrl = "https://scontent-a.cdninstagram.com/v/t51.2885-15/999_n.jpg?oh=old&oe=1";
        String freshUrl = "https://scontent-b.cdninstagram.com/v/t51.2885-15/999_n.jpg?oh=new&oe=" + future;

        db.insertOrIgnore("old-id", "bob", "77", expiredUrl, null, false, null, null);
        db.insertOrIgnore("new-id", "bob", "77", freshUrl, null, false, 5678L, "xyz");

        List<PikoInstantsDb.SavedInstant> saved = db.getAll();
        assertEquals(1, saved.size());
        assertEquals(freshUrl, saved.get(0).imageUrl);
        assertEquals("5678", saved.get(0).takenAtMillis);
        assertEquals(0, db.purgeExpired());
    }

    @Test
    public void deduplicateRemovesPreexistingDuplicateRows() {
        String future = Long.toHexString(System.currentTimeMillis() / 1000 + 86_400);
        android.content.ContentValues cv1 = new android.content.ContentValues();
        cv1.put("media_id", "dup-1");
        cv1.put("image_url", "https://scontent-a.cdninstagram.com/v/t51/555_n.jpg?oe=" + future);
        cv1.put("is_video", 0);
        cv1.put("ts", 1000L);
        db.getWritableDatabase().insert("saved_instants", null, cv1);

        android.content.ContentValues cv2 = new android.content.ContentValues();
        cv2.put("media_id", "dup-2");
        cv2.put("username", "carol");
        cv2.put("userid", "55");
        cv2.put("image_url", "https://scontent-b.fbcdn.net/v/t51/555_n.jpg?oe=" + future);
        cv2.put("is_video", 0);
        cv2.put("ts", 2000L);
        db.getWritableDatabase().insert("saved_instants", null, cv2);

        assertEquals(2, db.getAll().size());
        assertEquals(1, db.deduplicate());
        List<PikoInstantsDb.SavedInstant> saved = db.getAll();
        assertEquals(1, saved.size());
        assertEquals("dup-2", saved.get(0).mediaId);
        assertEquals("carol", saved.get(0).username);
        assertEquals("55", saved.get(0).userId);
    }

    @Test
    public void deduplicatePrefersLongestLivedValidLinkAndPreservesMetadata() {
        long nowSec = System.currentTimeMillis() / 1000;
        String longer = Long.toHexString(nowSec + 86_400 * 7);
        String shorter = Long.toHexString(nowSec + 3_600);
        String olderUrl = "https://scontent-a.cdninstagram.com/v/t51/777_n.jpg?oe=" + longer;
        String newerUrl = "https://scontent-b.cdninstagram.com/v/t51/777_n.jpg?oe=" + shorter;

        android.content.ContentValues older = new android.content.ContentValues();
        older.put("media_id", "older-longer");
        older.put("image_url", olderUrl);
        older.put("is_video", 0);
        older.put("ts", 1000L);
        older.put("expires_at", (nowSec + 86_400 * 7) * 1000L);
        db.getWritableDatabase().insert("saved_instants", null, older);

        android.content.ContentValues newer = new android.content.ContentValues();
        newer.put("media_id", "newer-shorter");
        newer.put("username", "dana");
        newer.put("userid", "88");
        newer.put("image_url", newerUrl);
        newer.put("is_video", 0);
        newer.put("ts", 2000L);
        newer.put("expires_at", (nowSec + 3_600) * 1000L);
        newer.put("taken_at_ms", 4242L);
        newer.put("shortcode", "SHORT");
        db.getWritableDatabase().insert("saved_instants", null, newer);

        assertEquals(1, db.deduplicate());
        List<PikoInstantsDb.SavedInstant> saved = db.getAll();
        assertEquals(1, saved.size());
        assertEquals("older-longer", saved.get(0).mediaId);
        assertEquals(olderUrl, saved.get(0).imageUrl);
        assertEquals("dana", saved.get(0).username);
        assertEquals("88", saved.get(0).userId);
        assertEquals("4242", saved.get(0).takenAtMillis);
        assertEquals("SHORT", saved.get(0).shortcode);
    }

    @Test
    public void emptyPlaybackCaptureDoesNotWipeExpiredRow() {
        String expiredUrl = "https://scontent-a.cdninstagram.com/v/t51/888_n.jpg?oe=1";
        db.insertOrIgnore("exp-1", "eve", "11", expiredUrl, null, false, null, null);
        db.insertOrIgnore("exp-1", "eve", "11", null, null, false, null, null);
        db.insertOrIgnore("exp-1", "eve", "11", "", "", false, null, null);

        List<PikoInstantsDb.SavedInstant> saved = db.getAll();
        assertEquals(1, saved.size());
        assertEquals(expiredUrl, saved.get(0).imageUrl);
    }

    @Test
    public void refreshingVideoUpdatesDedupKeyToPlaybackAsset() {
        long nowSec = System.currentTimeMillis() / 1000;
        String future = Long.toHexString(nowSec + 86_400);
        String thumbExpired = "https://scontent-a.cdninstagram.com/v/t51/thumb1_n.jpg?oe=1";
        String thumbFresh = "https://scontent-a.cdninstagram.com/v/t51/thumb2_n.jpg?oe=" + future;
        String videoFresh = "https://scontent-b.cdninstagram.com/v/t50/clip1.mp4?oe=" + future;

        db.insertOrIgnore("vid-1", "frank", "22", thumbExpired, null, true, null, null);
        db.insertOrIgnore("vid-1", "frank", "22", thumbFresh, videoFresh, true, 9000L, "CLIP1");
        db.insertOrIgnore("vid-2", "frank", "22", thumbFresh, videoFresh, true, 9000L, "CLIP1");

        List<PikoInstantsDb.SavedInstant> saved = db.getAll();
        assertEquals(1, saved.size());
        assertEquals("vid-1", saved.get(0).mediaId);
        assertEquals(videoFresh, saved.get(0).videoUrl);
    }

    @Test
    public void onDowngradeFromFivePreservesRows() {
        String future = Long.toHexString(System.currentTimeMillis() / 1000 + 86_400);
        db.insertOrIgnore("keep-me", "grace", "33",
                "https://scontent-a.cdninstagram.com/v/t51/keep_n.jpg?oe=" + future,
                null, false, null, null);

        db.onDowngrade(db.getWritableDatabase(), 5, 4);
        assertEquals(1, db.getAll().size());
        assertTrue(db.has("keep-me"));
    }
}
