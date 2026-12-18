package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.text.style.CharacterStyle;
import android.view.View;

import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;

/** A standalone group message. The profile list, unlike ChatActivity, does not draw avatars. */
final class ProfileWallPostView extends ChatMessageCell {
    private final BaseFragment profile;
    private TLRPC.Message post;

    ProfileWallPostView(Context context, BaseFragment profile, Theme.ResourcesProvider colors, ProfileWallAdapter adapter) {
        super(context, profile.getCurrentAccount(), false, null, colors);
        this.profile = profile;
        isChat = true;
        isMegagroup = true;
        setDelegate(new ChatMessageCellDelegate() {
            @Override
            public boolean canPerformActions() {
                return true;
            }

            @Override
            public boolean canPerformReply() {
                return false;
            }

            @Override
            public boolean needPlayMessage(ChatMessageCell cell, MessageObject message, boolean muted) {
                return MediaController.getInstance().playMessage(message, muted);
            }

            @Override
            public void didPressImage(ChatMessageCell cell, float x, float y, boolean fullPreview) {
                MessageObject object = cell.getMessageObject();
                if ((object.isSticker() || object.isAnimatedSticker()) && object.getInputStickerSet() != null) {
                    adapter.composer.showPack(object.getInputStickerSet());
                } else if (object.isRoundVideo()) {
                    MediaController.getInstance().playMessage(cell.getMessageObject());
                } else if (post.media instanceof TLRPC.TL_messageMediaPhoto || object.isVideo() || object.isGif()) {
                    if (object.isVideo() && object.getDuration() > 0 && object.getVideoStartsTimestamp() > 0 && !object.openedInViewer) {
                        object.forceSeekTo = (float) (object.getVideoStartsTimestamp() / object.getDuration());
                    }
                    adapter.media.openPhoto(cell, object);
                } else {
                    adapter.openGroup(post);
                }
            }

            @Override
            public void didPressUrl(ChatMessageCell cell, CharacterStyle url, boolean longPress) {
                adapter.openGroup(post);
            }

            @Override
            public void didPressWebPage(ChatMessageCell cell, TLRPC.WebPage page, String url, boolean safe) {
                adapter.openGroup(post);
            }

            @Override
            public void didPressCommentButton(ChatMessageCell cell) {
                adapter.openComments(post);
            }

            @Override
            public void didPressTime(ChatMessageCell cell) {
                adapter.openComments(post);
            }

            @Override
            public void didLongPress(ChatMessageCell cell, float x, float y) {
                adapter.showMenu(ProfileWallPostView.this, x, y);
            }

            @Override
            public void didPressReaction(ChatMessageCell cell, TLRPC.ReactionCount reaction, boolean longPress, float x, float y) {
                if (!longPress && reaction != null && !(reaction.reaction instanceof TLRPC.TL_reactionPaid)) {
                    adapter.react(post, reaction.reaction);
                } else {
                    adapter.showMenu(ProfileWallPostView.this, x, y);
                }
            }

            @Override
            public void didPressUserAvatar(ChatMessageCell cell, TLRPC.User user, float x, float y, boolean asForward) {
                adapter.openGroup(post);
            }

            @Override
            public void didPressChannelAvatar(ChatMessageCell cell, TLRPC.Chat chat, int postId, float x, float y, boolean asForward) {
                adapter.openGroup(post);
            }

            @Override
            public void didPressSideButton(ChatMessageCell cell) {
                adapter.forward(cell.getMessageObject());
            }
        });
    }

    void bind(TLRPC.Message message) {
        MessageObject current = getMessageObject();
        boolean same = post == message && current != null && MediaController.getInstance().isPlayingMessage(current);
        post = message;
        View root = profile.getFragmentView();
        if (root != null) setParentViewSize(root.getMeasuredWidth(), root.getMeasuredHeight());
        // A playing post keeps its MessageObject, as a chat's does: a round keeps its progress as it grows.
        MessageObject object = same ? current : new MessageObject(profile.getCurrentAccount(), message, true, true);
        object.forceUpdate = true;
        setMessageObject(object, null, false, false, false);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter center = NotificationCenter.getInstance(profile.getCurrentAccount());
        center.addObserver(this, NotificationCenter.messagePlayingDidStart);
        center.addObserver(this, NotificationCenter.messagePlayingDidReset);
        center.addObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
        center.addObserver(this, NotificationCenter.messagePlayingProgressDidChanged);
    }

    @Override
    protected void onDetachedFromWindow() {
        NotificationCenter center = NotificationCenter.getInstance(profile.getCurrentAccount());
        center.removeObserver(this, NotificationCenter.messagePlayingDidStart);
        center.removeObserver(this, NotificationCenter.messagePlayingDidReset);
        center.removeObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
        center.removeObserver(this, NotificationCenter.messagePlayingProgressDidChanged);
        super.onDetachedFromWindow();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        MessageObject message = getMessageObject();
        if (id == NotificationCenter.messagePlayingProgressDidChanged) {
            if (message == null || message.getId() != (int) args[0] || isDraggingdAnyMusicSeekBar()) return;
            MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
            if (playing != null && playing.getId() == message.getId() && playing.getDialogId() == message.getDialogId()) {
                message.audioProgress = playing.audioProgress;
                message.audioProgressSec = playing.audioProgressSec;
                message.audioPlayerDuration = playing.audioPlayerDuration;
                updatePlayingMessageProgress();
            }
        } else if (id == NotificationCenter.messagePlayingDidStart || id == NotificationCenter.messagePlayingDidReset ||
                id == NotificationCenter.messagePlayingPlayStateChanged) {
            if (message != null && (message.isVoice() || message.isMusic() || message.isRoundVideo())) {
                updateButtonState(false, true, false);
            }
        } else {
            super.didReceivedNotification(id, account, args);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        ImageReceiver avatar = getAvatarImage();
        if (avatar != null) {
            avatar.setImageY(Math.max(dp(4), getLayoutHeight() - dp(44)));
            avatar.setVisible(true, false);
            avatar.draw(canvas);
        }
    }
}
