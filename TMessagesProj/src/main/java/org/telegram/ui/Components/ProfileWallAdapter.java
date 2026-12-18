package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.TextUtils;
import android.view.View;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_update;
import org.telegram.messenger.MediaController;
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.ProfileActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.io.File;

final class ProfileWallAdapter extends RecyclerListView.SelectionAdapter {
    private static final int PAGE_SIZE = 40;
    final long chatId;
    final ProfileWallComposer composer;
    private final BaseFragment profile;
    private final Theme.ResourcesProvider colors;
    private final MessagesController controller;
    private final ArrayList<TLRPC.Message> posts = new ArrayList<>();
    private int offset, requestId;
    private boolean disposed, started, failed, end, refreshPending;

    ProfileWallAdapter(BaseFragment profile, long chatId, Theme.ResourcesProvider colors) {
        this.profile = profile;
        this.chatId = chatId;
        this.colors = colors;
        controller = profile.getMessagesController();
        composer = new ProfileWallComposer(profile, this, colors, controller.maxMessageLength);
        updateComposer();
    }

    void focusComposer() {
        if (profile instanceof ProfileActivity) {
            ((ProfileActivity) profile).scrollToSharedMedia(false);
        }
    }

    private void updateComposer() {
        composer.update(controller.getChat(chatId), canWrite());
    }

    void dispose() {
        disposed = true;
        if (menu != null) menu.dismiss();
        if (gallery != null) {
            gallery.dismiss(true);
            gallery.onDestroy();
        }
        composer.dispose();
        AndroidUtilities.removeFromParent(composer);
        if (requestId != 0) profile.getConnectionsManager().cancelRequest(requestId, true);
        posts.clear();
    }

    void loadInitial() {
        updateComposer();
        if (!started) {
            if (controller.getChatFull(chatId) == null) controller.loadFullChat(chatId, profile.getClassGuid(), false);
            load(0);
        }
    }

    void refresh() {
        if (!started || disposed) return;
        if (requestId != 0) refreshPending = true;
        else load(0);
    }

    private void load(int cursor) {
        if (disposed || requestId != 0) return;
        started = true;
        failed = false;
        TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
        req.peer = controller.getInputPeer(-chatId);
        req.offset_id = cursor;
        req.limit = PAGE_SIZE;
        requestId = profile.getConnectionsManager().sendRequest(req, (response, error) ->
                AndroidUtilities.runOnUIThread(() -> {
                    if (disposed) return;
                    requestId = 0;
                    if (response instanceof TLRPC.messages_Messages) {
                        TLRPC.messages_Messages page = (TLRPC.messages_Messages) response;
                        controller.putUsers(page.users, false);
                        controller.putChats(page.chats, false);
                        updateComposer();
                        if (cursor == 0) posts.clear();
                        offset = cursor;
                        for (TLRPC.Message message : page.messages) {
                            // Advance even over replies and service messages.
                            if (message.id <= 0 || cursor != 0 && message.id >= cursor) continue;
                            offset = message.id;
                            if (isWallPost(message)) posts.add(message);
                        }
                        end = page.messages.size() < PAGE_SIZE || offset == cursor;
                    } else {
                        offset = cursor;
                        failed = true;
                    }
                    notifyDataSetChanged();
                    if (refreshPending) {
                        refreshPending = false;
                        refresh();
                    }
                }));
        profile.getConnectionsManager().bindRequestToGuid(requestId, profile.getClassGuid());
        notifyDataSetChanged();
    }

    static boolean isWallPost(TLRPC.Message message) {
        if (!(message instanceof TLRPC.TL_message) || message.reply_to != null ||
                !message.restriction_reason.isEmpty()) return false;
        for (TLRPC.MessageEntity entity : message.entities) {
            if (entity instanceof TLRPC.TL_messageEntitySpoiler) return false;
        }
        if (message.media instanceof TLRPC.TL_messageMediaPhoto) {
            return !message.media.spoiler && message.media.ttl_seconds == 0 &&
                    message.media.photo instanceof TLRPC.TL_photo && !message.media.photo.sizes.isEmpty();
        }
        if (message.message == null || message.message.isEmpty()) return false;
        return message.media == null || message.media instanceof TLRPC.TL_messageMediaEmpty ||
                message.media instanceof TLRPC.TL_messageMediaWebPage;
    }

