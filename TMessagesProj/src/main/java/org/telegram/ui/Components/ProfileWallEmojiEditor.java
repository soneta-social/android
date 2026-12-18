package org.telegram.ui.Components;

import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.GroupStickersActivity;
import org.telegram.ui.StickersActivity;

import java.util.ArrayList;

/** The profile hosts the keyboard, but packs, permissions and sends belong to the wall group. */
class ProfileWallEmojiEditor extends EditTextEmoji {
    private final BaseFragment profile;
    private final ProfileWallAdapter wall;
    private final Theme.ResourcesProvider colors;
    private final PanelDelegate panel = new PanelDelegate();

    ProfileWallEmojiEditor(BaseFragment profile, ProfileWallAdapter wall, Theme.ResourcesProvider colors) {
        super(profile.getContext(), (SizeNotifierFrameLayout) profile.getFragmentView(), profile, STYLE_DIALOG, true, colors);
        this.profile = profile;
        this.wall = wall;
        this.colors = colors;
    }

    @Override protected boolean allowStickerPanel() { return true; }
    @Override protected boolean allowSearch() { return true; }
    @Override protected EmojiView.EmojiViewDelegate createEmojiDelegate() { return panel; }

    @Override
    protected int getPanelHeight(boolean landscape) {
        // Leave space for the pack strip, search, results and the four bottom tabs.
        int min = AndroidUtilities.dp(landscape ? 216 : 352) + AndroidUtilities.navigationBarHeight;
        int height = Math.max(min + (emojiExpanded ? AndroidUtilities.dp(160) : 0), super.getPanelHeight(landscape));
        int available = profile.getFragmentView().getHeight();
        return available > 0 ? Math.min(height, available - AndroidUtilities.statusBarHeight) : height;
    }

    @Override
    protected TLRPC.ChatFull getEmojiChatInfo() {
        return profile.getMessagesController().getChatFull(wall.chatId);
    }

    @Override
    protected void createEmojiView() {
        super.createEmojiView();
        updatePermissions(profile.getMessagesController().getChat(wall.chatId));
        getEmojiView().setChatInfo(getEmojiChatInfo());
    }

    void updatePermissions(TLRPC.Chat chat) {
        if (getEmojiView() != null) {
            getEmojiView().setStickersBanned(false, chat == null || !ChatObject.canSendStickers(chat), wall.chatId);
        }
    }

    boolean closeSearch(boolean invoked) {
        if (!emojiExpanded || getEmojiView() == null) return false;
        if (invoked) {
            getEmojiView().hideSearchKeyboard();
            // Only the non-animated path notifies the editor to restore its normal height.
            getEmojiView().closeSearch(false);
            getEmojiView().onOpen(false, false);
        }
        return true;
    }

    void showPack(TLRPC.InputStickerSet set, boolean edit) {
        if (set == null || profile.getParentActivity() == null) return;
        StickersAlert alert = new StickersAlert(profile.getParentActivity(), profile, set, null, panel, colors, false);
        profile.showDialog(alert);
        if (edit) alert.enableEditMode();
    }

    private class PanelDelegate extends EmojiDelegate implements StickersAlert.StickersAlertDelegate {
        @Override public long getDialogId() { return -wall.chatId; }
        @Override public boolean canSchedule() { return false; }
        @Override public boolean isInScheduleMode() { return false; }
        @Override public boolean isExpanded() { return emojiExpanded; }

        @Override
        public void onStickerSelected(View view, TLRPC.Document sticker, String query, Object parent,
                                      MessageObject.SendAnimationData animation, boolean notify, int date, int repeat) {
            onStickerSelected(sticker, query, parent, animation, false, notify, date, repeat);
        }

        @Override
        public void onStickerSelected(TLRPC.Document sticker, String query, Object parent, MessageObject.SendAnimationData animation,
                                      boolean clear, boolean notify, int date, int repeat) {
            if (wall.sendPanelMedia(sticker, false, query, parent, animation, notify, date, repeat)) {
                closeSearch(true);
                if (clear) getEditText().setText("");
            }
        }

        @Override
        public void onGifSelected(View view, Object gif, String query, Object parent, boolean notify, int date, int repeat) {
            if (wall.sendPanelMedia(gif, true, query, parent, null, notify, date, repeat)) closeSearch(true);
        }

        @Override
        public void onShowStickerSet(TLRPC.StickerSet set, TLRPC.InputStickerSet input, boolean edit) {
            if (set != null) {
                input = new TLRPC.TL_inputStickerSetID();
                input.id = set.id;
                input.access_hash = set.access_hash;
            }
            showPack(input, edit);
        }

        @Override
        public void onStickerSetAdd(TLRPC.StickerSetCovered set) {
            profile.getMediaDataController().toggleStickerSet(profile.getParentActivity(), set, 2, profile, false, false);
        }

        @Override
        public void onStickerSetRemove(TLRPC.StickerSetCovered set) {
            profile.getMediaDataController().toggleStickerSet(profile.getParentActivity(), set, 0, profile, false, false);
        }

        @Override
        public void onStickersSettingsClick() {
            profile.presentFragment(new StickersActivity(MediaDataController.TYPE_IMAGE, null));
        }

        @Override
        public void onEmojiSettingsClick(ArrayList<TLRPC.TL_messages_stickerSet> packs) {
            profile.presentFragment(new StickersActivity(MediaDataController.TYPE_EMOJIPACKS, packs));
        }

        @Override
        public void onStickersGroupClick(long chatId) {
            GroupStickersActivity settings = new GroupStickersActivity(wall.chatId);
            settings.setInfo(getEmojiChatInfo());
            profile.presentFragment(settings);
        }

        @Override
        public void showTrendingStickersAlert(TrendingStickersLayout layout) {
            profile.showDialog(new TrendingStickersAlert(getContext(), profile, layout, colors));
        }
    }
}
