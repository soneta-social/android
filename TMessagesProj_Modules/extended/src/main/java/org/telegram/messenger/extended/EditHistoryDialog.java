package org.telegram.messenger.extended;

import static org.telegram.messenger.LocaleController.getString;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.graphics.Typeface;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;

import app.soneta.extended.R;

/** Shows an edited message's versions, oldest first, with the current one last. */
final class EditHistoryDialog {

    private EditHistoryDialog() {
    }

    static void show(BaseFragment fragment, MessageObject message) {
        final int account = message.currentAccount;
        final long dialogId = message.getDialogId();
        final int messageId = message.getId();
        final String currentText = message.messageOwner.message;
        Utilities.globalQueue.postRunnable(() -> {
            final ArrayList<MessageHistory.Version> versions = MessageHistory.getInstance().getVersions(account, dialogId, messageId);
            AndroidUtilities.runOnUIThread(() -> {
                if (fragment.getParentActivity() == null) {
                    return;
                }
                final SpannableStringBuilder text = new SpannableStringBuilder();
                for (MessageHistory.Version version : versions) {
                    appendVersion(text, LocaleController.formatDateAudio(version.date, true), version.text);
                }
                appendVersion(text, getString(R.string.SonetaEditHistoryCurrent), currentText);
                fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity())
                        .setTitle(getString(R.string.SonetaEditHistory))
                        .setMessage(text)
                        .setPositiveButton(getString(org.telegram.messenger.R.string.OK), null)
                        .create());
            });
        });
    }

    private static void appendVersion(SpannableStringBuilder text, String title, String body) {
        if (text.length() > 0) {
            text.append("\n\n");
        }
        final int start = text.length();
        text.append(title);
        text.setSpan(new StyleSpan(Typeface.BOLD), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append('\n').append(body == null ? "" : body);
    }
}
