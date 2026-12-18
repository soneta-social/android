package org.telegram.messenger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

public class ProfileWallLinkTest {
    @Test
    public void requiresCreatorOfMatchingProfile() {
        TLRPC.ChannelParticipant creator = new TLRPC.TL_channelParticipantCreator();
        assertFalse(ProfileWallLink.isOwner(creator, 41));
        creator.peer = new TLRPC.TL_peerUser();
        creator.peer.user_id = 41;
        assertTrue(ProfileWallLink.isOwner(creator, 41));
        assertFalse(ProfileWallLink.isOwner(creator, 42));
        TLRPC.ChannelParticipant admin = new TLRPC.TL_channelParticipantAdmin();
        admin.peer = creator.peer;
        assertFalse(ProfileWallLink.isOwner(admin, 41));
    }

    @Test
    public void acceptsOneMarkedLine() {
        assertEquals("alex_wall", ProfileWallLink.parse("Wall: t.me/alex_wall"));
        assertEquals("alex_wall", ProfileWallLink.parse("Bio\r\n  WALL: https://T.me/Alex_Wall/ \r\nMore"));
    }

    @Test
    public void acceptsMarkedLinkAfterBioSentence() {
        String bio = "Android developer. Wall: t.me/example_wall";
        assertEquals("example_wall", ProfileWallLink.parse(bio));
        assertNull(ProfileWallLink.append(bio, "another_wall", 140));
        assertNull(ProfileWallLink.parse("My wall: t.me/example_wall"));
        assertNull(ProfileWallLink.parse("Android developer. t.me/example_wall"));
    }

    @Test
    public void ignoresUnmarkedAndAmbiguousLinks() {
        assertNull(ProfileWallLink.parse(null));
        assertNull(ProfileWallLink.parse("t.me/alex_wall"));
        assertNull(ProfileWallLink.parse("My wall: t.me/alex_wall"));
        assertNull(ProfileWallLink.parse("Wall: t.me/first\nWall: t.me/second"));
    }

    @Test
    public void rejectsInvitesMessageLinksAndOtherHosts() {
        assertNull(ProfileWallLink.parse("Wall: t.me/+private"));
        assertNull(ProfileWallLink.parse("Wall: t.me/alex_wall/123"));
        assertNull(ProfileWallLink.parse("Wall: https://t.me.example.org/alex_wall"));
        assertNull(ProfileWallLink.parse("Wall: t.me/12345"));
        assertNull(ProfileWallLink.parse("Wall: t.me/alex_wall?start=payload"));
    }

    @Test
    public void appendsExactlyOneLineWithoutTruncatingBio() {
        String result = "My bio\nWall: t.me/test_wall";
        assertEquals(result, ProfileWallLink.append("My bio", "test_wall", result.length()));
        assertEquals(result, ProfileWallLink.append("My bio\n", "test_wall", result.length()));
        assertNull(ProfileWallLink.append("My bio", "test_wall", result.length() - 1));
        assertEquals("Wall: t.me/test_wall", ProfileWallLink.append(null, "test_wall", 70));
        assertEquals("test_wall", ProfileWallLink.parse(result));
        assertNull(ProfileWallLink.append(result, "second_wall", 140));
        assertNull(ProfileWallLink.append(result + "\nWall: t.me/other", "third", 140));
    }

    @Test
    public void validatesNewPublicAddress() {
        assertTrue(ProfileWallLink.validAddress("alex_123"));
        assertFalse(ProfileWallLink.validAddress("12345"));
        assertFalse(ProfileWallLink.validAddress("short_"));
        assertFalse(ProfileWallLink.validAddress("abcd"));
        assertFalse(ProfileWallLink.validAddress("t.me/example"));
        assertFalse(ProfileWallLink.validAddress("abcdefghijklmnopqrstuvwxyz1234567"));
    }

    @Test
    public void removeTakesOnlyTheWallLinkOut() {
        org.junit.Assert.assertNull(ProfileWallLink.remove("Just a bio"));
        org.junit.Assert.assertNull(ProfileWallLink.remove(null));
        org.junit.Assert.assertEquals("", ProfileWallLink.remove("Wall: t.me/my_wall"));
        org.junit.Assert.assertEquals("Hello", ProfileWallLink.remove("Hello\nWall: t.me/my_wall"));
        org.junit.Assert.assertEquals("Hello\nBye", ProfileWallLink.remove("Hello\nWall: t.me/my_wall\nBye"));
        org.junit.Assert.assertEquals("Everyone can see your bio.",
                ProfileWallLink.remove("Everyone can see your bio. Wall: t.me/parzl_wall"));
    }

    @Test
    public void appendThenRemoveRestoresTheBio() {
        String bio = "Designer from Lisbon";
        String withWall = ProfileWallLink.append(bio, "my_wall", 140);
        org.junit.Assert.assertEquals("my_wall", ProfileWallLink.parse(withWall));
        org.junit.Assert.assertEquals(bio, ProfileWallLink.remove(withWall));
    }
}
