package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.DialogsActivity;
import org.telegram.ui.ProfileActivity;

/** The editor belongs to the wall, not to a recycled list row. */
final class ProfileWallComposer extends LinearLayout {
    static final int HEIGHT = 56;
    private final Theme.ResourcesProvider colors;
    private final ProfileWallAdapter adapter;
    private final EditTextEmoji editor;
    private final EditTextCaption input;
    private final ImageView attach, send;
    private final TextView openGroup;
    private final LinearLayout row;
    private Uri photo;

    ProfileWallComposer(BaseFragment profile, ProfileWallAdapter adapter, Theme.ResourcesProvider colors, int maxLength) {
        super(profile.getContext());
        this.adapter = adapter;
        this.colors = colors;
        Context context = getContext();
        setGravity(Gravity.CENTER);
        setPadding(dp(8), dp(4), dp(8), dp(4));
        int background = color(Theme.key_chat_messagePanelBackground);
        row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Theme.createRoundRectDrawable(dp(24), background));
        addView(row, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);

        attach = button(R.drawable.input_attach, Theme.key_chat_messagePanelIcons, R.string.AttachPhoto);
        attach.setOnClickListener(v -> {
            if (photo == null) adapter.pickPhoto();
            else setPhoto(null, null);
        });
        attach.setOnLongClickListener(v -> {
            if (photo != null) return false;
            adapter.pickSystemPhoto();
            return true;
        });

        // Use the chat editor's spans, formatting toolbar and emoji keyboard. The panel lives
        // on the profile root so it is not clipped to the height of the pinned composer.
        editor = new EditTextEmoji(context, (SizeNotifierFrameLayout) profile.getFragmentView(),
                profile, EditTextEmoji.STYLE_DIALOG, false, colors) {
            @Override
            protected void onEmojiKeyboardUpdate() {
                if (getEmojiView() == null) return;
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) getEmojiView().getLayoutParams();
                params.gravity = Gravity.BOTTOM;
                params.bottomMargin = profile instanceof ProfileActivity && ((ProfileActivity) profile).hasMainTabs
                        ? dp(DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS) : 0;
                getEmojiView().setLayoutParams(params);
            }
        };
        editor.includeNavigationBar = true;
        editor.onResume();
        input = editor.getEditText();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMaxLines(2);
        input.setAllowTextEntitiesIntersection(true);
        input.setOnFocusChangeListener((v, focused) -> {
            if (focused) adapter.focusComposer();
        });
        input.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        input.setTextSize(17);
        input.setTextColor(color(Theme.key_chat_messagePanelText));
        input.setHintTextColor(color(Theme.key_chat_messagePanelHint));
        input.setCursorColor(color(Theme.key_chat_messagePanelCursor));
        input.setHint(getString(R.string.Message));
        input.setPadding(0, 0, 0, 0);
        row.addView(editor, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));

        send = button(R.drawable.ic_send, Theme.key_chat_messagePanelSend, R.string.Send);
        send.setOnClickListener(v -> send(true));
        send.setOnLongClickListener(v -> {
            ItemOptions.makeOptions(profile, send)
                    .add(R.drawable.msg_silent, getString(R.string.SendWithoutSound), () -> send(false))
                    .show();
            return true;
        });
        input.setOnKeyListener((v, key, event) -> {
            if (key != KeyEvent.KEYCODE_ENTER || event.isShiftPressed() ||
                    !event.isCtrlPressed() && !MessagesController.getGlobalMainSettings().getBoolean("send_by_enter", false)) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) send(true);
            return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) { updateSend(); }
        });
        updateSend();

        openGroup = new TextView(context);
        openGroup.setBackground(Theme.createRoundRectDrawable(dp(24), background));
        openGroup.setGravity(Gravity.CENTER);
        openGroup.setTextColor(color(Theme.key_chat_messagePanelSend));
        openGroup.setTextSize(16);
        openGroup.setText(getString(R.string.OpenGroup2));
        openGroup.setOnClickListener(v -> adapter.openGroup(null));
        addView(openGroup, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
    }

    private int color(int key) {
        return Theme.getColor(key, colors);
    }

    private ImageView button(int icon, int tint, int description) {
        ImageView button = new ImageView(getContext());
        button.setImageResource(icon);
        button.setColorFilter(color(tint));
        button.setContentDescription(getString(description));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setBackground(Theme.createSelectorDrawable(color(Theme.key_listSelector), 1));
        row.addView(button, dp(48), dp(48));
        return button;
    }

    private void updateSend() {
        boolean enabled = photo != null || AndroidUtilities.getTrimmedString(input.getText()).length() > 0;
        send.setEnabled(enabled);
        send.setAlpha(enabled ? 1f : .4f);
    }

    private void send(boolean notify) {
        if (adapter.send(input.getText(), photo, notify)) {
            input.setText("");
            setPhoto(null, null);
        }
    }

    void update(TLRPC.Chat chat, boolean writable) {
        row.setVisibility(writable ? VISIBLE : GONE);
        openGroup.setVisibility(writable ? GONE : VISIBLE);
        if (!writable) hideKeyboard();
        attach.setVisibility(writable && (photo != null || ChatObject.canSendPhoto(chat)) ? VISIBLE : GONE);
    }

    void setPhoto(Uri uri, Bitmap bitmap) {
        photo = uri;
        if (photo == null) {
            attach.setImageResource(R.drawable.input_attach);
            attach.setColorFilter(color(Theme.key_chat_messagePanelIcons));
            attach.setScaleType(ImageView.ScaleType.CENTER);
        } else {
            attach.clearColorFilter();
            attach.setScaleType(ImageView.ScaleType.CENTER_CROP);
            attach.setImageBitmap(bitmap);
        }
        attach.setContentDescription(getString(photo == null ? R.string.AttachPhoto : R.string.Remove));
        input.setHint(getString(photo == null ? R.string.Message : R.string.AddCaption));
        updateSend();
    }

    boolean closeEmoji(boolean invoked) {
        if (!editor.isPopupShowing()) return false;
        if (invoked) editor.hidePopup(true);
        return true;
    }

    void hideKeyboard() {
        editor.hidePopup(false);
        editor.hideEmojiView();
        if (input.isFocused()) {
            AndroidUtilities.hideKeyboard(input);
            input.clearFocus();
        }
    }

    void onPause() {
        hideKeyboard();
        editor.onPause();
    }

    void onResume() {
        editor.onResume();
    }

    void dispose() {
        hideKeyboard();
        if (editor.getEmojiView() != null) AndroidUtilities.removeFromParent(editor.getEmojiView());
        editor.onDestroy();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (editor != null && visibility != VISIBLE) hideKeyboard();
    }
}
