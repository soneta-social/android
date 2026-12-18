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
}