    private boolean canWrite() {
        TLRPC.Chat chat = controller.getChat(chatId);
        return chat != null && chat.megagroup && ChatObject.isPublic(chat) && !chat.forum &&
                chat.restriction_reason.isEmpty() && !ChatObject.isKickedFromChat(chat) && ChatObject.canSendMessages(chat) &&
                ChatObject.canSendPlain(chat) && controller.getSendPaidMessagesStars(-chatId) == 0 &&
                profile.getMediaDataController().getDraft(-chatId, 0) == null;
    }

    private FeedPostMenu menu;

    void click(View view, int position, float x, float y) {
        if (disposed || position < 0 || position >= getItemCount()) return;
        if (position == posts.size()) {
            if (failed || !end) load(offset);
        } else if (view instanceof ProfileWallPostView) {
            showMenu((ProfileWallPostView) view, x, y);
        }
    }

    void showMenu(ProfileWallPostView cell, float x, float y) {
        if (disposed || profile.getParentActivity() == null || menu != null && menu.isShowing()) return;
        MessageObject message = cell.getMessageObject();
        if (message == null || !posts.contains(message.messageOwner)) return;
        TLRPC.Message post = message.messageOwner;
        composer.hideKeyboard();
        FeedPostMenu popup = new FeedPostMenu(profile, cell, colors);
        menu = popup;
        popup.setOnDismiss(() -> {
            if (menu == popup) menu = null;
        });
        int[] location = new int[2];
        composer.getLocationInWindow(location);
        int top = location[1] + composer.getHeight();
        profile.getFragmentView().getLocationInWindow(location);
        popup.setClip(top, location[1] + profile.getFragmentView().getHeight());

        TLRPC.ChatFull full = controller.getChatFull(chatId);
        if (message.canSetReaction() && (full == null || !(full.available_reactions instanceof TLRPC.TL_chatReactionsNone))) {
            popup.setReactions(message, full, new ReactionsContainerLayout.ReactionsContainerDelegate() {
                @Override
                public void onReactionClicked(View view, ReactionsLayoutInBubble.VisibleReaction reaction,
                                              boolean longPress, boolean addToRecent) {
                    popup.dismiss();
                    if (reaction == null) return;
                    if (reaction.isStar) openGroup(post);
                    else react(post, reaction.toTLReaction());
                }

                @Override
                public void hideMenu() {
                    popup.dismiss();
                }
            });
        }
        int replies = post.replies == null ? 0 : post.replies.replies;
        String reply = getString(R.string.Reply);
        if (replies > 0) reply += "  ·  " + LocaleController.formatPluralString("Comments", replies);
        popup.add(R.drawable.menu_reply, reply, () -> openComments(post));
        String username = ChatObject.getPublicUsername(controller.getChat(chatId));
        String link = TextUtils.isEmpty(username) ? null : "https://t.me/" + username + "/" + post.id;
        boolean canShare = message.canForwardMessage() && !controller.isChatNoForwards(chatId);
        if (canShare && !TextUtils.isEmpty(post.message)) {
            popup.add(R.drawable.msg_copy, getString(R.string.Copy), () -> {
                if (AndroidUtilities.addToClipboard(post.message)) {
                    BulletinFactory.of(profile).createCopyBulletin(getString(R.string.MessageCopied)).show();
                }
            });
        }
        if (link != null) {
            popup.add(R.drawable.msg_link, getString(R.string.CopyLink), () -> {
                if (AndroidUtilities.addToClipboard(link)) BulletinFactory.of(profile).createCopyLinkBulletin().show();
            });
        }
        if (canShare) popup.add(R.drawable.msg_forward, getString(R.string.Forward), () -> forward(message));
        popup.add(R.drawable.msg_discussion, getString(R.string.ShowInChat), () -> openGroup(post));
        popup.show(x, y);
    }

    void forward(MessageObject message) {
        if (disposed || !message.canForwardMessage() || controller.isChatNoForwards(chatId)) return;
        ArrayList<MessageObject> messages = new ArrayList<>(Collections.singletonList(message));
        profile.showDialog(new ShareAlert(profile.getParentActivity(), messages, null, false, null, false, colors));
    }

