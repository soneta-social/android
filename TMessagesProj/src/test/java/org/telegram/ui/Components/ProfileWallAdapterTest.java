package org.telegram.ui.Components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

public class ProfileWallAdapterTest {
    @Test
    public void onlyShowsTopLevelText() {
        TLRPC.Message post = new TLRPC.TL_message();
        post.message = "Hello";
        assertTrue(ProfileWallAdapter.isWallPost(post));
        post.reply_to = new TLRPC.TL_messageReplyHeader();
        assertFalse(ProfileWallAdapter.isWallPost(post));
        post.reply_to = null;
        post.media = new TLRPC.TL_messageMediaPhoto();
        assertFalse(ProfileWallAdapter.isWallPost(post));
        assertFalse(ProfileWallAdapter.isWallPost(new TLRPC.TL_messageService()));
    }

    @Test
    public void doesNotRevealHiddenText() {
        TLRPC.Message post = new TLRPC.TL_message();
        post.message = "Spoiler";
        post.entities.add(new TLRPC.TL_messageEntitySpoiler());
        assertFalse(ProfileWallAdapter.isWallPost(post));
        post.entities.clear();
        post.restriction_reason.add(new TLRPC.RestrictionReason());
        assertFalse(ProfileWallAdapter.isWallPost(post));
    }

    @Test
    public void acceptsCaptionlessPhotosButRejectsSpoilersAndTimers() {
        TLRPC.Message post = new TLRPC.TL_message();
        post.media = new TLRPC.TL_messageMediaPhoto();
        post.media.photo = new TLRPC.TL_photo();
        post.media.photo.sizes.add(new TLRPC.TL_photoSize());
        assertTrue(ProfileWallAdapter.isWallPost(post));
        post.media.spoiler = true;
        assertFalse(ProfileWallAdapter.isWallPost(post));
        post.media.spoiler = false;
        post.media.ttl_seconds = 10;
        assertFalse(ProfileWallAdapter.isWallPost(post));
    }

    @Test
    public void acceptsCaptionlessFilesAndVideos() {
        TLRPC.Message post = new TLRPC.TL_message();
        post.media = new TLRPC.TL_messageMediaDocument();
        assertFalse(ProfileWallAdapter.isWallPost(post));
        post.media.document = new TLRPC.TL_document();
        post.media.document.attributes.add(new TLRPC.TL_documentAttributeFilename());
        assertTrue(ProfileWallAdapter.isWallPost(post));
        TLRPC.DocumentAttribute video = new TLRPC.TL_documentAttributeVideo();
        post.media.document.attributes.add(video);
        assertTrue(ProfileWallAdapter.isWallPost(post));
    }

    @Test
    public void showsStickersAndGifsButNotHiddenMediaOrStandaloneCustomEmoji() {
        TLRPC.Message post = new TLRPC.TL_message();
        post.media = new TLRPC.TL_messageMediaDocument();
        post.media.document = new TLRPC.TL_document();
        post.media.document.attributes.add(new TLRPC.TL_documentAttributeSticker());
        assertTrue(ProfileWallAdapter.isWallPost(post));
        post.media.document.attributes.clear();
        post.media.document.attributes.add(new TLRPC.TL_documentAttributeAnimated());
        assertTrue(ProfileWallAdapter.isWallPost(post));
        post.media.spoiler = true;
        assertFalse(ProfileWallAdapter.isWallPost(post));
        post.media.spoiler = false;
        post.media.document.attributes.add(new TLRPC.TL_documentAttributeCustomEmoji());
        assertFalse(ProfileWallAdapter.isWallPost(post));
    }

