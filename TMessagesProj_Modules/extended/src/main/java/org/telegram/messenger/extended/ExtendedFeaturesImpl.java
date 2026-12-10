package org.telegram.messenger.extended;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;

import java.util.ArrayList;

import app.soneta.extended.R;

/** The standalone APK's ExtendedFeatures. */
public class ExtendedFeaturesImpl implements ExtendedFeatures {

    /** How opaque a message kept after its deletion is drawn. */
    private static final float DELETED_MESSAGE_ALPHA = 0.5f;

    public ExtendedFeaturesImpl() {
        GhostMode.goOfflineAfterSending();
        MessageHistory.getInstance();
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public CharSequence getSettingsTitle() {
        return getString(R.string.SonetaExtended);
    }

    @Override
    public CharSequence getSettingsSubtitle() {
        return getString(R.string.SonetaExtendedInfo);
    }

    @Override
    public BaseFragment createSettingsFragment() {
        return new ExtendedSettingsActivity();
    }

    @Override
    public void addMainMenuItems(BaseFragment fragment, ItemOptions options) {
        if (streamerMode()) {
            return;
        }
        options.addChecked(ExtendedSettings.ghostMode.get(), org.telegram.messenger.R.drawable.msg_stories_stealth, getString(R.string.SonetaGhostMode), () -> {
            final boolean enabled = ExtendedSettings.ghostMode.toggle();
            BulletinFactory.of(fragment).createSimpleBulletin(org.telegram.messenger.R.raw.chats_infotip,
                getString(enabled ? R.string.SonetaGhostModeOn : R.string.SonetaGhostModeOff)).show();
        }, () -> fragment.presentFragment(new ExtendedSettingsActivity()));
        options.add(org.telegram.messenger.R.drawable.msg_screencast, getString(R.string.SonetaStreamerMode), () -> {
            ExtendedSettings.streamerMode.toggle();
            BulletinFactory.of(fragment).createSimpleBulletin(org.telegram.messenger.R.raw.chats_infotip, getString(R.string.SonetaStreamerModeOn)).show();
        });
    }

    @Override
    public boolean hidesStories() {
        return ExtendedSettings.hideStories.get();
    }

    @Override
    public boolean showsMessageSeconds() {
        return ExtendedSettings.messageSeconds.get();
    }

    @Override
    public boolean hidesPremiumPromos() {
        return ExtendedSettings.hidePremium.get();
    }

    @Override
    public boolean hidesOwnPhone() {
        return streamerMode();
    }

    private static boolean streamerMode() {
        return ExtendedSettings.streamerMode.get();
    }

    @Override
    public boolean shouldSendReadReceipts(int account, long dialogId) {
        return GhostMode.sendsReadReceipt(account, dialogId);
    }

    @Override
    public boolean hidesReadReceipts(int account) {
        return GhostMode.hidesReadReceipts() && !streamerMode();
    }

    @Override
    public void allowReadReceiptsOnce(int account, long dialogId) {
        GhostMode.allowReadOnce(account, dialogId);
    }

    @Override
    public CharSequence getMarkReadOnServerTitle() {
        return getString(R.string.SonetaMarkReadOnServer);
    }

    @Override
    public void markReadOnServer(BaseFragment fragment, long dialogId) {
        if (!GhostMode.readOnServer(fragment.getCurrentAccount(), dialogId)) {
            return;
        }
        BulletinFactory.of(fragment).createSimpleBulletin(org.telegram.messenger.R.raw.chats_infotip, getString(R.string.SonetaMarkedReadOnServer)).show();
    }

    @Override
    public CharSequence getGhostExceptionTitle(int account, long dialogId) {
        if (!ExtendedSettings.ghostMode.get() || streamerMode()) {
            return null;
        }
        return getString(GhostMode.isExcepted(account, dialogId) ? R.string.SonetaGhostExceptionRemove : R.string.SonetaGhostExceptionAdd);
    }

    @Override
    public void toggleGhostException(BaseFragment fragment, long dialogId) {
        final boolean excepted = GhostMode.toggleException(fragment.getCurrentAccount(), dialogId);
        BulletinFactory.of(fragment).createSimpleBulletin(org.telegram.messenger.R.raw.chats_infotip,
            getString(excepted ? R.string.SonetaGhostExceptionAdded : R.string.SonetaGhostExceptionRemoved)).show();
    }

    @Override
    public boolean shouldSendStoryViews(int account) {
        return !GhostMode.hidesStoryViews();
    }

    @Override
    public boolean shouldSendOnlineStatus(int account) {
        return !GhostMode.hidesOnline();
    }

    @Override
    public int getGhostScheduleDate(int account, long dialogId) {
        return GhostMode.scheduleDate(account, dialogId);
    }

    @Override
    public boolean isGhostScheduled(int account, MessageObject message) {
        return GhostMode.isScheduledByGhostMode(account, message);
    }

    @Override
    public boolean shouldSendTyping(int account, long dialogId) {
        return !GhostMode.hidesTyping() || GhostMode.isExcepted(account, dialogId);
    }

    @Override
    public ArrayList<Integer> onMessagesDeleted(int account, long dialogId, ArrayList<Integer> ids) {
        if (!ExtendedSettings.keepDeletedMessages.get() || ids == null || ids.isEmpty()) {
            return ids;
        }
        MessageHistory.getInstance().keepDeleted(account, dialogId, ids);
        return new ArrayList<>();
    }

    @Override
    public void onMessageEdited(int account, TLRPC.Message message) {
        if (ExtendedSettings.keepEditHistory.get()) {
            MessageHistory.getInstance().keepEarlierVersion(account, message);
        }
    }

    @Override
    public String getMessageMark(MessageObject message) {
        if (streamerMode()) {
            return null;
        }
        if (message == null || !MessageHistory.getInstance().isDeleted(message)) {
            return null;
        }
        return deletedMark();
    }

    @Override
    public boolean keepsRemovedChat(int account, TLRPC.Chat chat) {
        return ExtendedSettings.keepRemovedChats.get() && chat != null && !chat.deactivated && chat.migrated_to == null
            && (chat instanceof TLRPC.TL_channelForbidden || chat instanceof TLRPC.TL_chatForbidden || chat.kicked);
    }

    @Override
    public void showRemovedChatNotice(BaseFragment fragment) {
        BulletinFactory.of(fragment).createSimpleBulletin(org.telegram.messenger.R.raw.chats_infotip, getString(R.string.SonetaRemovedChatNotice)).show();
    }

    @Override
    public float getMessageAlpha(MessageObject message) {
        if (streamerMode()) {
            return 1f;
        }
        return message != null && MessageHistory.getInstance().isDeleted(message) ? DELETED_MESSAGE_ALPHA : 1f;
    }

    @Override
    public String getEditedMark() {
        if (streamerMode()) {
            return null;
        }
        final String mark = ExtendedSettings.editedMark.get();
        return mark.isEmpty() ? null : mark;
    }

    @Override
    public CharSequence getPeerIdText(int account, long peerId) {
        return ExtendedSettings.showIds.get() && !streamerMode() && peerId != 0 ? PeerIds.format(account, peerId) : null;
    }

    @Override
    public CharSequence getPeerIdTitle() {
        return getString(R.string.SonetaId);
    }

    @Override
    public void copyPeerId(BaseFragment fragment, long peerId) {
        PeerIds.copy(fragment, PeerIds.format(fragment.getCurrentAccount(), peerId));
    }

    @Override
    public CharSequence getMessageDetailsTitle(MessageObject message) {
        return ExtendedSettings.showIds.get() && !streamerMode() && message != null && message.getId() > 0 ? getString(R.string.SonetaMessageDetails) : null;
    }

    @Override
    public void showMessageDetails(BaseFragment fragment, MessageObject message) {
        PeerIds.showDetails(fragment, message);
    }

    @Override
    public boolean hidesMessage(MessageObject message) {
        return MessageFilters.hides(message) || BlockedMessages.hides(message);
    }

    /** The word for deleted messages, the user's or the stock one. */
    static String deletedMark() {
        final String mark = ExtendedSettings.deletedMark.get();
        return mark.isEmpty() ? getString(R.string.SonetaDeletedMark) : mark;
    }

    /** The word for edited messages, the user's or the stock one. */
    static String editedMark() {
        final String mark = ExtendedSettings.editedMark.get();
        return mark.isEmpty() ? getString(org.telegram.messenger.R.string.EditedMessage) : mark;
    }

    @Override
    public boolean hasEditHistory(MessageObject message) {
        if (streamerMode()) {
            return false;
        }
        return message != null && MessageHistory.getInstance().hasEdits(message);
    }

    @Override
    public CharSequence getEditHistoryTitle() {
        return getString(R.string.SonetaEditHistory);
    }

    @Override
    public void showEditHistory(BaseFragment fragment, MessageObject message) {
        EditHistoryDialog.show(fragment, message);
    }
}
