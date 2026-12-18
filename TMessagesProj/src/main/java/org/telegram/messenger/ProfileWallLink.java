package org.telegram.messenger;

import org.telegram.tgnet.TLRPC;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ProfileWallLink {
    private static final Pattern LINK = Pattern.compile(
            "(?im)(?:^|[.!?][ \\t]+)[ \\t]*wall:[ \\t]*(?:https?://)?t\\.me/([a-z][a-z0-9_]{0,31})/?[ \\t]*$");

    private ProfileWallLink() {}

    public static boolean isOwner(TLRPC.ChannelParticipant participant, long userId) {
        return userId > 0 && participant instanceof TLRPC.TL_channelParticipantCreator &&
                participant.peer != null && participant.peer.user_id == userId;
    }

    public static boolean hasLink(String about) {
        return about != null && LINK.matcher(about).find();
    }

    public static boolean validAddress(String username) {
        return username != null && username.matches("[A-Za-z][A-Za-z0-9_]{3,30}[A-Za-z0-9]");
    }

    public static String append(String about, String username, int limit) {
        if (!validAddress(username) || hasLink(about)) return null;
        String prefix = about == null || about.isEmpty() ? "" : about + (about.endsWith("\n") ? "" : "\n");
        String result = prefix + "Wall: t.me/" + username;
        return result.length() <= limit ? result : null;
    }

    public static String parse(String about) {
        if (about == null) return null;
        Matcher matcher = LINK.matcher(about);
        if (!matcher.find()) return null;
        String username = matcher.group(1).toLowerCase(Locale.ROOT);
        return matcher.find() ? null : username;
    }
}