    @Test
    public void voiceAndRoundPostsRespectVisibilityAndExpiry() {
        TLRPC.Message post = new TLRPC.TL_message();
        post.media = new TLRPC.TL_messageMediaDocument();
        post.media.document = new TLRPC.TL_document();
        TLRPC.DocumentAttribute video = new TLRPC.TL_documentAttributeVideo();
        post.media.document.attributes.add(video);
        video.round_message = true;
        assertTrue(ProfileWallAdapter.isWallPost(post));
        post.media.ttl_seconds = Integer.MAX_VALUE;
        assertFalse(ProfileWallAdapter.isWallPost(post));
        post.media.ttl_seconds = 0;
        post.media.document.attributes.clear();
        TLRPC.DocumentAttribute audio = new TLRPC.TL_documentAttributeAudio();
        audio.voice = true;
        post.media.document.attributes.add(audio);
        assertTrue(ProfileWallAdapter.isWallPost(post));
        post.media.spoiler = true;
        assertFalse(ProfileWallAdapter.isWallPost(post));
        post.media.spoiler = false;
        post.media.ttl_seconds = 5;
        assertFalse(ProfileWallAdapter.isWallPost(post));
        post.media.ttl_seconds = 0;
        post.reply_to = new TLRPC.TL_messageReplyHeader();
        assertFalse(ProfileWallAdapter.isWallPost(post));
    }

    @Test
    public void groupAttachmentsStayOutOfTheFeedWhenTheyAreReplies() {
        for (TLRPC.MessageMedia media : new TLRPC.MessageMedia[]{new TLRPC.TL_messageMediaContact(),
                new TLRPC.TL_messageMediaPoll(), new TLRPC.TL_messageMediaToDo(), new TLRPC.TL_messageMediaGeo()}) {
            TLRPC.Message post = new TLRPC.TL_message();
            post.media = media;
            assertTrue(ProfileWallAdapter.isWallPost(post));
            post.reply_to = new TLRPC.TL_messageReplyHeader();
            assertFalse(ProfileWallAdapter.isWallPost(post));
        }
    }

    @Test
    public void togglesOnlyOwnReactionsAndRespectsLimit() {
        TLRPC.MessageReactions current = new TLRPC.TL_messageReactions();
        TLRPC.ReactionCount count = new TLRPC.TL_reactionCount();
        count.reaction = ProfileWallAdapter.toggle(null, "👍", 1).get(0);
        current.results.add(count);
        assertEquals(1, ProfileWallAdapter.toggle(current, "👍", 1).size());
        count.chosen = true;
        assertTrue(ProfileWallAdapter.toggle(current, "👍", 1).isEmpty());
        assertEquals(2, ProfileWallAdapter.toggle(current, "🔥", 2).size());
        assertEquals("🔥", ((TLRPC.TL_reactionEmoji) ProfileWallAdapter.toggle(current, "🔥", 1).get(0)).emoticon);
    }

    @Test
    public void neverSendsPaidReactionsWithEmoji() {
        TLRPC.MessageReactions current = new TLRPC.TL_messageReactions();
        TLRPC.ReactionCount count = new TLRPC.TL_reactionCount();
        count.chosen = true;
        count.reaction = new TLRPC.TL_reactionPaid();
        current.results.add(count);
        assertEquals(1, ProfileWallAdapter.toggle(current, "🔥", 3).size());
    }

    @Test
    public void customReactionsToggleByDocumentIdAndPreserveEmoji() {
        TLRPC.MessageReactions current = new TLRPC.TL_messageReactions();
        TLRPC.ReactionCount custom = new TLRPC.TL_reactionCount();
        TLRPC.TL_reactionCustomEmoji original = new TLRPC.TL_reactionCustomEmoji();
        original.document_id = 1234;
        custom.reaction = original;
        custom.chosen = true;
        current.results.add(custom);
        TLRPC.ReactionCount heart = new TLRPC.TL_reactionCount();
        heart.reaction = ProfileWallAdapter.toggle(null, "❤", 1).get(0);
        heart.chosen = true;
        current.results.add(heart);
        TLRPC.TL_reactionCustomEmoji selected = new TLRPC.TL_reactionCustomEmoji();
        selected.document_id = 1234;
        assertEquals(1, ProfileWallAdapter.toggle(current, selected, 3).size());
        assertEquals(heart.reaction, ProfileWallAdapter.toggle(current, selected, 3).get(0));
        selected.document_id = 5678;
        assertEquals(3, ProfileWallAdapter.toggle(current, selected, 3).size());
    }

    private static TLRPC.Message text(int id) {
        TLRPC.Message post = new TLRPC.TL_message();
        post.id = id;
        post.message = "Post " + id;
        return post;
    }

