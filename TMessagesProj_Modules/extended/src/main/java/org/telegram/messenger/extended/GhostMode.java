package org.telegram.messenger.extended;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.tl.TL_account;

/**
 * Ghost mode: the user reads messages and stories, types and stays online without the server
 * telling anyone. Each part has its own switch, and the main switch turns them all on or off.
 */
final class GhostMode {

    private GhostMode() {
    }

    static boolean hidesReadReceipts() {
        return ExtendedSettings.ghostMode.get() && ExtendedSettings.ghostHideReadReceipts.get();
    }

    static boolean hidesStoryViews() {
        return ExtendedSettings.ghostMode.get() && ExtendedSettings.ghostHideStoryViews.get();
    }

    static boolean hidesOnline() {
        return ExtendedSettings.ghostMode.get() && ExtendedSettings.ghostHideOnline.get();
    }

    static boolean hidesTyping() {
        return ExtendedSettings.ghostMode.get() && ExtendedSettings.ghostHideTyping.get();
    }

    /**
     * The server shows the user online when they send a message; tell it they are offline again
     * once it has the message.
     */
    static void goOfflineAfterSending() {
        AndroidUtilities.runOnUIThread(() -> {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                final int account = a;
                NotificationCenter.getInstance(account).addObserver((id, accountId, args) -> {
                    if (hidesOnline()) {
                        sendOffline(account);
                    }
                }, NotificationCenter.messageReceivedByServer);
            }
        });
    }

    private static void sendOffline(int account) {
        if (!UserConfig.getInstance(account).isClientActivated()) {
            return;
        }
        final TL_account.updateStatus req = new TL_account.updateStatus();
        req.offline = true;
        ConnectionsManager.getInstance(account).sendRequest(req, null);
    }
}
