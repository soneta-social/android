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
    public static final Setting ghostReadOnReply = new Setting("ghost_read_on_reply", true);
    public static final Setting ghostScheduledSend = new Setting("ghost_scheduled_send", false);
    public static final Setting keepDeletedMessages = new Setting("keep_deleted_messages", true);
    public static final Setting keepEditHistory = new Setting("keep_edit_history", true);
    public static final Setting keepRemovedChats = new Setting("keep_removed_chats", true);
    public static final Setting hideStories = new Setting("hide_stories", false);
    public static final Setting messageSeconds = new Setting("message_seconds", false);
    public static final Setting hidePremium = new Setting("hide_premium", false);
    public static final Setting streamerMode = new Setting("streamer_mode", false);
    public static final Setting showIds = new Setting("show_ids", true);
    public static final Setting hideBlocked = new Setting("hide_blocked", false);
    public static final Setting filtersEnabled = new Setting("filters_enabled", true);
    /** Whether to look for a newer APK on GitHub by itself (see SonetaUpdater). */
    public static final Setting autoUpdateCheck = new Setting("auto_update_check", true);
    /** Chats where ghost mode is off, as a JSON array of "userId:dialogId" keys. */
    public static final TextSetting ghostExceptions = new TextSetting("ghost_exceptions");
    /** The filters' regular expressions, as a JSON array. */
    public static final TextSetting messageFilters = new TextSetting("message_filters");
    /** The word for deleted messages; empty for the stock one. */
    public static final TextSetting deletedMark = new TextSetting("deleted_mark");
    /** The word for edited messages; empty for the stock one. */
    public static final TextSetting editedMark = new TextSetting("edited_mark");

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

    public static final class TextSetting {
        private final String key;
        private volatile String value;

        private TextSetting(String key) {
            this.key = key;
        }

        public String get() {
            String value = this.value;
            if (value == null) {
                value = this.value = preferences().getString(key, "");
            }
            return value;
        }

        public void set(String value) {
            this.value = value == null ? "" : value;
            preferences().edit().putString(key, this.value).apply();
        }
    }
}
