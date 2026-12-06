package org.telegram.messenger;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Soneta: rebrands cloud langpack strings, replacing "Telegram" with "Soneta" as they are loaded.
 * Left as is: names of the network's services (Telegram Premium, Passport, Stars, Ads, ...),
 * strings about the official clients, URLs and usernames, and inflected forms ("Telegramie").
 */
public final class SonetaBranding {

    public static final String BRAND = "Soneta";

    private SonetaBranding() {
    }

    // Strings that must keep saying "Telegram": they are about the official apps.
    private static final Set<String> KEEP_KEYS = new HashSet<>(Arrays.asList(
            "SessionsListInfo",
            "SubscribeToPremiumOfficialAppNeededDescription",
            "ProfileUnofficialSecurityRisk"
    ));

    // "Telegram" and common transliterations as a whole word, not part of a URL or username,
    // and not followed by the name of one of the network's services.
    // No UNICODE_CHARACTER_CLASS: Android's (ICU) regex rejects it, and its \p{L} and \b are Unicode already.
    private static final Pattern NAME = Pattern.compile(
            "(?<![\\p{L}\\p{N}_@/.:-])(Telegram|Телеграмм?|تيليجرام|تلگرام|טלגרם|텔레그램|テレグラム|电报)(?![\\p{L}\\p{N}_])"
                    + "(?![\\s\\u00A0]*(Premium|Passport|Stars?|Ads?|Business|Gifts?|Support|FAQ|Desktop|Web|Terms|Team|Gateway|X|Anti-Spam|Wallet)\\b)");

    /** Returns a copy of a cloud langpack with the app name replaced. */
    public static HashMap<String, String> rebrand(HashMap<String, String> values) {
        final HashMap<String, String> result = new HashMap<>(values);
        for (Map.Entry<String, String> entry : result.entrySet()) {
            final String value = entry.getValue();
            if (value == null || KEEP_KEYS.contains(baseKey(entry.getKey()))) {
                continue;
            }
            final Matcher matcher = NAME.matcher(value);
            if (matcher.find()) {
                entry.setValue(matcher.replaceAll(BRAND));
            }
        }
        return result;
    }

    // Plural forms are stored as Key_one, Key_other, ...
    private static String baseKey(String key) {
        if (key == null) return null;
        final int i = key.lastIndexOf('_');
        if (i > 0) {
            final String suffix = key.substring(i + 1);
            if (suffix.equals("zero") || suffix.equals("one") || suffix.equals("two") || suffix.equals("few") || suffix.equals("many") || suffix.equals("other")) {
                return key.substring(0, i);
            }
        }
        return key;
    }
}
