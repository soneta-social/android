package org.telegram.ui.Components;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.AspectRatioFrameLayout;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.PhotoViewer;
import org.telegram.ui.recyclerview.ChatListItemAnimator;

import java.util.ArrayList;

/**
 * The Wall's posts handle media as a group chat does (ChatActivity): while the Wall is on screen the group counts as
 * open, so a round video plays in its post, grows there and has its video laid over it, and goes to the floating
 * window only when its post leaves the list; the photo viewer opens from a post's picture and closes back into it.
 */
final class ProfileWallMedia implements NotificationCenter.NotificationCenterDelegate {

    private final BaseFragment profile;
    private final long dialogId;
    private final Theme.ResourcesProvider colors;

    private RecyclerView list;
    private boolean active;

    // ChatActivity's videoPlayerContainer, aspectRatioFrameLayout and videoTextureView.
    private FrameLayout container;
    private AspectRatioFrameLayout ratio;
    private TextureView texture;
    private boolean videoVisible = true;
    private final Runnable destroyTexture = this::destroyTexture;

    // A round's post grows and shrinks with ChatActivity's item animator, installed only for that change.
    private ChatListItemAnimator animator;
    private final Runnable dropAnimator = this::dropAnimator;

    private final RecyclerView.ItemDecoration tracker = new RecyclerView.ItemDecoration() {
        @Override
        public void onDrawOver(@NonNull Canvas canvas, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
            updateTexturePosition();
        }
    };

    final PhotoViewer.PhotoViewerProvider photos = new PhotoViewer.EmptyPhotoViewerProvider() {
        @Override
        public PhotoViewer.PlaceProviderObject getPlaceForPhoto(MessageObject messageObject, TLRPC.FileLocation fileLocation, int index, boolean needPreview, boolean closing) {
            return placeForPhoto(messageObject, index, needPreview);
        }
    };

    ProfileWallMedia(BaseFragment profile, long dialogId, Theme.ResourcesProvider colors) {
        this.profile = profile;
        this.dialogId = dialogId;
        this.colors = colors;
    }

    void attach(RecyclerView view) {
        if (list == view) return;
        detach();
        list = view;
        if (list != null) list.addItemDecoration(tracker);
    }

    void detach() {
        if (list == null) return;
        dropAnimator();
        list.removeItemDecoration(tracker);
        releaseTexture();
        list = null;
    }

    /** The Wall is on screen: the group counts as open, as a chat does from its onResume to its onPause. */
    void setActive(boolean value) {
        if (active == value) return;
        active = value;
        NotificationCenter center = profile.getNotificationCenter();
        if (active) {
            center.addObserver(this, NotificationCenter.messagePlayingDidStart);
            center.addObserver(this, NotificationCenter.messagePlayingDidReset);
        } else {
            center.removeObserver(this, NotificationCenter.messagePlayingDidStart);
            center.removeObserver(this, NotificationCenter.messagePlayingDidReset);
        }
        profile.getMessagesController().setLastVisibleDialogId(dialogId, false, active);
        if (!active) releaseTexture();
    }

    void dispose() {
        setActive(false);
        detach();
        AndroidUtilities.cancelRunOnUIThread(destroyTexture);
        AndroidUtilities.cancelRunOnUIThread(dropAnimator);
    }

