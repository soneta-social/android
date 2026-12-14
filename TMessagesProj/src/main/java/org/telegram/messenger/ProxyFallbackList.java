package org.telegram.messenger;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The list of public MTProto proxies that {@link ProxyFallbackController} falls back to.
 *
 * <p>The list is plain text: one {@code tg://proxy?server=…&port=…&secret=…} link per line, best first;
 * blank lines and lines starting with {@code #} are skipped. scripts/proxy-list/collect.py writes it.
 * Only MTProto proxies with a hexadecimal secret and an IPv4 or host name address are kept: the list
 * comes from the network, so anything else is dropped instead of being handed to tgnet.
 *
 * <p>Pure Java, so that it can be unit tested.
 */
public final class ProxyFallbackList {

    /** More than collect.py ever writes; a longer list is cut here. */
    public static final int MAX_ENTRIES = 500;

    private static final Pattern HOST = Pattern.compile("(?=.{1,253}$)[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)*");
    private static final Pattern IPV4_LIKE = Pattern.compile("[0-9.]+");
    private static final Pattern IPV4 = Pattern.compile("((25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])");
    /** A plain secret, a "dd" (random padding) one, or an "ee" (fake TLS) one with its domain. */
    private static final Pattern SECRET = Pattern.compile("[0-9a-f]{32}|dd[0-9a-f]{32}|ee[0-9a-f]{32}([0-9a-f]{2}){1,253}");

    private ProxyFallbackList() {
    }

    public static final class Entry {
        public final String host;
        public final int port;
        public final String secret;

        public Entry(String host, int port, String secret) {
            this.host = host;
            this.port = port;
            this.secret = secret;
        }

        /** The canonical link, which also serves as the entry's key. */
        public String link() {
            return "tg://proxy?server=" + host + "&port=" + port + "&secret=" + secret;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Entry && ((Entry) o).link().equals(link());
        }

        @Override
        public int hashCode() {
            return link().hashCode();
        }

        @Override
        public String toString() {
            return link();
        }
    }

    /** Parses a list, keeping its order and dropping duplicates and anything invalid. */
    public static List<Entry> parse(String text) {
        Set<Entry> entries = new LinkedHashSet<>();
        if (text == null) {
            return new ArrayList<>();
        }
        for (String line : text.split("\n")) {
            if (entries.size() >= MAX_ENTRIES) {
                break;
            }
            Entry entry = parseLink(line.trim());
            if (entry != null) {
                entries.add(entry);
            }
        }
        return new ArrayList<>(entries);
    }

    /** Parses one tg://proxy or https://t.me/proxy link, or returns null. */
    public static Entry parseLink(String link) {
        if (link == null || link.isEmpty() || link.startsWith("#")) {
            return null;
        }
        String lower = link.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("tg://proxy?") && !lower.startsWith("https://t.me/proxy?")) {
            return null;
        }
        String host = null;
        String secret = null;
        int port = 0;
        for (String pair : link.substring(link.indexOf('?') + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = pair.substring(0, eq);
            String value = decode(pair.substring(eq + 1));
            if (value == null) {
                return null;
            }
            switch (key) {
                case "server":
                    host = value.toLowerCase(Locale.ROOT);
                    break;
                case "port":
                    try {
                        port = Integer.parseInt(value);
                    } catch (NumberFormatException e) {
                        return null;
                    }
                    break;
                case "secret":
                    secret = value.toLowerCase(Locale.ROOT);
                    break;
            }
        }
        if (!isValidHost(host) || port <= 0 || port > 65535 || secret == null || !SECRET.matcher(secret).matches()) {
            return null;
        }
        return new Entry(host, port, secret);
    }

    static boolean isValidHost(String host) {
        if (host == null) {
            return false;
        }
        if (IPV4_LIKE.matcher(host).matches()) {
            return IPV4.matcher(host).matches();
        }
        return HOST.matcher(host).matches();
    }

    /**
     * The entries to try, in order: the one that worked last (if it is still listed or not, it is
     * kept), then the list's own order; entries in {@code skip} are left out.
     */
    public static List<Entry> candidates(List<Entry> list, Entry lastGood, Collection<Entry> skip) {
        List<Entry> result = new ArrayList<>();
        if (lastGood != null && !skip.contains(lastGood)) {
            result.add(lastGood);
        }
        for (Entry entry : list) {
            if (!skip.contains(entry) && !entry.equals(lastGood)) {
                result.add(entry);
            }
        }
        return result;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return null;
        }
    }
}