    void openGroup(TLRPC.Message post) {
        if (disposed) return;
        Bundle args = new Bundle();
        args.putLong("chat_id", chatId);
        if (post != null) args.putInt("message_id", post.id);
        if (controller.checkCanOpenChat(args, profile)) profile.presentFragment(new ChatActivity(args));
    }

    private int openedThread;

    void onResume() {
        if (disposed) return;
        composer.onResume();
        if (gallery != null) gallery.onResume();
        updateComposer();
        if (openedThread == 0) return;
        // Reload only the root so returning from an older thread keeps the scroll position.
        int id = openedThread;
        openedThread = 0;
        TLRPC.TL_messages_getHistory request = new TLRPC.TL_messages_getHistory();
        request.peer = controller.getInputPeer(-chatId);
        request.offset_id = id + 1;
        request.limit = 1;
        int token = profile.getConnectionsManager().sendRequest(request, (response, failure) ->
                AndroidUtilities.runOnUIThread(() -> {
                    if (disposed || !(response instanceof TLRPC.messages_Messages)) return;
                    ArrayList<TLRPC.Message> messages = ((TLRPC.messages_Messages) response).messages;
                    for (int i = 0; i < posts.size(); i++) {
                        if (posts.get(i).id != id) continue;
                        if (messages.isEmpty() || messages.get(0).id != id || !isWallPost(messages.get(0))) {
                            posts.remove(i);
                            notifyDataSetChanged();
                        } else {
                            posts.set(i, messages.get(0));
                            notifyItemChanged(i);
                        }
                        break;
                    }
                }));
        profile.getConnectionsManager().bindRequestToGuid(token, profile.getClassGuid());
    }

    void openComments(TLRPC.Message post) {
        if (disposed || !posts.contains(post)) return;
        Bundle args = new Bundle();
        args.putLong("chat_id", chatId);
        if (!controller.checkCanOpenChat(args, profile)) return;
        int read = post.replies == null ? 0 : post.replies.read_max_id;
        args.putInt("message_id", Math.max(1, read));
        ChatActivity thread = new ChatActivity(args);
        ArrayList<MessageObject> root = new ArrayList<>();
        root.add(new MessageObject(profile.getCurrentAccount(), post, true, false));
        thread.setThreadMessages(root, controller.getChat(chatId), post.id, read, 0, null);
        openedThread = post.id;
        profile.presentFragment(thread);
    }

    private final HashSet<Integer> reacting = new HashSet<>();

    static ArrayList<TLRPC.Reaction> toggle(TLRPC.MessageReactions current, String emoji, int limit) {
        TLRPC.TL_reactionEmoji reaction = new TLRPC.TL_reactionEmoji();
        reaction.emoticon = emoji;
        return toggle(current, reaction, limit);
    }

    static ArrayList<TLRPC.Reaction> toggle(TLRPC.MessageReactions current, TLRPC.Reaction selected, int limit) {
        ArrayList<TLRPC.ReactionCount> keep = new ArrayList<>();
        boolean remove = false;
        if (current != null) {
            for (TLRPC.ReactionCount count : current.results) {
                if (!count.chosen || count.reaction instanceof TLRPC.TL_reactionPaid) continue;
                if (selected instanceof TLRPC.TL_reactionEmoji && count.reaction instanceof TLRPC.TL_reactionEmoji &&
                        ((TLRPC.TL_reactionEmoji) selected).emoticon.equals(((TLRPC.TL_reactionEmoji) count.reaction).emoticon)) remove = true;
                else if (selected instanceof TLRPC.TL_reactionCustomEmoji && count.reaction instanceof TLRPC.TL_reactionCustomEmoji &&
                        ((TLRPC.TL_reactionCustomEmoji) selected).document_id == ((TLRPC.TL_reactionCustomEmoji) count.reaction).document_id) remove = true;
                else keep.add(count);
            }
        }
        Collections.sort(keep, (a, b) -> Integer.compare(a.chosen_order, b.chosen_order));
        ArrayList<TLRPC.Reaction> result = new ArrayList<>();
        for (TLRPC.ReactionCount count : keep) result.add(count.reaction);
        if (!remove) {
            while (!result.isEmpty() && result.size() >= limit) result.remove(0);
            result.add(selected);
        }
        return result;
    }

