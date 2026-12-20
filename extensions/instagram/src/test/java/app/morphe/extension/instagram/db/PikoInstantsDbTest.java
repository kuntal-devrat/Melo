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
}
