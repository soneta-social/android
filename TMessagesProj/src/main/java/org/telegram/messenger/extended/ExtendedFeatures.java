package org.telegram.messenger.extended;

import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.ui.ActionBar.BaseFragment;

/**
 * Features that only the standalone APK ships (ghost mode, keeping deleted messages and the like).
 *
 * The core calls these hooks and nothing else: the implementation lives in the
 * TMessagesProj_Modules/extended module, which only TMessagesProj_AppStandalone depends on, so the
 * Google Play build has none of that code. There every hook keeps its default and behaves as
 * stock Telegram does.
 *
 * Add a hook as a default method that returns the stock behaviour, then override it in
 * ExtendedFeaturesImpl.
 */
public interface ExtendedFeatures {

    ExtendedFeatures NONE = new ExtendedFeatures() {};

    static ExtendedFeatures get() {
        return ApplicationLoader.getExtendedFeatures();
    }

    /** Whether this build has the extended features at all; false in the Google Play build. */
    default boolean isAvailable() {
        return false;
    }

    /** The title of the extended features' entry in Settings; shown when isAvailable(). */
    default CharSequence getSettingsTitle() {
        return null;
    }

    /** The subtitle of the extended features' entry in Settings. */
    default CharSequence getSettingsSubtitle() {
        return null;
    }

    /** The screen the Settings entry opens. */
    @Nullable
    default BaseFragment createSettingsFragment() {
        return null;
    }

    /** Whether to mark messages read on the server, and voice and video messages listened to. */
    default boolean shouldSendReadReceipts(int account, long dialogId) {
        return true;
    }

    /** Whether to tell the server which stories the user viewed. */
    default boolean shouldSendStoryViews(int account) {
        return true;
    }

    /** Whether to report the user online to the server. */
    default boolean shouldSendOnlineStatus(int account) {
        return true;
    }

    /** Whether to send typing, recording and other chat actions, emoji interactions included. */
    default boolean shouldSendTyping(int account, long dialogId) {
        return true;
    }

    /** Whether to keep a message locally when the server deletes it. */
    default boolean shouldKeepDeletedMessages(int account, long dialogId) {
        return false;
    }
}