    void react(TLRPC.Message post, TLRPC.Reaction emoji) {
        if (!(emoji instanceof TLRPC.TL_reactionEmoji || emoji instanceof TLRPC.TL_reactionCustomEmoji)) return;
        if (disposed || !posts.contains(post) || !reacting.add(post.id)) return;
        TLRPC.TL_messages_sendReaction request = new TLRPC.TL_messages_sendReaction();
        request.peer = controller.getInputPeer(-chatId);
        request.msg_id = post.id;
        request.reaction = toggle(post.reactions, emoji, controller.getMaxUserReactionsCount());
        if (!request.reaction.isEmpty()) request.flags |= 1;
        profile.getConnectionsManager().sendRequest(request, (response, failure) -> {
            if (response instanceof TLRPC.Updates) controller.processUpdates((TLRPC.Updates) response, false);
            AndroidUtilities.runOnUIThread(() -> {
                reacting.remove(post.id);
                if (disposed) return;
                if (!(response instanceof TLRPC.Updates)) {
                    error(R.string.ProfileWallReactionError);
                    return;
                }
                for (TLRPC.Update update : ((TLRPC.Updates) response).updates) {
                    if (!(update instanceof TL_update.TL_updateMessageReactions)) continue;
                    TL_update.TL_updateMessageReactions change = (TL_update.TL_updateMessageReactions) update;
                    if (change.msg_id != post.id || MessageObject.getPeerId(change.peer) != -chatId) continue;
                    for (int i = 0; i < posts.size(); i++) {
                        if (posts.get(i).id == post.id) {
                            posts.get(i).reactions = change.reactions;
                            notifyItemChanged(i);
                            return;
                        }
                    }
                }
                refresh();
            });
        });
    }

    private void error(int string) {
        BulletinFactory.of(profile).createErrorBulletin(getString(string)).show();
    }

    private boolean pickingPhoto;
    private ChatAttachAlert gallery;

