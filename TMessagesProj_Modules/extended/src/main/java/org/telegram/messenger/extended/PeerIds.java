package org.telegram.messenger.extended;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;

import java.util.ArrayList;

import app.soneta.extended.R;

/** Shows the IDs of users, chats and messages, and copies them. */
final class PeerIds {

    private PeerIds() {
    }

    /**
     * The peer's ID as bots and the Bot API know it: users as they are, channels and supergroups
     * with -100 before their ID, basic groups negative.
     */
    static String format(int account, long peerId) {
        if (peerId >= 0) {
            return Long.toString(peerId);
        }
        final TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-peerId);
        return ChatObject.isChannel(chat) ? "-100" + (-peerId) : Long.toString(peerId);
    }

    static void copy(BaseFragment fragment, String id) {
        AndroidUtilities.addToClipboard(id);
        BulletinFactory.of(fragment).createCopyBulletin(getString(R.string.SonetaIdCopied)).show();
    }

    static void showDetails(BaseFragment fragment, MessageObject message) {
        if (fragment.getParentActivity() == null || message == null || message.messageOwner == null) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        final ArrayList<CharSequence> rows = new ArrayList<>();
        final ArrayList<String> values = new ArrayList<>();
        add(rows, values, getString(R.string.SonetaMessageId), Integer.toString(message.getId()));
        add(rows, values, getString(R.string.SonetaChatId), format(account, message.getDialogId()));
        final long senderId = message.getFromChatId();
        if (senderId != 0 && senderId != message.getDialogId()) {
            add(rows, values, getString(R.string.SonetaSenderId), format(account, senderId));
        }
        final TLRPC.MessageFwdHeader fwd = message.messageOwner.fwd_from;
        if (fwd != null && fwd.from_id != null) {
            add(rows, values, getString(R.string.SonetaForwardedFromId), format(account, MessageObject.getPeerId(fwd.from_id)));
        }
        add(rows, values, getString(R.string.SonetaMessageDate), LocaleController.formatDateAudio(message.messageOwner.date, false));
        final AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getParentActivity(), fragment.getResourceProvider());
        builder.setTitle(getString(R.string.SonetaMessageDetails));
        builder.setItems(rows.toArray(new CharSequence[0]), (dialog, which) -> copy(fragment, values.get(which)));
        builder.setPositiveButton(getString(org.telegram.messenger.R.string.Close), null);
        fragment.showDialog(builder.create());
    }

    private static void add(ArrayList<CharSequence> rows, ArrayList<String> values, String title, String value) {
        rows.add(title + ": " + value);
        values.add(value);
    }
}
