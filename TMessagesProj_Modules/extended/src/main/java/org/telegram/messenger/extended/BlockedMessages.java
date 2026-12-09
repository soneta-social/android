package org.telegram.messenger.extended;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

/** Leaves the messages of blocked users and channels out of groups and comments. */
final class BlockedMessages {

    private static final int PAGE = 100;
    // Accounts whose blocked list is being loaded. Telegram itself loads only its first page, and
    // only when the user opens the list, which also starts it over.
    private static final boolean[] loading = new boolean[UserConfig.MAX_ACCOUNT_COUNT];

    private BlockedMessages() {
    }

    /** Whether to leave the message out; call on the UI thread. */
    static boolean hides(MessageObject message) {
        if (!ExtendedSettings.hideBlocked.get() || message == null || message.messageOwner == null || message.isOut()) {
            return false;
        }
        final long dialogId = message.getDialogId();
        final long senderId = message.getFromChatId();
        if (dialogId >= 0 || senderId == 0 || senderId == dialogId) {
            return false;
        }
        final int account = message.currentAccount;
        load(account);
        return MessagesController.getInstance(account).blockePeers.indexOfKey(senderId) >= 0;
    }

    /** Loads the account's whole blocked list into Telegram's, unless it already has all of it. */
    private static void load(int account) {
        if (loading[account] || MessagesController.getInstance(account).blockedEndReached || !UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        loading[account] = true;
        loadPage(account, 0);
    }

    private static void loadPage(int account, int offset) {
        final TLRPC.TL_contacts_getBlocked req = new TLRPC.TL_contacts_getBlocked();
        req.offset = offset;
        req.limit = PAGE;
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!(response instanceof TLRPC.contacts_Blocked)) {
                // Try again the next time a message is checked.
                loading[account] = false;
                return;
            }
            final TLRPC.contacts_Blocked res = (TLRPC.contacts_Blocked) response;
            final MessagesController controller = MessagesController.getInstance(account);
            controller.putUsers(res.users, false);
            controller.putChats(res.chats, false);
            for (int i = 0; i < res.blocked.size(); i++) {
                controller.blockePeers.put(MessageObject.getPeerId(res.blocked.get(i).peer_id), 1);
            }
            if (res.blocked.size() >= PAGE) {
                loadPage(account, offset + res.blocked.size());
            } else {
                controller.totalBlockedCount = Math.max(controller.totalBlockedCount, controller.blockePeers.size());
                controller.blockedEndReached = true;
                loading[account] = false;
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.blockedUsersDidLoad);
            }
        }));
    }
}
