package org.telegram.ui;

import static org.junit.Assert.*;

import org.json.JSONException;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class ReadLaterEntryTest {
    private final ReadLaterEntry post = new ReadLaterEntry(-4000000000L, 12, 100L, "Канал", "Текст\n«Привет» 🌱", false);

    @Test public void readStateSurvivesReloadWithoutChangingSource() throws JSONException {
        ReadLaterEntry saved = ReadLaterEntry.decode(post.withRead(true).encode());
        assertTrue(saved.read);
        assertFalse(post.read);
        assertEquals(post.key(), saved.key());
        assertEquals(post.savedAt, saved.savedAt);
        assertEquals(post.title, saved.title);
        assertEquals(post.text, saved.text);
        assertFalse(saved.withRead(false).read);
    }

    @Test public void sameMessageIdInDifferentChatsHasDistinctKeys() {
        assertNotEquals(post.key(), ReadLaterEntry.key(4000000000L, 12));
    }

    @Test public void unreadFirstAndNewestFirstWithinSection() {
        ReadLaterEntry newer = new ReadLaterEntry(3, 12, 200L, "Chat", "Hello", false);
        ReadLaterEntry read = newer.withRead(true);
        List<ReadLaterEntry> entries = Arrays.asList(read, post, newer);
        Collections.sort(entries);
        assertEquals(Arrays.asList(newer, post, read), entries);
    }

    @Test(expected = JSONException.class) public void incompleteEntryIsRejected() throws JSONException {
        ReadLaterEntry.decode("{}");
    }

    @Test public void legacyPostOpensAtStartWithoutFormatting() throws JSONException {
        org.json.JSONObject data = new org.json.JSONObject(post.encode());
        data.remove("ranges");
        data.remove("position");
        ReadLaterEntry saved = ReadLaterEntry.decode(data.toString());
        assertEquals(0, saved.position);
        assertTrue(saved.ranges.isEmpty());
        assertEquals(post.text, saved.maskedText());
    }

    @Test public void positionAndStylesSurviveMarkingUnread() throws JSONException {
        ReadLaterEntry formatted = new ReadLaterEntry(1, 2, 3, "Title", "🌱 one two", true, 0,
                Arrays.asList(new ReadLaterEntry.Range("bold", 3, 3), new ReadLaterEntry.Range("spoiler", 7, 3)));
        ReadLaterEntry saved = ReadLaterEntry.decode(formatted.withPosition(7).withRead(false).encode());
        assertEquals(7, saved.position);
        assertEquals("🌱 one ●●●", saved.maskedText());
        assertEquals("🌱 one two", saved.text);
        assertEquals("bold", saved.ranges.get(0).style);
        assertEquals(2, saved.ranges.size());
    }

    @Test public void invalidOffsetsCannotEscapeText() {
        ReadLaterEntry invalid = new ReadLaterEntry(1, 2, 3, "Title", "abc", false, 10,
                Arrays.asList(new ReadLaterEntry.Range("bold", -1, 2),
                        new ReadLaterEntry.Range("italic", Integer.MAX_VALUE, 2),
                        new ReadLaterEntry.Range("code", 0, 0)));
        assertTrue(invalid.ranges.isEmpty());
        assertEquals(3, invalid.position);
        assertEquals(0, invalid.withPosition(-1).position);
    }
}
