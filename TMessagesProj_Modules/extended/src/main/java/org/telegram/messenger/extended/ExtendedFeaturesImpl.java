package org.telegram.messenger.extended;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;

import java.util.ArrayList;

import app.soneta.extended.R;

/** The standalone APK's ExtendedFeatures. */
public class ExtendedFeaturesImpl implements ExtendedFeatures {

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
    public boolean shouldSendReadReceipts(int account, long dialogId) {
        return GhostMode.sendsReadReceipt(account, dialogId);
    }

    @Override
    public boolean hidesReadReceipts(int account) {
        return GhostMode.hidesReadReceipts();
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
        final int account = fragment.getCurrentAccount();
        final MessagesController controller = MessagesController.getInstance(account);
        final TLRPC.Dialog dialog = controller.dialogs_dict.get(dialogId);
        if (dialog == null || dialog.top_message == 0 && dialog.last_message_date == 0) {
            return;
        }
        GhostMode.allowReadOnce(account, dialogId);
        controller.markDialogAsRead(dialogId, dialog.top_message, dialog.top_message, dialog.last_message_date, false, 0, 0, true, 0);
        BulletinFactory.of(fragment).createSimpleBulletin(org.telegram.messenger.R.raw.chats_infotip, getString(R.string.SonetaMarkedReadOnServer)).show();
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
    public boolean shouldSendTyping(int account, long dialogId) {
        return !GhostMode.hidesTyping();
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
        if (message == null || !MessageHistory.getInstance().isDeleted(message)) {
            return null;
        }
        return getString(R.string.SonetaDeletedMark);
    }

    @Override
    public boolean hasEditHistory(MessageObject message) {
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
