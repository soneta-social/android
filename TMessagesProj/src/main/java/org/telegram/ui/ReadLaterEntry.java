package org.telegram.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ReadLaterEntry implements Comparable<ReadLaterEntry> {
    final long dialogId;
    final int messageId;
    final long savedAt;
    final String title;
    final String text;
    final boolean read;
    final int position;
    final List<Range> ranges;

    static final class Range {
        final String style;
        final int start, length;

        Range(String style, int start, int length) {
            this.style = style;
            this.start = start;
            this.length = length;
        }
    }

    ReadLaterEntry(long dialogId, int messageId, long savedAt, String title, String text, boolean read) {
        this(dialogId, messageId, savedAt, title, text, read, 0, Collections.emptyList());
    }

    ReadLaterEntry(long dialogId, int messageId, long savedAt, String title, String text,
                   boolean read, int position, List<Range> ranges) {
        this.position = Math.min(text.length(), Math.max(0, position));
        ArrayList<Range> valid = new ArrayList<>();
        for (Range range : ranges) {
            if (range.start >= 0 && range.length > 0 && range.start <= text.length() - range.length) {
                valid.add(range);
            }
        }
        this.ranges = Collections.unmodifiableList(valid);
        this.dialogId = dialogId;
        this.messageId = messageId;
        this.savedAt = savedAt;
        this.title = title;
        this.text = text;
        this.read = read;
    }

    static String key(long dialogId, int messageId) {
        return dialogId + "_" + messageId;
    }

    String key() {
        return key(dialogId, messageId);
    }

    ReadLaterEntry withRead(boolean read) {
        return new ReadLaterEntry(dialogId, messageId, savedAt, title, text, read, position, ranges);
    }

    ReadLaterEntry withPosition(int offset) {
        return new ReadLaterEntry(dialogId, messageId, savedAt, title, text, read, offset, ranges);
    }

    String maskedText() {
        StringBuilder result = new StringBuilder(text);
        for (Range range : ranges) {
            if (!"spoiler".equals(range.style)) continue;
            for (int i = range.start; i < range.start + range.length; i++) {
                if (!Character.isWhitespace(text.charAt(i))) result.setCharAt(i, '●');
            }
        }
        return result.toString();
    }

    String encode() throws JSONException {
        JSONArray styles = new JSONArray();
        for (Range range : ranges) {
            styles.put(new JSONArray().put(range.style).put(range.start).put(range.length));
        }
        return new JSONObject().put("ranges", styles).put("position", position).put("dialog", dialogId).put("message", messageId)
                .put("savedAt", savedAt).put("title", title).put("text", text).put("read", read).toString();
    }

    static ReadLaterEntry decode(String value) throws JSONException {
        JSONObject data = new JSONObject(value);
        JSONArray styles = data.optJSONArray("ranges");
        List<Range> ranges = new ArrayList<>();
        if (styles != null) {
            for (int i = 0; i < styles.length(); i++) {
                JSONArray style = styles.optJSONArray(i);
                if (style != null) ranges.add(new Range(style.optString(0), style.optInt(1, -1), style.optInt(2)));
            }
        }
        return new ReadLaterEntry(data.getLong("dialog"), data.getInt("message"), data.getLong("savedAt"),
                data.getString("title"), data.getString("text"), data.getBoolean("read"), data.optInt("position"), ranges);
    }

    @Override
    public int compareTo(ReadLaterEntry other) {
        int section = Boolean.compare(read, other.read);
        return section != 0 ? section : Long.compare(other.savedAt, savedAt);
    }
}