    /** Opens a post's photo or video in the viewer, from its picture, as ChatActivity.openPhotoViewerForMessage. */
    boolean openPhoto(ChatMessageCell cell, MessageObject message) {
        if (profile.getParentActivity() == null) return false;
        MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (playing != null && playing.isVideo()) {
            profile.getFileLoader().setLoadingVideoForPlayer(playing.getDocument(), false);
            MediaController.getInstance().cleanupPlayer(true, true, false, playing.equals(message));
        }
        PhotoViewer viewer = PhotoViewer.getInstance();
        viewer.setParentActivity(profile, colors);
        long dialog = message.type != MessageObject.TYPE_TEXT ? dialogId : 0;
        return viewer.openPhoto(message, null, dialog, 0, 0, photos);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (account != profile.getCurrentAccount() || list == null) return;
        if (id == NotificationCenter.messagePlayingDidStart) {
            MessageObject message = (MessageObject) args[0];
            if (message.eventId != 0 || message.getDialogId() != dialogId) return;
            if (message.isRoundVideo() && !message.isVoiceTranscriptionOpen()) {
                MediaController.getInstance().setTextureView(createTexture(), ratio, container, true);
                videoVisible = true;
            }
            ArrayList<Integer> changed = new ArrayList<>();
            forEachCell(cell -> {
                MessageObject object = cell.getMessageObject();
                if (!object.isRoundVideo() && !object.isVideo()) return;
                boolean playingThis = MediaController.getInstance().isPlayingMessage(object);
                cell.checkVideoPlayback(!playingThis, null);
                if (object.isRoundVideo()) {
                    if (!playingThis && object.audioProgress != 0) object.resetPlayingProgress();
                    object.forceUpdate = true;
                    changed.add(list.getChildAdapterPosition(cell));
                } else {
                    cell.updateButtonState(false, true, false);
                }
            });
            animateChanges(changed);
            updateTexturePosition();
        } else if (id == NotificationCenter.messagePlayingDidReset) {
            int messageId = (int) args[0];
            Bitmap frame = null;
            if (texture != null && texture.isAvailable()) {
                frame = texture.getBitmap();
                if (frame != null && frame.getPixel(0, 0) == Color.TRANSPARENT) frame = null;
            }
            final Bitmap lastFrame = frame;
            ArrayList<Integer> changed = new ArrayList<>();
            forEachCell(cell -> {
                MessageObject object = cell.getMessageObject();
                if (object.getDialogId() != dialogId || !object.isRoundVideo()) return;
                if (!MediaController.getInstance().isPlayingMessage(object)) {
                    cell.checkVideoPlayback(true, object.getId() == messageId ? lastFrame : null);
                }
                object.forceUpdate = true;
                changed.add(list.getChildAdapterPosition(cell));
            });
            animateChanges(changed);
            AndroidUtilities.runOnUIThread(destroyTexture);
        }
    }

    private interface CellAction {
        void run(ChatMessageCell cell);
    }