    void pickPhoto() {
        if (disposed || pickingPhoto || !canWrite() || !ChatObject.canSendPhoto(controller.getChat(chatId))) return;
        composer.hideKeyboard();
        Context context = profile.getParentActivity();
        if (context == null) return;
        // Use the system picker without requesting access to the whole photo library.
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            pickSystemPhoto();
            return;
        }
        if (gallery == null) {
            gallery = new ChatAttachAlert(context, profile, false, false, false, colors);
            gallery.setupPhotoPicker(getString(R.string.AttachPhoto));
            gallery.setMaxSelectedPhotos(1, false);
            gallery.setDelegate(new ChatAttachAlert.ChatAttachViewDelegate() {
                @Override
                public boolean selectItemOnClicking() {
                    return true;
                }

                @Override
                public void didPressedButton(int button, boolean arg, boolean notify, int scheduleDate,
                        int repeat, long effectId, boolean invertMedia, boolean forceDocument, long payStars) {
                    if (disposed || pickingPhoto) return;
                    for (Object item : gallery.getPhotoLayout().getSelectedPhotos().values()) {
                        if (!(item instanceof MediaController.PhotoEntry)) continue;
                        MediaController.PhotoEntry entry = (MediaController.PhotoEntry) item;
                        String path = entry.imagePath != null ? entry.imagePath : entry.path;
                        if (entry.isVideo || TextUtils.isEmpty(path)) continue;
                        Uri photo = Uri.fromFile(new File(path));
                        gallery.dismiss(true);
                        previewPhoto(photo);
                        return;
                    }
                    gallery.dismiss(true);
                    pickSystemPhoto();
                }
            });
        }
        gallery.init();
        gallery.getPhotoLayout().loadGalleryPhotos();
        gallery.show();
    }

    void onPermissionsResult(int code, String[] permissions, int[] results) {
        if (gallery == null || !gallery.isShowing()) return;
        gallery.onRequestPermissionsResultFragment(code, permissions, results);
        if (code == 17) gallery.getPhotoLayout().checkCamera(false);
        gallery.getPhotoLayout().checkStorage();
    }

    void onPause() {
        composer.onPause();
        if (gallery != null) gallery.onPause();
    }

    void pickSystemPhoto() {
        if (disposed || pickingPhoto || !canWrite() || !ChatObject.canSendPhoto(controller.getChat(chatId))) return;
        pickingPhoto = true;
        composer.hideKeyboard();
        Intent picker = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            profile.startActivityForResult(picker, SharedMediaLayout.WALL_PHOTO_REQUEST);
        } catch (ActivityNotFoundException e) {
            pickingPhoto = false;
            error(R.string.ErrorOccurred);
        }
    }

    void photoResult(Uri uri) {
        if (disposed || !pickingPhoto) return;
        pickingPhoto = false;
        if (uri == null) return;
        if (!"content".equals(uri.getScheme()) || AndroidUtilities.isInternalUri(uri)) {
            error(R.string.ErrorOccurred);
            return;
        }
        previewPhoto(uri);
    }

    private void previewPhoto(Uri uri) {
        pickingPhoto = true;
        Utilities.globalQueue.postRunnable(() -> {
            Bitmap preview = ImageLoader.loadBitmap(null, uri, 640, 640, true);
            AndroidUtilities.runOnUIThread(() -> {
                pickingPhoto = false;
                if (disposed || profile.getParentActivity() == null) return;
                if (preview == null) error(R.string.ErrorOccurred);
                else composer.setPhoto(uri, preview);
            });
        });
    }

    boolean send(CharSequence draft, Uri photo, boolean notify) {
        if (disposed || pickingPhoto) return false;
        if (!canWrite() || photo != null && !ChatObject.canSendPhoto(controller.getChat(chatId))) {
            updateComposer();
            error(R.string.ErrorOccurred);
            return false;
        }
        CharSequence[] content = {new SpannableStringBuilder(AndroidUtilities.getTrimmedString(draft))};
        ArrayList<TLRPC.MessageEntity> entities = profile.getMediaDataController().getEntities(content, true);
        String text = content[0].toString();
        if (photo != null) {
            if (text.length() > controller.getCaptionMaxLengthLimit()) {
                error(R.string.ProfileWallCaptionLong);
                return false;
            }
            boolean file = "file".equals(photo.getScheme());
            SendMessagesHelper.prepareSendingPhoto(profile.getAccountInstance(), file ? photo.getPath() : null, file ? null : photo, -chatId,
                    null, null, null, text, entities, null, null, 0, null, notify, 0, 0, null);
        } else {
            if (text.isEmpty()) return false;
            profile.getSendMessagesHelper().sendMessage(SendMessagesHelper.SendMessageParams.of(text,
                    -chatId, null, null, null, true, entities, null, null, notify, 0, 0, null, false));
        }
        return true;
    }

    @Override
    public int getItemCount() {
        return posts.size() + (posts.isEmpty() || !end || failed || requestId != 0 ? 1 : 0);
    }

    @Override
    public boolean isEnabled(RecyclerView.ViewHolder holder) {
        return holder.itemView instanceof ProfileWallPostView || requestId == 0 && (failed || !end);
    }

    @Override
    public int getItemViewType(int position) {
        return position < posts.size() ? 1 : 0;
    }

    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
        if (type == 1) {
            ProfileWallPostView cell = new ProfileWallPostView(parent.getContext(), profile, colors, this);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(cell);
        }
        TextView view = new TextView(parent.getContext());
        view.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        view.setBackgroundColor(Theme.getColor(Theme.key_chat_messagePanelBackground, colors));
        view.setTextSize(16);
        view.setPadding(dp(20), dp(16), dp(20), dp(16));
        return new RecyclerListView.Holder(view);
    }

    @Override
    public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
        if (holder.itemView instanceof ProfileWallPostView) {
            ((ProfileWallPostView) holder.itemView).bind(posts.get(position));
            return;
        }
        TextView view = (TextView) holder.itemView;
        view.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, colors));
        view.setGravity(Gravity.CENTER);
        if (position == getItemCount() - 1) {
            if (requestId != 0) view.setText(getString(R.string.Loading));
            else if (failed) view.setText(getString(R.string.Retry));
            else if (!end) view.setText(getString(R.string.ShowMore));
            else view.setText(getString(R.string.ProfileWallEmpty));
        }
    }
}
