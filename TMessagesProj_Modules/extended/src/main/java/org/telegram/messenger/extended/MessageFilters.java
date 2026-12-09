package org.telegram.messenger.extended;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONException;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The user's message filters: regular expressions whose matching messages are left out of chats.
 * They match the text or caption of others' messages, ignoring case; the user's own always show.
 */
public final class MessageFilters {

    private static volatile List<Pattern> compiled;

    private MessageFilters() {
    }

    /** The filters' expressions, in the order the user added them. */
    public static ArrayList<String> getAll() {
        final ArrayList<String> filters = new ArrayList<>();
        final String json = ExtendedSettings.messageFilters.get();
        if (TextUtils.isEmpty(json)) {
            return filters;
        }
        try {
            final JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                filters.add(array.getString(i));
            }
        } catch (JSONException e) {
            FileLog.e(e);
        }
        return filters;
    }

    public static void setAll(List<String> filters) {
        ExtendedSettings.messageFilters.set(new JSONArray(filters).toString());
        compiled = null;
    }

    /** Compiles the expression as a filter does, or returns null if it is not a valid one. */
    public static Pattern compile(String expression) {
        if (TextUtils.isEmpty(expression)) {
            return null;
        }
        try {
            return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    public static boolean hides(MessageObject message) {
        if (message == null || message.messageOwner == null || message.isOut() || !ExtendedSettings.filtersEnabled.get()) {
            return false;
        }
        final String text = message.messageOwner.message;
        if (TextUtils.isEmpty(text)) {
            return false;
        }
        for (Pattern pattern : patterns()) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private static List<Pattern> patterns() {
        List<Pattern> patterns = compiled;
        if (patterns == null) {
            patterns = new ArrayList<>();
            for (String expression : getAll()) {
                final Pattern pattern = compile(expression);
                if (pattern != null) {
                    patterns.add(pattern);
                }
            }
            compiled = patterns;
        }
        return patterns;
    }
}
