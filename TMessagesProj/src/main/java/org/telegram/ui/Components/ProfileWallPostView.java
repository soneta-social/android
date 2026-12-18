package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.text.style.CharacterStyle;
import android.view.View;

import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.PhotoViewer;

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
            public void didPressImage(ChatMessageCell cell, float x, float y, boolean fullPreview) {
                if (post.media instanceof TLRPC.TL_messageMediaPhoto) {
                    PhotoViewer viewer = PhotoViewer.getInstance();
                    viewer.setParentActivity(profile, colors);
                    viewer.openPhoto(cell.getMessageObject(), -adapter.chatId, 0, 0, new PhotoViewer.EmptyPhotoViewerProvider(), false);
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
        post = message;
        View root = profile.getFragmentView();
        if (root != null) setParentViewSize(root.getMeasuredWidth(), root.getMeasuredHeight());
        MessageObject object = new MessageObject(profile.getCurrentAccount(), message, true, true);
        object.forceUpdate = true;
        setMessageObject(object, null, false, false, false);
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
