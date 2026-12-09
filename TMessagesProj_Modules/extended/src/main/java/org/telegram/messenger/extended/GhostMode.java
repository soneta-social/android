package org.telegram.messenger.extended;

import android.os.SystemClock;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Set;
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
    // How far ahead a message the user sends is scheduled. The server sends it then without
    // showing the user online; a date too close to the present could already be past.
    private static final int SCHEDULE_DELAY_S = 12;
    // An album's parts are sent one by one; those that come within this long get the same date.
    private static final int SCHEDULE_REUSE_S = 3;
    // The last date handed out for each account and dialog.
    private static final ConcurrentHashMap<String, Integer> scheduleDates = new ConcurrentHashMap<>();

    // Chats where ghost mode is off, keyed by the account's user and the dialog; loaded lazily.
    private static volatile Set<String> exceptions;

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
        return until != null && until > SystemClock.elapsedRealtime() || !hidesReadReceipts() || isExcepted(account, dialogId);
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

    private static String exceptionKey(int account, long dialogId) {
        return UserConfig.getInstance(account).getClientUserId() + ":" + dialogId;
    }

    private static Set<String> exceptions() {
        Set<String> set = exceptions;
        if (set == null) {
            set = ConcurrentHashMap.newKeySet();
            final String json = ExtendedSettings.ghostExceptions.get();
            if (!json.isEmpty()) {
                try {
                    final JSONArray array = new JSONArray(json);
                    for (int i = 0; i < array.length(); i++) {
                        set.add(array.getString(i));
                    }
                } catch (JSONException ignored) {
                }
            }
            exceptions = set;
        }
        return set;
    }

    /** Whether the user turned ghost mode off in this chat. */
    static boolean isExcepted(int account, long dialogId) {
        return exceptions().contains(exceptionKey(account, dialogId));
    }

    /** Turns ghost mode off in the chat, or back on; returns whether it is now off there. */
    static synchronized boolean toggleException(int account, long dialogId) {
        final Set<String> set = exceptions();
        final String key = exceptionKey(account, dialogId);
        final boolean excepted = !set.remove(key);
        if (excepted) {
            set.add(key);
        }
        ExtendedSettings.ghostExceptions.set(new JSONArray(set).toString());
        return excepted;
    }

    /** The chats where the account's user turned ghost mode off. */
    static ArrayList<Long> getExceptions(int account) {
        final String prefix = UserConfig.getInstance(account).getClientUserId() + ":";
        final ArrayList<Long> dialogs = new ArrayList<>();
        for (String key : exceptions()) {
            if (key.startsWith(prefix)) {
                try {
                    dialogs.add(Long.parseLong(key.substring(prefix.length())));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return dialogs;
    }

    static boolean sendsScheduled() {
        return ExtendedSettings.ghostMode.get() && ExtendedSettings.ghostScheduledSend.get();
    }

    /** The date to schedule a message sent now for, or 0 to send it at once. */
    static int scheduleDate(int account, long dialogId) {
        // Secret chats cannot schedule, and a message scheduled to Saved Messages is a reminder.
        if (!sendsScheduled() || isExcepted(account, dialogId) || DialogObject.isEncryptedDialog(dialogId) || dialogId == UserConfig.getInstance(account).getClientUserId()) {
            return 0;
        }
        final int now = ConnectionsManager.getInstance(account).getCurrentTime();
        final String key = account + ":" + dialogId;
        final Integer last = scheduleDates.get(key);
        if (last != null && last - now >= SCHEDULE_DELAY_S - SCHEDULE_REUSE_S && last - now <= SCHEDULE_DELAY_S) {
            return last;
        }
        final int date = now + SCHEDULE_DELAY_S;
        scheduleDates.put(key, date);
        return date;
    }

    /** Whether ghost mode scheduled the message, rather than the user. */
    static boolean isScheduledByGhostMode(int account, MessageObject message) {
        if (message == null || !message.scheduled || message.messageOwner == null) {
            return false;
        }
        final Integer date = scheduleDates.get(account + ":" + message.getDialogId());
        return date != null && date == message.messageOwner.date;
    }

    /** Reads the chat on the server, up to its last message; false if there is nothing to read. */
    static boolean readOnServer(int account, long dialogId) {
        final MessagesController controller = MessagesController.getInstance(account);
        final TLRPC.Dialog dialog = controller.dialogs_dict.get(dialogId);
        if (dialog == null || dialog.top_message == 0 && dialog.last_message_date == 0) {
            return false;
        }
        allowReadOnce(account, dialogId);
        controller.markDialogAsRead(dialogId, dialog.top_message, dialog.top_message, dialog.last_message_date, false, 0, 0, true, 0);
        return true;
    }

    /**
     * The server shows the user online when they send a message; tell it they are offline again
     * once it has the message. In ghost mode, also read the chat on the server if the user asked to.
     */
    static void goOfflineAfterSending() {
        AndroidUtilities.runOnUIThread(() -> {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                final int account = a;
                NotificationCenter.getInstance(account).addObserver((id, accountId, args) -> {
                    if (hidesOnline()) {
                        sendOffline(account);
                    }
                    // Replying shows the user read the chat anyway: let the server know.
                    if (hidesReadReceipts() && ExtendedSettings.ghostReadOnReply.get() && args.length > 3 && args[3] instanceof Long
                            && !isExcepted(account, (Long) args[3])) {
                        readOnServer(account, (Long) args[3]);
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
