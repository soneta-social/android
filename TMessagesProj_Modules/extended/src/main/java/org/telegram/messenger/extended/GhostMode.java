package org.telegram.messenger.extended;

import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.tl.TL_account;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Ghost mode: the user reads messages and stories, types and stays online without the server
 * telling anyone. Each part has its own switch, and the main switch turns them all on or off.
 */
final class GhostMode {

    // How long a read the user asked for waits for its receipt; Telegram sends it at once.
    private static final long ALLOWED_READ_TIMEOUT_MS = 10_000;
    // Dialogs whose next read receipt goes through, keyed by account and dialog, with when it
    // stops: an allowance Telegram does not use must not let a later, hidden read through.
    private static final ConcurrentHashMap<String, Long> allowedReads = new ConcurrentHashMap<>();

    private GhostMode() {
    }

    static boolean hidesReadReceipts() {
        return ExtendedSettings.ghostMode.get() && ExtendedSettings.ghostHideReadReceipts.get();
    }

    static void allowReadOnce(int account, long dialogId) {
        if (hidesReadReceipts()) {
            allowedReads.put(account + ":" + dialogId, SystemClock.elapsedRealtime() + ALLOWED_READ_TIMEOUT_MS);
        }
    }

    /** Whether the dialog's read receipt goes to the server; uses up a read the user asked for. */
    static boolean sendsReadReceipt(int account, long dialogId) {
        final Long until = allowedReads.remove(account + ":" + dialogId);
        return until != null && until > SystemClock.elapsedRealtime() || !hidesReadReceipts();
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
