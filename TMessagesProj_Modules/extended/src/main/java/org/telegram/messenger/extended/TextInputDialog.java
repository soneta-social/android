package org.telegram.messenger.extended;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.LayoutHelper;

/** A dialog that asks for one line of text. */
final class TextInputDialog {

    interface Validator {
        /** Returns whether the text will do; the dialog stays open and shakes when it won't. */
        boolean accepts(String text);
    }

    interface Callback {
        void onDone(String text);
    }

    private TextInputDialog() {
    }

    /**
     * Shows the dialog. With a delete action it also offers a red Delete button; with
     * allowEmpty an empty text is accepted, as for restoring a default.
     */
    static void show(BaseFragment fragment, CharSequence title, CharSequence info, String text, boolean allowEmpty, Validator validator, Callback onDone, Runnable onDelete) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        final Context context = fragment.getParentActivity();
        final AlertsCreator.ThemedCursorEditText editText = new AlertsCreator.ThemedCursorEditText(context);
        editText.setBackground(null);
        ThemeBind.lineColors(editText, Theme.key_dialogInputField, Theme.key_dialogInputFieldActivated, Theme.key_text_RedBold);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        ThemeBind.textColor(editText, Theme.key_dialogTextBlack);
        editText.setSingleLine(true);
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setGravity(Gravity.LEFT | Gravity.TOP);
        editText.setImeOptions(EditorInfo.IME_ACTION_DONE);
        editText.setCursorColorKey(Theme.key_windowBackgroundWhiteBlackText, null);
        editText.setCursorSize(dp(20));
        editText.setCursorWidth(1.5f);
        editText.setPadding(0, dp(4), 0, 0);
        editText.setText(text);
        editText.setSelection(editText.length());

        final LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        if (info != null) {
            final TextView infoView = new TextView(context);
            infoView.setText(info);
            infoView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            infoView.setPadding(dp(23), dp(12), dp(23), dp(6));
            ThemeBind.textColor(infoView, Theme.key_dialogTextBlack);
            layout.addView(infoView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        }
        layout.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, Gravity.TOP | Gravity.LEFT, 24, 6, 24, 0));

        final AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(title);
        builder.setView(layout);
        builder.setPositiveButton(getString(org.telegram.messenger.R.string.Save), (dialog, which) -> {});
        builder.setNegativeButton(getString(org.telegram.messenger.R.string.Cancel), null);
        if (onDelete != null) {
            builder.setNeutralButton(getString(org.telegram.messenger.R.string.Delete), (dialog, which) -> onDelete.run());
        }
        final AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        }));
        fragment.showDialog(dialog);
        if (onDelete != null) {
            final TextView deleteButton = (TextView) dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (deleteButton != null) {
                deleteButton.setTextColor(Theme.getColor(Theme.key_text_RedBold));
            }
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final String value = editText.getText().toString().trim();
            if (value.isEmpty() && !allowEmpty || !value.isEmpty() && validator != null && !validator.accepts(value)) {
                AndroidUtilities.shakeView(editText);
                return;
            }
            AndroidUtilities.hideKeyboard(editText);
            dialog.dismiss();
            onDone.onDone(value);
        });
    }
}
