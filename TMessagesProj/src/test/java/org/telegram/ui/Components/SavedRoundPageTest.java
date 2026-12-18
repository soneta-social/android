package org.telegram.ui.Components;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class SavedRoundPageTest {
    private TLRPC.Message video(int id, boolean round) {
        TLRPC.Message message = new TLRPC.TL_message();
        message.id = id;
        message.media = new TLRPC.TL_messageMediaDocument();
        message.media.document = new TLRPC.TL_document();
        message.media.document.mime_type = "video/mp4";
        TLRPC.TL_documentAttributeVideo attribute = new TLRPC.TL_documentAttributeVideo();
        attribute.round_message = round;
        attribute.w = attribute.h = 384;
        message.media.document.attributes.add(attribute);
        return message;
    }

    @Test public void filtersOrdinaryProtectedAndExpiringVideos() {
        TLRPC.Message saved = video(8, true);
        TLRPC.Message protectedVideo = video(7, true);
        protectedVideo.noforwards = true;
        TLRPC.Message expiring = video(6, true);
        expiring.media.ttl_seconds = Integer.MAX_VALUE;
        SavedRoundPage page = new SavedRoundPage(Arrays.asList(saved, protectedVideo, expiring, video(5, false)), 0, 48);
        assertEquals(Collections.singletonList(saved), page.messages);
        assertEquals(5, page.nextOffset);
        assertTrue(page.end);
    }

    @Test public void skipsOverlapAndStopsWhenCursorDoesNotAdvance() {
        TLRPC.Message next = video(3, true);
        SavedRoundPage page = new SavedRoundPage(Arrays.asList(video(4, true), next, next), 4, 3);
        assertEquals(Collections.singletonList(next), page.messages);
        assertFalse(page.end);
        assertTrue(new SavedRoundPage(Collections.singletonList(next), page.nextOffset, 1).end);
    }

    @Test public void continuesAfterFilteredPage() {
        SavedRoundPage page = new SavedRoundPage(Collections.singletonList(video(9, false)), 0, 1);
        assertTrue(page.messages.isEmpty());
        assertFalse(page.end);
        assertEquals(9, page.nextOffset);
    }
}
