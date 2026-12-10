package org.telegram.messenger.extended;

import androidx.annotation.Nullable;

import java.util.ArrayList;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.ItemOptions;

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

    /** Adds entries, such as a ghost mode switch, to the chat list's main menu. */
    default void addMainMenuItems(BaseFragment fragment, ItemOptions options) {
    }

    /** Whether to hide the stories over the chat list. */
    default boolean hidesStories() {
        return false;
    }

    /** Whether messages show their time with seconds. */
    default boolean showsMessageSeconds() {
        return false;
    }

    /** Whether to leave Telegram Premium, Business and gifts out of Settings. */
    default boolean hidesPremiumPromos() {
        return false;
    }

    /** Whether to hide the user's own phone number on screen, as streamer mode does. */
    default boolean hidesOwnPhone() {
        return false;
    }

    /** Whether to mark messages read on the server, and voice and video messages listened to. */
    default boolean shouldSendReadReceipts(int account, long dialogId) {
        return true;
    }

    /** Whether reading a chat stays on this device; the chat menu then offers to read it on the server. */
    default boolean hidesReadReceipts(int account) {
        return false;
    }

    /** Lets the next read receipt for the dialog through, for a read the user asked for. */
    default void allowReadReceiptsOnce(int account, long dialogId) {
    }

    /** The chat menu's title for reading the chat on the server. */
    default CharSequence getMarkReadOnServerTitle() {
        return null;
    }

    /**
     * The chat menu's title for turning ghost mode off or back on in this chat, or null to leave
     * the entry out.
     */
    @Nullable
    default CharSequence getGhostExceptionTitle(int account, long dialogId) {
        return null;
    }

    /** Turns ghost mode off in the chat, or back on. */
    default void toggleGhostException(BaseFragment fragment, long dialogId) {
    }

    /** Reads the chat on the server, up to its last message. */
    default void markReadOnServer(BaseFragment fragment, long dialogId) {
    }

    /** Whether to tell the server which stories the user viewed. */
    default boolean shouldSendStoryViews(int account) {
        return true;
    }

    /** Whether to report the user online to the server. */
    default boolean shouldSendOnlineStatus(int account) {
        return true;
    }

    /**
     * The date to schedule a message the user sends now for, so that sending it does not show
     * them online, or 0 to send it at once as usual.
     */
    default int getGhostScheduleDate(int account, long dialogId) {
        return 0;
    }

    /** Whether the message was scheduled by getGhostScheduleDate rather than by the user. */
    default boolean isGhostScheduled(int account, MessageObject message) {
        return false;
    }

    /** Whether to send typing, recording and other chat actions, emoji interactions included. */
    default boolean shouldSendTyping(int account, long dialogId) {
        return true;
    }

    /**
     * The server deleted these messages: returns those to delete on this device too. The rest
     * stay in the chat, marked deleted. The dialog is 0 for messages outside channels.
     */
    default ArrayList<Integer> onMessagesDeleted(int account, long dialogId, ArrayList<Integer> ids) {
        return ids;
    }

    /** The server sent a new version of this message; it is not stored on this device yet. */
    default void onMessageEdited(int account, TLRPC.Message message) {
    }

    /**
     * Whether to keep the chat and its history on this device although the user was removed from
     * it (kicked, banned or the chat became inaccessible). Chats the user left are not kept.
     */
    default boolean keepsRemovedChat(int account, @Nullable TLRPC.Chat chat) {
        return false;
    }

    /** Tells the user, in a chat kept after their removal, that only its saved history is shown. */
    default void showRemovedChatNotice(BaseFragment fragment) {
    }

    /** The mark to show before the message's time, such as "deleted", or null. */
    @Nullable
    default String getMessageMark(MessageObject message) {
        return null;
    }

    /** The message's opacity in the chat, below 1 to fade it, as for a deleted message. */
    default float getMessageAlpha(MessageObject message) {
        return 1f;
    }

    /** The word before an edited message's time, in place of "edited", or null for the stock one. */
    @Nullable
    default String getEditedMark() {
        return null;
    }

    /** Whether to leave the message out of the chat, as the user's message filters ask. */
    default boolean hidesMessage(MessageObject message) {
        return false;
    }

    /** The peer's ID as the profile shows it, or null to leave the row out. */
    @Nullable
    default CharSequence getPeerIdText(int account, long peerId) {
        return null;
    }

    /** The label under the peer's ID in the profile. */
    default CharSequence getPeerIdTitle() {
        return null;
    }

    /** Copies the peer's ID. */
    default void copyPeerId(BaseFragment fragment, long peerId) {
    }

    /** The message menu's title for the message's details, such as its IDs, or null to leave it out. */
    @Nullable
    default CharSequence getMessageDetailsTitle(MessageObject message) {
        return null;
    }

    /** Shows the message's details. */
    default void showMessageDetails(BaseFragment fragment, MessageObject message) {
    }

    /** Whether the message has earlier versions to show. */
    default boolean hasEditHistory(MessageObject message) {
        return false;
    }

    /** The message menu's title for the edit history. */
    default CharSequence getEditHistoryTitle() {
        return null;
    }

    /** Shows the message's earlier versions. */
    default void showEditHistory(BaseFragment fragment, MessageObject message) {
    }
}