    private static java.util.ArrayList<TLRPC.Message> posts(int... ids) {
        java.util.ArrayList<TLRPC.Message> list = new java.util.ArrayList<>();
        for (int id : ids) list.add(text(id));
        return list;
    }

    private static String ids(java.util.List<TLRPC.Message> posts) {
        StringBuilder out = new StringBuilder();
        for (TLRPC.Message post : posts) out.append(out.length() == 0 ? "" : ",").append(post.id);
        return out.toString();
    }

    @Test
    public void unsentPostsStayOnTopAndSentOnesAreOrderedByNewest() {
        java.util.ArrayList<TLRPC.Message> list = posts(-2, 30, 20, 10);
        assertEquals(0, ProfileWallAdapter.insertIndex(list, -5));
        assertEquals(1, ProfileWallAdapter.insertIndex(list, 40));
        assertEquals(2, ProfileWallAdapter.insertIndex(list, 25));
        assertEquals(4, ProfileWallAdapter.insertIndex(list, 5));
    }

    @Test
    public void mergeAddsNewPostsAppliesEditsAndRemovesDeletedOnesInThePageRange() {
        java.util.ArrayList<TLRPC.Message> list = posts(30, 20, 10);
        TLRPC.Message edited = text(20);
        edited.message = "Edited";
        TLRPC.Message comment = text(35);
        comment.reply_to = new TLRPC.TL_messageReplyHeader();
        // The page covers ids 20..40: 30 was deleted, 10 is older than the page and stays.
        java.util.ArrayList<TLRPC.Message> page = new java.util.ArrayList<>();
        page.add(text(40));
        page.add(comment);
        page.add(edited);
        assertTrue(ProfileWallAdapter.merge(list, page, false, 10));
        assertEquals("40,20,10", ids(list));
        assertEquals("Edited", list.get(1).message);
        assertFalse(ProfileWallAdapter.merge(list, page, false, 10));
    }

    @Test
    public void mergeLeavesPostsOlderThanTheLoadedPagesToPagination() {
        java.util.ArrayList<TLRPC.Message> list = posts(50, 40);
        java.util.ArrayList<TLRPC.Message> page = new java.util.ArrayList<>(list);
        page.add(text(30));
        assertFalse(ProfileWallAdapter.merge(list, page, false, 40));
        assertEquals("50,40", ids(list));
        assertTrue(ProfileWallAdapter.merge(list, page, true, 0));
        assertEquals("50,40,30", ids(list));
    }

    @Test
    public void sentPostTakesItsServerIdOnceEvenIfTheServerCopyArrivedFirst() {
        java.util.ArrayList<TLRPC.Message> list = posts(-1, 20);
        TLRPC.Message local = list.get(0);
        list.add(1, text(25));
        assertTrue(ProfileWallAdapter.moveSent(list, -1, 25));
        assertEquals("25,20", ids(list));
        assertTrue(list.get(0) == local);
        // The sender may have changed the id already.
        local.id = 26;
        assertTrue(ProfileWallAdapter.moveSent(list, -3, 26));
        assertEquals("26,20", ids(list));
        assertFalse(ProfileWallAdapter.moveSent(list, -4, 99));
    }

    @Test
    public void newCommentsAddToTheCountAndOlderFullValuesAreIgnored() {
        TLRPC.Message post = text(1);
        TLRPC.MessageReplies added = new TLRPC.TL_messageReplies();
        added.replies = 2;
        ProfileWallAdapter.applyReplies(post, added, true);
        assertEquals(2, post.replies.replies);
        TLRPC.MessageReplies full = new TLRPC.TL_messageReplies();
        full.replies = 7;
        full.replies_pts = 5;
        ProfileWallAdapter.applyReplies(post, full, false);
        assertEquals(7, post.replies.replies);
        TLRPC.MessageReplies stale = new TLRPC.TL_messageReplies();
        stale.replies = 1;
        stale.replies_pts = 4;
        ProfileWallAdapter.applyReplies(post, stale, false);
        assertEquals(7, post.replies.replies);
    }
}
