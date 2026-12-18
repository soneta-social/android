package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.Components.ProfileWallAdapter.Attachment;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.MainTabsActivity;
import org.telegram.ui.ProfileActivity;

/** The editor belongs to the wall, not to a recycled list row. */
final class ProfileWallComposer extends LinearLayout {
    static final int HEIGHT = 56;
    private final Theme.ResourcesProvider colors;
    private final ProfileWallAdapter adapter;
    private final ProfileWallEmojiEditor editor;
    private final EditTextCaption input;
    private final ImageView attach, send, record;
    private final TextView recordingStatus;
    private final ProfileWallRecorder recorder;
    private boolean canAttach, canRecord;
    private final TextView openGroup;
    private final LinearLayout row;
    private Uri attachment;
    private Attachment type;
    private MainTabsActivity hiddenTabs;

    ProfileWallComposer(BaseFragment profile, ProfileWallAdapter adapter, Theme.ResourcesProvider colors, int maxLength) {
        super(profile.getContext());
        this.adapter = adapter;
        this.colors = colors;
        Context context = getContext();
        setGravity(Gravity.CENTER);
        setPadding(dp(12), dp(4), dp(12), dp(4));
        int background = color(Theme.key_chat_messagePanelBackground);
        row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipToOutline(true);
        row.setBackground(Theme.createRoundRectDrawable(dp(24), background));
        addView(row, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);

        // Use the chat editor's spans, formatting toolbar and emoji keyboard. The panel lives
        // on the profile root so it is not clipped to the height of the pinned composer.
        editor = new ProfileWallEmojiEditor(profile, adapter, colors) {
            @Override
            protected void onEmojiKeyboardUpdate() {
                if (getEmojiView() == null) return;
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) getEmojiView().getLayoutParams();
                params.gravity = Gravity.BOTTOM;
                getEmojiView().setLayoutParams(params);
                getEmojiView().setBottomInset(AndroidUtilities.navigationBarHeight);
                if (!isPopupShowing()) {
                    restoreTabs();
                } else if (profile instanceof ProfileActivity && ((ProfileActivity) profile).hasMainTabs
                        && hiddenTabs == null && profile.getParentLayout() != null) {
                    for (BaseFragment fragment : profile.getParentLayout().getFragmentStack()) {
                        if (fragment instanceof MainTabsActivity) {
                            hiddenTabs = (MainTabsActivity) fragment;
                            hiddenTabs.setTabsVisibleByTab(false);
                            break;
                        }
                    }
                }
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

        recordingStatus = new TextView(context);
        recordingStatus.setTextColor(color(Theme.key_chat_recordedVoiceDot));
        recordingStatus.setGravity(Gravity.CENTER);
        recordingStatus.setSingleLine(true);
        recordingStatus.setVisibility(GONE);
        row.addView(recordingStatus, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        attach = button(R.drawable.msg_input_attach2, Theme.key_glass_defaultIcon, R.string.AccDescrAttachButton);
        attach.setOnClickListener(v -> {
            if (attachment == null) adapter.showAttachments(v);
            else clearAttachment(false);
        });
        attach.setOnLongClickListener(v -> {
            if (attachment != null) return false;
            adapter.pickSystem(Attachment.PHOTO);
            return true;
        });

        record = button(R.drawable.input_mic, Theme.key_glass_defaultIcon, R.string.AccDescrVoiceMessage);
        recorder = new ProfileWallRecorder(profile, adapter, colors, record, recordingStatus);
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
        boolean enabled = attachment != null || AndroidUtilities.getTrimmedString(input.getText()).length() > 0;
        send.setVisibility(enabled ? VISIBLE : GONE);
        record.setVisibility(!enabled && canRecord ? VISIBLE : GONE);
        attach.setVisibility(attachment != null || canAttach ? VISIBLE : GONE);
    }

    private void send(boolean notify) {
        if (adapter.send(input.getText(), type, attachment, notify)) {
            input.setText("");
            clearAttachment(true);
        }
    }

    void update(TLRPC.Chat chat, boolean writable) {
        row.setVisibility(writable ? VISIBLE : GONE);
        openGroup.setVisibility(writable ? GONE : VISIBLE);
        editor.updatePermissions(chat);
        if (!writable) hideKeyboard();
        canAttach = writable && (Attachment.PHOTO.allowed(chat) || Attachment.VIDEO.allowed(chat) || Attachment.FILE.allowed(chat) || ChatObject.canSendMusic(chat));
        canRecord = writable && (adapter.canRecord(false) || adapter.canRecord(true));
        if (!canRecord) recorder.cancel();
        recorder.updateButton();
        if (recordingStatus.getVisibility() != VISIBLE) updateSend();
    }

    /** The keyboard or the emoji panel is up for this editor: only then the profile keeps the wall pinned. */
    boolean isEditing() {
        return editor.isPopupShowing() || input.isFocused() && (editor.isKeyboardVisible() || editor.isWaitingForKeyboardOpen());
    }

    CharSequence getDraft() {
        return new SpannableStringBuilder(input.getText());
    }

    void clearDraft() {
        input.setText("");
    }

    void setRecording(boolean recording) {
        editor.setVisibility(recording ? GONE : VISIBLE);
        recordingStatus.setVisibility(recording ? VISIBLE : GONE);
        record.setColorFilter(color(recording ? Theme.key_chat_recordedVoiceDot : Theme.key_glass_defaultIcon));
        if (recording) attach.setVisibility(GONE);
        else updateSend();
    }

    private void clearAttachment(boolean sent) {
        if (!sent && type == Attachment.VIDEO) new java.io.File(attachment.getPath()).delete();
        setAttachment(null, null, null, null);
    }

    void setAttachment(Attachment type, Uri uri, Bitmap bitmap, String name) {
        this.type = type;
        attachment = uri;
        if (uri == null) {
            attach.setImageResource(R.drawable.msg_input_attach2);
            attach.setColorFilter(color(Theme.key_glass_defaultIcon));
            attach.setScaleType(ImageView.ScaleType.CENTER);
        } else if (bitmap == null) {
            attach.setImageResource(type == Attachment.VIDEO ? R.drawable.msg_video : R.drawable.msg_sendfile);
            attach.setColorFilter(color(Theme.key_chat_messagePanelSend));
        } else {
            attach.clearColorFilter();
            attach.setScaleType(ImageView.ScaleType.CENTER_CROP);
            attach.setImageBitmap(bitmap);
        }
        attach.setContentDescription(getString(uri == null ? R.string.AccDescrAttachButton : R.string.Remove));
        input.setHint(name != null ? name : getString(uri == null ? R.string.Message : R.string.AddCaption));
        updateSend();
    }

    void showPack(TLRPC.InputStickerSet set) {
        editor.showPack(set, false);
    }

    boolean closeEmoji(boolean invoked) {
        if (recorder.isActive()) {
            if (invoked) recorder.cancel();
            return true;
        }
        if (!editor.isPopupShowing()) return false;
        if (editor.closeSearch(invoked)) return true;
        if (invoked) editor.hidePopup(true);
        return true;
    }

    private void restoreTabs() {
        if (hiddenTabs != null) {
            hiddenTabs.setTabsVisibleByTab(true);
            hiddenTabs = null;
        }
    }

    void hideKeyboard() {
        restoreTabs();
        editor.hidePopup(false);
        editor.hideEmojiView();
        if (input.isFocused()) {
            AndroidUtilities.hideKeyboard(input);
            input.clearFocus();
        }
    }

    void onPause() {
        recorder.cancel();
        hideKeyboard();
        editor.onPause();
    }

    void onResume() {
        editor.onResume();
    }

    void dispose() {
        recorder.dispose();
        clearAttachment(false);
        hideKeyboard();
        if (editor.getEmojiView() != null) AndroidUtilities.removeFromParent(editor.getEmojiView());
        editor.onDestroy();
    }

    @Override
    protected void onDetachedFromWindow() {
        recorder.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) {
            if (recorder != null) recorder.cancel();
            if (editor != null) hideKeyboard();
        }
    }
}
