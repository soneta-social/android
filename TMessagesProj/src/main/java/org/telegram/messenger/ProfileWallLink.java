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

    /**
     * The bio without its wall links. Only "Wall: t.me/…" goes: the sentence before it on the same line stays,
     * and a line left empty is removed. Null when the bio has no link.
     */
    public static String remove(String about) {
        if (!hasLink(about)) return null;
        String result = about;
        Matcher matcher;
        while ((matcher = LINK.matcher(result)).find()) {
            int start = matcher.start() + matcher.group().toLowerCase(Locale.ROOT).indexOf("wall:");
            String before = result.substring(0, start).replaceAll("[ \\t]+$", "");
            String after = result.substring(matcher.end());
            if (before.isEmpty() || before.endsWith("\n")) {
                if (after.startsWith("\n")) after = after.substring(1);
                else if (before.endsWith("\n")) before = before.substring(0, before.length() - 1);
            }
            result = before + after;
        }
        return result.trim();
    }

    public static String parse(String about) {
        if (about == null) return null;
        Matcher matcher = LINK.matcher(about);
        if (!matcher.find()) return null;
        String username = matcher.group(1).toLowerCase(Locale.ROOT);
        return matcher.find() ? null : username;
    }
}
