package org.telegram.messenger.extended;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;

/** The extended features' settings, shared by all accounts. */
public final class ExtendedSettings {

    public static final Setting ghostMode = new Setting("ghost_mode", false);
    public static final Setting ghostHideReadReceipts = new Setting("ghost_hide_read_receipts", true);
    public static final Setting ghostHideStoryViews = new Setting("ghost_hide_story_views", true);
    public static final Setting ghostHideOnline = new Setting("ghost_hide_online", true);
    public static final Setting ghostHideTyping = new Setting("ghost_hide_typing", true);
    public static final Setting keepDeletedMessages = new Setting("keep_deleted_messages", true);
    public static final Setting keepEditHistory = new Setting("keep_edit_history", true);

    private ExtendedSettings() {
    }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("soneta_extended", Context.MODE_PRIVATE);
    }

    public static final class Setting {
        private final String key;
        private final boolean defaultValue;
        private volatile Boolean value;

        private Setting(String key, boolean defaultValue) {
            this.key = key;
            this.defaultValue = defaultValue;
        }

        public boolean get() {
            Boolean value = this.value;
            if (value == null) {
                value = this.value = preferences().getBoolean(key, defaultValue);
            }
            return value;
        }

        public boolean toggle() {
            final boolean value = !get();
            this.value = value;
            preferences().edit().putBoolean(key, value).apply();
            return value;
        }
    }
}