    private void forEachCell(CellAction action) {
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child instanceof ChatMessageCell && ((ChatMessageCell) child).getMessageObject() != null) {
                action.run((ChatMessageCell) child);
            }
        }
    }

    /** The posts relaid out at their new size, with the group chat's change animation when the list allows one. */
    private void animateChanges(ArrayList<Integer> positions) {
        RecyclerView.Adapter<?> adapter = list.getAdapter();
        if (adapter == null || positions.isEmpty()) return;
        if (list instanceof RecyclerListView && list.getItemAnimator() == null) {
            if (animator == null) {
                animator = new ChatListItemAnimator(null, (RecyclerListView) list, colors) {
                    @Override
                    protected void onAllAnimationsDone() {
                        super.onAllAnimationsDone();
                        AndroidUtilities.runOnUIThread(dropAnimator);
                    }
                };
            }
            list.setItemAnimator(animator);
        }
        for (int position : positions) {
            if (position >= 0) adapter.notifyItemChanged(position);
        }
        // Nothing may run at all (the post is off screen): the list goes back to changing without animations.
        AndroidUtilities.cancelRunOnUIThread(dropAnimator);
        AndroidUtilities.runOnUIThread(dropAnimator, 600);
    }

    private void dropAnimator() {
        if (list == null || animator == null || list.getItemAnimator() != animator) return;
        if (animator.isRunning()) {
            AndroidUtilities.runOnUIThread(dropAnimator, 100);
            return;
        }
        list.setItemAnimator(null);
    }

    // ChatActivity.createTextureView: a circle as large as a playing round, laid over the post's picture.
    private TextureView createTexture() {
        AndroidUtilities.cancelRunOnUIThread(destroyTexture);
        int size = AndroidUtilities.roundPlayingMessageSize;
        if (container == null) {
            container = new FrameLayout(list.getContext());
            container.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setOval(0, 0, AndroidUtilities.roundPlayingMessageSize, AndroidUtilities.roundPlayingMessageSize);
                }
            });
            container.setClipToOutline(true);
            container.setWillNotDraw(false);
            ratio = new AspectRatioFrameLayout(list.getContext());
            ratio.setBackgroundColor(0);
            container.addView(ratio, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER));
            texture = new TextureView(list.getContext());
            texture.setOpaque(false);
            ratio.addView(texture, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }
        ViewGroup parent = (ViewGroup) container.getParent();
        ViewGroup page = (ViewGroup) list.getParent();
        if (parent != null && parent != page) {
            parent.removeView(container);
            parent = null;
        }
        if (parent == null && page != null) {
            // Over the posts, under what the page draws above them (the pinned composer).
            page.addView(container, page.indexOfChild(list) + 1, new FrameLayout.LayoutParams(size, size));
        }
        container.setTranslationY(-size - 100);
        ratio.setDrawingReady(false);
        return texture;
    }

    // ChatActivity.updateTextureViewPosition: the circle follows its post as the list scrolls and animates.
    private void updateTexturePosition() {
        if (container == null || container.getParent() == null || list == null) return;
        MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (playing == null || !playing.isRoundVideo() || playing.getDialogId() != dialogId) return;
        int size = AndroidUtilities.roundPlayingMessageSize;
        boolean found = false;
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (!(child instanceof ChatMessageCell)) continue;
            ChatMessageCell cell = (ChatMessageCell) child;
            MessageObject object = cell.getMessageObject();
            if (object == null || !object.isRoundVideo() || object.isVoiceTranscriptionOpen() || !MediaController.getInstance().isPlayingMessage(object)) continue;
            ImageReceiver image = cell.getPhotoImage();
            float top = cell.getY() + cell.getPaddingTop() + image.getImageY();
            container.setTranslationX(list.getX() + cell.getX() + image.getImageX());
            container.setTranslationY(list.getY() + top);
            container.setPivotX(0);
            container.setPivotY(0);
            float scale = image.getImageWidth() / size;
            container.setScaleX(scale);
            container.setScaleY(scale);
            float inset = (size + AndroidUtilities.roundMessageInset * 2) / (float) size;
            texture.setScaleX(inset);
            texture.setScaleY(inset);
            found = top + image.getImageHeight() > 0 && top < list.getHeight();
            break;
        }
        if (!found) container.setTranslationY(-size - 100);
        container.invalidate();
        // A round scrolled out of the list goes on in the floating window, and comes back when it returns.
        if (found != videoVisible) {
            videoVisible = found;
            MediaController.getInstance().setCurrentVideoVisible(found);
        }
    }

    /** The Wall leaves the screen: a playing round goes on in the floating window, as from a closed chat. */
    private void releaseTexture() {
        if (texture == null || container == null || container.getParent() == null) return;
        MessageObject playing = MediaController.getInstance().getPlayingMessageObject();
        if (playing != null && playing.isRoundVideo() && playing.getDialogId() == dialogId) {
            MediaController.getInstance().setTextureView(texture, null, null, false);
        }
        destroyTexture();
    }

    private void destroyTexture() {
        if (container == null || container.getParent() == null) return;
        ratio.setDrawingReady(false);
        ((ViewGroup) container.getParent()).removeView(container);
        videoVisible = true;
        if (list != null) list.invalidate();
    }

    // ChatActivity.getPlaceForPhoto: where the viewer opens from and closes into, the post's picture hidden meanwhile.
    private PhotoViewer.PlaceProviderObject placeForPhoto(MessageObject messageObject, int index, boolean needPreview) {
        if (list == null || messageObject == null) return null;
        for (int i = 0; i < list.getChildCount(); i++) {
            View view = list.getChildAt(i);
            if (!(view instanceof ChatMessageCell)) continue;
            ChatMessageCell cell = (ChatMessageCell) view;
            MessageObject message = cell.getMessageObject();
            if (message == null || message.getId() != messageObject.getId() || message.getDialogId() != messageObject.getDialogId()) continue;
            ImageReceiver image = cell.getPhotoImage(index);
            if (image == null) return null;
            int[] coords = new int[2];
            view.getLocationInWindow(coords);
            PhotoViewer.PlaceProviderObject object = new PhotoViewer.PlaceProviderObject();
            object.viewX = coords[0];
            object.viewY = coords[1] + view.getPaddingTop();
            object.parentView = list;
            object.imageReceiver = image;
            if (needPreview) object.thumb = image.getBitmapSafe();
            object.radius = image.getRoundRadius(true);
            // The picture slides under the pinned composer, as a chat's slides under its header.
            object.clipTopAddition = Math.max(0, list.getPaddingTop());
            return object;
        }
        return null;
    }
}
