package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.util.SparseArray;
import android.text.SpannableStringBuilder;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_update;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MediaDataController;
import androidx.collection.LongSparseArray;
import org.telegram.ui.Components.poll.PollAttachedMediaPack;
import org.telegram.ui.Components.poll.PollSendParams;
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.ProfileActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.io.File;

final class ProfileWallAdapter extends RecyclerListView.SelectionAdapter implements NotificationCenter.NotificationCenterDelegate {
    private static final int PAGE_SIZE = 40;
    // Enough bubble skeletons to fill the page while the first posts load, as a group's history shows.
    private static final int FIRST_PAGE_SKELETONS = 6;
    private static final int TYPE_FOOTER = 0, TYPE_POST = 1, TYPE_SKELETON = 2;
    final long chatId;
    final ProfileWallComposer composer;
    private final BaseFragment profile;
    private final Theme.ResourcesProvider colors;
    private final MessagesController controller;
    private final ArrayList<TLRPC.Message> posts = new ArrayList<>();
    private int offset, requestId, catchUpId;
    private boolean disposed, started, failed, end, refreshPending, live;
    private RecyclerView list;
    final ProfileWallMedia media;
    // Its own guid: short polling is shared per chat and counted per guid.
    private final int liveGuid = ConnectionsManager.generateClassGuid();
    private static final int[] LIVE_EVENTS = {
            NotificationCenter.didReceiveNewMessages, NotificationCenter.messagesDeleted,
            NotificationCenter.replaceMessagesObjects, NotificationCenter.didUpdateReactions,
            NotificationCenter.didUpdateMessagesViews, NotificationCenter.messageReceivedByServer,
            NotificationCenter.messageSendError, NotificationCenter.updateMessageMedia};

    ProfileWallAdapter(BaseFragment profile, long chatId, Theme.ResourcesProvider colors) {
        this.profile = profile;
        this.chatId = chatId;
        this.colors = colors;
        controller = profile.getMessagesController();
        composer = new ProfileWallComposer(profile, this, colors, controller.maxMessageLength);
        media = new ProfileWallMedia(profile, -chatId, colors);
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
        setLive(false);
        media.dispose();
        disposed = true;
        if (catchUpId != 0) profile.getConnectionsManager().cancelRequest(catchUpId, true);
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
        else if (failed && posts.isEmpty()) load(0);
        // Merges the newest page, so older pages and the scroll position stay.
        else catchUp();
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
                        if (cursor == 0) {
                            posts.clear();
                            followChannel(page);
                        }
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

    @Override
    public void onAttachedToRecyclerView(RecyclerView recyclerView) {
        list = recyclerView;
        media.attach(recyclerView);
    }

    @Override
    public void onDetachedFromRecyclerView(RecyclerView recyclerView) {
        if (list == recyclerView) {
            list = null;
            media.detach();
        }
    }

    /** Follows the group only while the wall is on screen, as ChatActivity does while a chat is open. */
    void setLive(boolean value) {
        if (disposed || live == value) return;
        live = value;
        NotificationCenter center = profile.getNotificationCenter();
        TLRPC.Chat chat = controller.getChat(chatId);
        for (int event : LIVE_EVENTS) {
            if (live) center.addObserver(this, event);
            else center.removeObserver(this, event);
        }
        if (chat != null) controller.startShortPoll(chat, liveGuid, !live);
        media.setActive(live);
        if (live) catchUp();
    }

    private void followChannel(TLRPC.messages_Messages page) {
        if (!(page instanceof TLRPC.TL_messages_channelMessages)) return;
        controller.putChannelPtsIfUnknown(chatId, page.pts);
        // A group the user has not joined is polled from the pts just stored.
        TLRPC.Chat chat = controller.getChat(chatId);
        if (live && chat != null) controller.startShortPoll(chat, liveGuid, false);
    }

    /** Brings the newest page up to date after the wall was hidden, keeping older pages and the scroll. */
    private void catchUp() {
        if (disposed || !started || requestId != 0 || catchUpId != 0) return;
        TLRPC.TL_messages_getHistory request = new TLRPC.TL_messages_getHistory();
        request.peer = controller.getInputPeer(-chatId);
        request.limit = PAGE_SIZE;
        catchUpId = profile.getConnectionsManager().sendRequest(request, (response, error) ->
                AndroidUtilities.runOnUIThread(() -> {
                    catchUpId = 0;
                    if (disposed || requestId != 0 || !(response instanceof TLRPC.messages_Messages)) return;
                    TLRPC.messages_Messages page = (TLRPC.messages_Messages) response;
                    controller.putUsers(page.users, false);
                    controller.putChats(page.chats, false);
                    followChannel(page);
                    boolean top = isAtTop();
                    if (merge(posts, page.messages, page.messages.size() < PAGE_SIZE, end ? 0 : offset)) {
                        notifyDataSetChanged();
                        if (top) scrollToTop();
                    }
                }));
        profile.getConnectionsManager().bindRequestToGuid(catchUpId, profile.getClassGuid());
    }

    /**
     * Applies the newest page of history to the loaded posts: edits and deletions inside the page's range
     * and newer posts. Posts older than {@code oldest} are left to pagination, 0 means all history is loaded.
     */
    static boolean merge(ArrayList<TLRPC.Message> posts, List<TLRPC.Message> page, boolean complete, int oldest) {
        int min = Integer.MAX_VALUE;
        HashMap<Integer, TLRPC.Message> byId = new HashMap<>();
        for (TLRPC.Message message : page) {
            if (message.id <= 0) continue;
            min = Math.min(min, message.id);
            byId.put(message.id, message);
        }
        if (complete) min = 0;
        boolean changed = false;
        HashSet<Integer> present = new HashSet<>();
        for (int i = posts.size() - 1; i >= 0; i--) {
            TLRPC.Message post = posts.get(i);
            if (post.id <= 0 || post.id < min) {
                present.add(post.id);
                continue;
            }
            TLRPC.Message fresh = byId.get(post.id);
            if (fresh == null || !isWallPost(fresh)) {
                posts.remove(i);
                changed = true;
            } else {
                present.add(post.id);
                if (fresh != post) {
                    posts.set(i, fresh);
                    changed = true;
                }
            }
        }
        for (TLRPC.Message message : page) {
            if (message.id <= 0 || present.contains(message.id) || !isWallPost(message) || oldest != 0 && message.id < oldest) continue;
            posts.add(insertIndex(posts, message.id), message);
            present.add(message.id);
            changed = true;
        }
        return changed;
    }

    /** Posts not yet sent stay on top; sent posts are ordered from the newest. */
    static int insertIndex(List<TLRPC.Message> posts, int id) {
        if (id <= 0) return 0;
        int i = 0;
        while (i < posts.size() && (posts.get(i).id <= 0 || posts.get(i).id > id)) i++;
        return i;
    }

    private int indexOf(int id) {
        for (int i = 0; i < posts.size(); i++) {
            if (posts.get(i).id == id) return i;
        }
        return -1;
    }

    private boolean isAtTop() {
        return list == null || !list.canScrollVertically(-1);
    }

    private void scrollToTop() {
        if (list != null) list.scrollToPosition(0);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void didReceivedNotification(int id, int account, Object... args) {
        if (disposed || !started || account != profile.getCurrentAccount()) return;
        if (id == NotificationCenter.didReceiveNewMessages) {
            if ((long) args[0] != -chatId || (boolean) args[2]) return;
            if (args.length > 3 && args[3] instanceof Integer && (int) args[3] != 0) return;
            boolean top = isAtTop();
            boolean added = false;
            for (MessageObject object : (ArrayList<MessageObject>) args[1]) {
                TLRPC.Message message = object.messageOwner;
                // Older posts than the loaded pages come with pagination.
                if (!isWallPost(message) || indexOf(message.id) >= 0 || !end && message.id > 0 && message.id < offset) continue;
                int index = insertIndex(posts, message.id);
                posts.add(index, message);
                notifyItemInserted(index);
                added = true;
            }
            if (added && top) scrollToTop();
        } else if (id == NotificationCenter.messagesDeleted) {
            if ((long) args[1] != chatId || (boolean) args[2]) return;
            for (int messageId : (ArrayList<Integer>) args[0]) {
                int index = indexOf(messageId);
                if (index < 0) continue;
                posts.remove(index);
                notifyItemRemoved(index);
            }
            if (posts.isEmpty()) notifyDataSetChanged();
        } else if (id == NotificationCenter.replaceMessagesObjects) {
            if ((long) args[0] != -chatId) return;
            for (MessageObject object : (ArrayList<MessageObject>) args[1]) {
                int index = indexOf(object.getId());
                if (index < 0) continue;
                if (isWallPost(object.messageOwner)) {
                    posts.set(index, object.messageOwner);
                    notifyItemChanged(index);
                } else {
                    posts.remove(index);
                    notifyItemRemoved(index);
                }
            }
        } else if (id == NotificationCenter.didUpdateReactions) {
            if ((long) args[0] != -chatId) return;
            int index = indexOf((int) args[1]);
            if (index < 0) return;
            MessageObject.updateReactions(posts.get(index), (TLRPC.TL_messageReactions) args[2]);
            notifyItemChanged(index);
        } else if (id == NotificationCenter.didUpdateMessagesViews) {
            LongSparseArray<SparseArray<TLRPC.MessageReplies>> replies = (LongSparseArray<SparseArray<TLRPC.MessageReplies>>) args[2];
            SparseArray<TLRPC.MessageReplies> changes = replies == null ? null : replies.get(-chatId);
            if (changes == null) return;
            boolean adding = (boolean) args[3];
            for (int a = 0; a < changes.size(); a++) {
                int index = indexOf(changes.keyAt(a));
                if (index < 0) continue;
                applyReplies(posts.get(index), changes.valueAt(a), adding);
                notifyItemChanged(index);
            }
        } else if (id == NotificationCenter.messageReceivedByServer) {
            if ((long) args[3] != -chatId || args.length > 6 && (boolean) args[6]) return;
            if (moveSent(posts, (int) args[0], (int) args[1])) notifyDataSetChanged();
        } else if (id == NotificationCenter.messageSendError) {
            int index = indexOf((int) args[0]);
            if (index >= 0) notifyItemChanged(index);
        } else if (id == NotificationCenter.updateMessageMedia) {
            TLRPC.Message message = (TLRPC.Message) args[0];
            if (MessageObject.getDialogId(message) != -chatId) return;
            int index = indexOf(message.id);
            if (index < 0) return;
            posts.get(index).media = message.media;
            notifyItemChanged(index);
        }
    }

    /**
     * A sent post takes its server id. The sender may have given the local message that id already,
     * and the same post may also have come from the server meanwhile: one copy is kept, in order.
     */
    static boolean moveSent(ArrayList<TLRPC.Message> posts, int oldId, int newId) {
        TLRPC.Message sent = null;
        for (int i = 0; i < posts.size(); i++) {
            TLRPC.Message post = posts.get(i);
            if (post.id != oldId && post.id != newId) continue;
            // The local copy is on top and is the one the cell already shows.
            if (sent == null) sent = post;
            posts.remove(i--);
        }
        if (sent == null) return false;
        sent.id = newId;
        posts.add(insertIndex(posts, newId), sent);
        return true;
    }

    /** As ChatActivity: a new comment adds to the count, a full value replaces a newer one. */
    static void applyReplies(TLRPC.Message post, TLRPC.MessageReplies value, boolean adding) {
        if (value == null) return;
        if (adding) {
            if (post.replies == null) post.replies = new TLRPC.TL_messageReplies();
            post.replies.replies += value.replies;
            for (TLRPC.Peer peer : value.recent_repliers) post.replies.recent_repliers.remove(peer);
            post.replies.recent_repliers.addAll(0, value.recent_repliers);
            while (post.replies.recent_repliers.size() > 3) post.replies.recent_repliers.remove(0);
        } else {
            if (post.replies != null && value.replies_pts <= post.replies.replies_pts &&
                    value.read_max_id <= post.replies.read_max_id && value.max_id <= post.replies.max_id) return;
            if (post.replies != null && post.replies.read_max_id > value.read_max_id) value.read_max_id = post.replies.read_max_id;
            post.replies = value;
        }
    }

    static boolean isWallPost(TLRPC.Message message) {
        if (!(message instanceof TLRPC.TL_message) || message.reply_to != null ||
                !message.restriction_reason.isEmpty()) return false;
        for (TLRPC.MessageEntity entity : message.entities) {
            if (entity instanceof TLRPC.TL_messageEntitySpoiler) return false;
        }
        if (message.media instanceof TLRPC.TL_messageMediaDocument) {
            TLRPC.Document document = message.media.document;
            if (message.media.spoiler || message.media.ttl_seconds != 0 || !(document instanceof TLRPC.TL_document)) return false;
            for (TLRPC.DocumentAttribute attr : document.attributes) {
                if (attr instanceof TLRPC.TL_documentAttributeCustomEmoji) return false;
            }
            return true;
        }
        if (message.media instanceof TLRPC.TL_messageMediaPhoto) {
            return !message.media.spoiler && message.media.ttl_seconds == 0 &&
                    message.media.photo instanceof TLRPC.TL_photo && !message.media.photo.sizes.isEmpty();
        }
        if (message.media instanceof TLRPC.TL_messageMediaContact || message.media instanceof TLRPC.TL_messageMediaGeo ||
                message.media instanceof TLRPC.TL_messageMediaVenue || message.media instanceof TLRPC.TL_messageMediaGeoLive ||
                message.media instanceof TLRPC.TL_messageMediaPoll || message.media instanceof TLRPC.TL_messageMediaToDo ||
                message.rich_message != null) return true;
        if (message.message == null || message.message.isEmpty()) return false;
        return message.media == null || message.media instanceof TLRPC.TL_messageMediaEmpty ||
                message.media instanceof TLRPC.TL_messageMediaWebPage;
    }

    private final ArrayList<Runnable> afterJoin = new ArrayList<>();
    private boolean joining;

    /**
     * Telegram lets only members post in a public group: a post from someone who has not joined it joins the group
     * first and then goes out, in one action. Posts made while joining wait for it; a failed join drops them.
     */
    void whenMember(Runnable post) {
        TLRPC.Chat chat = controller.getChat(chatId);
        if (chat == null || !chat.left) {
            post.run();
            return;
        }
        afterJoin.add(post);
        if (joining) return;
        joining = true;
        controller.addUserToChat(chatId, profile.getUserConfig().getCurrentUser(), 0, null, profile, true, () -> {
            joining = false;
            ArrayList<Runnable> posts = new ArrayList<>(afterJoin);
            afterJoin.clear();
            for (Runnable waiting : posts) waiting.run();
            if (!disposed) updateComposer();
        }, e -> {
            joining = false;
            afterJoin.clear();
            // A server error gets Telegram's own alert; a join refused locally gets a word here.
            if (e == null && !disposed) error(R.string.ErrorOccurred);
            return true;
        }, null);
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
            if (failed) load(offset);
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

    enum Attachment {
        PHOTO, VIDEO, FILE;

        boolean allowed(TLRPC.Chat chat) {
            if (chat == null) return false;
            if (this == PHOTO) return ChatObject.canSendPhoto(chat);
            if (this == VIDEO) return ChatObject.canSendVideo(chat);
            return ChatObject.canSendDocument(chat);
        }
    }

    boolean canRecord(boolean video) {
        if (disposed || pickingAttachment || !canWrite()) return false;
        TLRPC.Chat chat = controller.getChat(chatId);
        return video ? ChatObject.canSendRoundVideo(chat) : ChatObject.canSendVoice(chat);
    }

    private Attachment pendingType;
    private boolean pickingAttachment;
    private ChatAttachAlert gallery;

    void showAttachments(View anchor) {
        if (disposed || pickingAttachment || !canWrite() || profile.getParentActivity() == null) return;
        composer.hideKeyboard();
        if (gallery == null) {
            gallery = new ChatAttachAlert(profile.getParentActivity(), profile, false, false, true, colors);
            gallery.setDialogId(-chatId);
            gallery.setAllowEnterCaption(true);
            gallery.setGroupDelegate(new WallAttachments(anchor));
        }
        TLRPC.Chat chat = controller.getChat(chatId);
        gallery.setMaxSelectedPhotos(chat.slowmode_enabled && !ChatObject.hasAdminRights(chat) ? 10 : -1, true);
        gallery.enableDefaultMode();
        gallery.getPhotoLayout().loadGalleryPhotos();
        gallery.init();
        gallery.getCommentView().setText(composer.getDraft());
        profile.showDialog(gallery);
    }

    private class WallAttachments implements ChatAttachAlert.GroupAttachDelegate {
        private final View anchor;

        WallAttachments(View anchor) {
            this.anchor = anchor;
        }

        @Override
        public View getRevealView() {
            return anchor;
        }

        private boolean allowed(boolean permission) {
            if (disposed) return false;
            if (permission && canWrite()) return true;
            error(R.string.ErrorOccurred);
            return false;
        }

        @Override
        public void didPressedButton(int button, boolean group, boolean notify, int date, int repeat,
                                     long effect, boolean invert, boolean asFile, long stars) {
            if (disposed) return;
            ChatAttachAlertPhotoLayout layout = gallery.getPhotoLayout();
            if (button != 7 && button != 8 && (button != 4 || layout.getSelectedPhotos().isEmpty())) {
                gallery.dismissWithButtonClick(button);
                pickSystem(button == 4 ? Attachment.FILE : button == 2 ? Attachment.VIDEO : Attachment.PHOTO);
                return;
            }
            ArrayList<SendMessagesHelper.SendingMediaInfo> items = new ArrayList<>();
            for (Object key : layout.getSelectedPhotosOrder()) {
                MediaController.PhotoEntry entry = (MediaController.PhotoEntry) layout.getSelectedPhotos().get(key);
                if (entry != null) items.add(SendMessagesHelper.SendingMediaInfo.fromPhotoEntry(entry, false));
            }
            if (button != 8) gallery.dismiss(true);
            sendMedia(items, button == 4 || asFile, group, notify, date, repeat, effect, invert, stars);
        }

        private void sendMedia(ArrayList<SendMessagesHelper.SendingMediaInfo> items, boolean asFile, boolean group,
                               boolean notify, int date, int repeat, long effect, boolean invert, long stars) {
            if (items.isEmpty()) return;
            TLRPC.Chat chat = controller.getChat(chatId);
            for (SendMessagesHelper.SendingMediaInfo item : items) {
                Attachment kind = asFile ? Attachment.FILE : item.isVideo ? Attachment.VIDEO : Attachment.PHOTO;
                if (!allowed(kind.allowed(chat))) return;
            }
            whenMember(() -> {
                for (int i = 0; i < items.size(); i += 10) {
                    ArrayList<SendMessagesHelper.SendingMediaInfo> album = new ArrayList<>(items.subList(i, Math.min(i + 10, items.size())));
                    SendMessagesHelper.prepareSendingMedia(profile.getAccountInstance(), album, -chatId, null, null, null, null,
                            asFile, group, null, notify, date, repeat, ChatActivity.MODE_DEFAULT, album.get(0).updateStickersOrder,
                            null, null, effect, invert, stars, 0, null);
                }
            });
            composer.clearDraft();
        }

        @Override
        public void didSelectPhotos(ArrayList<SendMessagesHelper.SendingMediaInfo> photos, boolean notify, int date, int repeat, long stars) {
            sendMedia(photos, true, false, notify, date, repeat, 0, false, stars);
        }

        @Override
        public void startDocumentSelectActivity() {
            gallery.dismiss(true);
            pickSystem(Attachment.FILE);
        }

        @Override
        public void didSelectFiles(ArrayList<String> files, String caption, ArrayList<TLRPC.MessageEntity> entities,
                                   ArrayList<MessageObject> messages, boolean notify, int date, int repeat, long effect, boolean invert, long stars) {
            if (!allowed(Attachment.FILE.allowed(controller.getChat(chatId)))) return;
            whenMember(() -> sendFiles(files, caption, entities, messages, notify, date, repeat, effect, invert, stars));
            composer.clearDraft();
        }

        private void sendFiles(ArrayList<String> files, String caption, ArrayList<TLRPC.MessageEntity> entities,
                               ArrayList<MessageObject> messages, boolean notify, int date, int repeat, long effect, boolean invert, long stars) {
            if (messages != null && !messages.isEmpty()) {
                if (!TextUtils.isEmpty(caption)) {
                    profile.getSendMessagesHelper().sendMessage(SendMessagesHelper.SendMessageParams.of(caption,
                            -chatId, null, null, null, true, entities, null, null, notify, date, repeat, null, false));
                    caption = null;
                    entities = null;
                }
                profile.getSendMessagesHelper().sendMessage(messages, -chatId, false, false, notify, date, repeat, null, -1, stars, 0, null);
            }
            if (files != null && !files.isEmpty()) {
                SendMessagesHelper.prepareSendingDocuments(profile.getAccountInstance(), files, files, null, caption, entities,
                        null, -chatId, null, null, null, null, null, notify, date, repeat, null, null, effect, invert, stars, 0, null);
            }
        }

        @Override
        public void didSelectLocation(TLRPC.MessageMedia location, int kind, boolean notify, int date, long stars) {
            if (!allowed(true)) return;
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(location, -chatId, null, null, null, null, notify, date, 0);
            params.payStars = stars;
            whenMember(() -> profile.getSendMessagesHelper().sendMessage(params));
        }

        @Override
        public void didSelectContact(TLRPC.User user, boolean notify, int date, long effect, boolean invert, long stars) {
            didSelectContacts(new ArrayList<>(Collections.singletonList(user)), null, notify, date, effect, invert, stars);
        }

        @Override
        public void didSelectContacts(ArrayList<TLRPC.User> users, String caption, boolean notify, int date, long effect, boolean invert, long stars) {
            if (!allowed(true)) return;
            if (!TextUtils.isEmpty(caption)) composer.clearDraft();
            whenMember(() -> {
                if (!TextUtils.isEmpty(caption)) {
                    profile.getSendMessagesHelper().sendMessage(SendMessagesHelper.SendMessageParams.of(caption, -chatId,
                            null, null, null, true, null, null, null, notify, date, 0, null, false));
                }
                long firstEffect = effect;
                for (TLRPC.User user : users) {
                    SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(user, -chatId, null, null, null, null, notify, date, 0);
                    params.effect_id = user == users.get(0) ? firstEffect : 0;
                    params.invert_media = invert;
                    params.payStars = stars;
                    profile.getSendMessagesHelper().sendMessage(params);
                }
            });
        }

        @Override
        public void sendPoll(TLRPC.MessageMedia media, CharSequence caption, PollAttachedMediaPack pack,
                             ArrayList<Integer> correct, boolean notify, int date, long stars) {
            if (!allowed(ChatObject.canSendPolls(controller.getChat(chatId)))) return;
            whenMember(() -> sendPollNow(media, caption, pack, correct, notify, date, stars));
        }

        private void sendPollNow(TLRPC.MessageMedia media, CharSequence caption, PollAttachedMediaPack pack,
                                 ArrayList<Integer> correct, boolean notify, int date, long stars) {
            if (media instanceof TLRPC.TL_messageMediaToDo) {
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                        (TLRPC.TL_messageMediaPoll) null, -chatId, null, null, null, null, notify, date, 0);
                params.todo = (TLRPC.TL_messageMediaToDo) media;
                params.payStars = stars;
                profile.getSendMessagesHelper().sendMessage(params);
            } else if (media instanceof TLRPC.TL_messageMediaPoll) {
                CharSequence[] text = {caption};
                ArrayList<TLRPC.MessageEntity> entities = caption == null ? null : profile.getMediaDataController().getEntities(text, true);
                PollSendParams poll = new PollSendParams(pack, (TLRPC.TL_messageMediaPoll) media, Utilities.random.nextLong(),
                        caption == null ? null : text[0].toString(), entities, correct);
                SendMessagesHelper.prepareSendingPoll(profile.getAccountInstance(), poll, -chatId, null, null, null, null,
                        notify, date, null, stars, 0, null);
            }
        }

        @Override
        public void sendAudio(ArrayList<MessageObject> audio, CharSequence caption, boolean notify, int date, int repeat,
                              long effect, boolean invert, long stars) {
            if (!allowed(ChatObject.canSendMusic(controller.getChat(chatId)))) return;
            whenMember(() -> SendMessagesHelper.prepareSendingAudioDocuments(profile.getAccountInstance(), audio, caption, -chatId,
                    null, null, null, notify, date, repeat, null, null, effect, invert, stars));
            composer.clearDraft();
        }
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

    void pickSystem(Attachment type) {
        if (disposed || pickingAttachment || !canWrite() || !type.allowed(controller.getChat(chatId))) return;
        pendingType = type;
        pickingAttachment = true;
        composer.hideKeyboard();
        Intent picker = new Intent(Intent.ACTION_GET_CONTENT).setType(type == Attachment.PHOTO ? "image/*" : type == Attachment.VIDEO ? "video/*" : "*/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            profile.startActivityForResult(picker, SharedMediaLayout.WALL_ATTACHMENT_REQUEST);
        } catch (ActivityNotFoundException e) {
            pickingAttachment = false;
            error(R.string.ErrorOccurred);
        }
    }

    void attachmentResult(Uri uri) {
        if (disposed || !pickingAttachment) return;
        pickingAttachment = false;
        if (uri == null) return;
        if (!"content".equals(uri.getScheme()) || AndroidUtilities.isInternalUri(uri)) {
            error(R.string.ErrorOccurred);
            return;
        }
        Attachment type = pendingType;
        if (type == Attachment.PHOTO) {
            previewPhoto(uri);
            return;
        }
        pickingAttachment = true;
        Utilities.globalQueue.postRunnable(() -> {
            String name = MediaController.getFileName(uri);
            String path = type == Attachment.VIDEO ? MediaController.copyFileToCache(uri, "mp4", FileLoader.DEFAULT_MAX_FILE_SIZE) : null;
            AndroidUtilities.runOnUIThread(() -> {
                pickingAttachment = false;
                if (disposed || profile.getParentActivity() == null) {
                    if (path != null) new File(path).delete();
                    return;
                }
                if (type == Attachment.VIDEO && path == null) error(R.string.ErrorOccurred);
                else composer.setAttachment(type, path == null ? uri : Uri.fromFile(new File(path)), null, name);
            });
        });
    }

    private void previewPhoto(Uri uri) {
        pickingAttachment = true;
        Utilities.globalQueue.postRunnable(() -> {
            Bitmap preview = ImageLoader.loadBitmap(null, uri, 640, 640, true);
            AndroidUtilities.runOnUIThread(() -> {
                pickingAttachment = false;
                if (disposed || profile.getParentActivity() == null) return;
                if (preview == null) error(R.string.ErrorOccurred);
                else composer.setAttachment(Attachment.PHOTO, uri, preview, null);
            });
        });
    }

    boolean sendPanelMedia(Object media, boolean gif, String query, Object parent, MessageObject.SendAnimationData animation,
                           boolean notify, int date, int repeat) {
        if (disposed || pickingAttachment || media == null) return false;
        TLRPC.Chat chat = controller.getChat(chatId);
        boolean round = media instanceof TLRPC.Document && MessageObject.isRoundVideoDocument((TLRPC.Document) media);
        if (!canWrite() || !(round ? ChatObject.canSendRoundVideo(chat) : ChatObject.canSendStickers(chat))) {
            error(round ? R.string.SavedRoundsForbidden : R.string.ErrorOccurred);
            return false;
        }
        int now = (int) (System.currentTimeMillis() / 1000);
        if (media instanceof TLRPC.Document) {
            TLRPC.Document document = (TLRPC.Document) media;
            whenMember(() -> profile.getSendMessagesHelper().sendSticker(document, query, -chatId, null, null, null, null,
                    animation,
                    notify, date, repeat, !gif && parent instanceof TLRPC.TL_messages_stickerSet, parent, null, 0, 0, null));
            if (!gif) profile.getMediaDataController().addRecentSticker(MediaDataController.TYPE_IMAGE, parent, document, now, false);
            else if (!round) profile.getMediaDataController().addRecentGif(document, now, true);
        } else if (gif && media instanceof TLRPC.BotInlineResult) {
            TLRPC.BotInlineResult result = (TLRPC.BotInlineResult) media;
            HashMap<String, String> params = new HashMap<>();
            params.put("id", result.id);
            params.put("query_id", Long.toString(result.query_id));
            params.put("force_gif", "1");
            whenMember(() -> SendMessagesHelper.prepareSendingBotContextResult(profile, profile.getAccountInstance(), result, params,
                    -chatId, null, null, null, null, notify, date, repeat, null, 0, 0));
            if (result.document != null) profile.getMediaDataController().addRecentGif(result.document, now, false);
        } else {
            return false;
        }
        return true;
    }

    boolean send(CharSequence draft, Attachment type, Uri attachment, boolean notify) {
        if (disposed || pickingAttachment) return false;
        if (!canWrite() || attachment != null && !type.allowed(controller.getChat(chatId))) {
            updateComposer();
            error(R.string.ErrorOccurred);
            return false;
        }
        if (ChatActivityEnterView.checkPremiumAnimatedEmoji(profile.getCurrentAccount(), -chatId, profile, null, draft)) return false;
        CharSequence[] content = {new SpannableStringBuilder(AndroidUtilities.getTrimmedString(draft))};
        ArrayList<TLRPC.MessageEntity> entities = profile.getMediaDataController().getEntities(content, true);
        String text = content[0].toString();
        if (attachment != null) {
            if (text.length() > controller.getCaptionMaxLengthLimit()) {
                error(R.string.ProfileWallCaptionLong);
                return false;
            }
            whenMember(() -> {
                if (type == Attachment.VIDEO) {
                    SendMessagesHelper.prepareSendingVideo(profile.getAccountInstance(), attachment.getPath(), null, null, null,
                            -chatId, null, null, null, null, entities, 0, null, notify, 0, 0, false, false, text, null, 0, 0);
                } else if (type == Attachment.FILE) {
                    SendMessagesHelper.prepareSendingDocuments(profile.getAccountInstance(), null, null,
                            new ArrayList<>(Collections.singletonList(attachment)), text, entities, null, -chatId,
                            null, null, null, null, null, notify, 0, 0, null, null, 0, false, 0, 0, null);
                } else {
                    boolean file = "file".equals(attachment.getScheme());
                    SendMessagesHelper.prepareSendingPhoto(profile.getAccountInstance(), file ? attachment.getPath() : null, file ? null : attachment, -chatId,
                            null, null, null, text, entities, null, null, 0, null, notify, 0, 0, null);
                }
            });
        } else {
            if (text.isEmpty()) return false;
            whenMember(() -> profile.getSendMessagesHelper().sendMessage(SendMessagesHelper.SendMessageParams.of(text,
                    -chatId, null, null, null, true, entities, null, null, notify, 0, 0, null, false)));
        }
        return true;
    }

    /** Loading the first page or the next one: skeletons stand for the posts on their way. */
    private boolean showsSkeletons() {
        return requestId != 0 || !failed && !end;
    }

    @Override
    public int getItemCount() {
        if (showsSkeletons()) return posts.size() + (posts.isEmpty() ? FIRST_PAGE_SKELETONS : 1);
        return posts.size() + (posts.isEmpty() || failed ? 1 : 0);
    }

    @Override
    public boolean isEnabled(RecyclerView.ViewHolder holder) {
        return holder.itemView instanceof ProfileWallPostView || holder.getItemViewType() == TYPE_FOOTER && requestId == 0 && failed;
    }

    @Override
    public int getItemViewType(int position) {
        if (position < posts.size()) return TYPE_POST;
        return showsSkeletons() ? TYPE_SKELETON : TYPE_FOOTER;
    }

    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
        if (type == TYPE_SKELETON) {
            FeedBubbleSkeletonView skeleton = new FeedBubbleSkeletonView(parent.getContext(), true, colors);
            skeleton.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerListView.Holder(skeleton);
        }
        if (type == TYPE_POST) {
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
        if (holder.itemView instanceof FeedBubbleSkeletonView) {
            // The service tint is cut from the wallpaper the page draws behind the list.
            ((FeedBubbleSkeletonView) holder.itemView).setBackgroundView(list != null && list.getParent() instanceof View ? (View) list.getParent() : null);
            // Reaching the end loads the next page, as a group's history does while scrolling.
            if (requestId == 0 && started && !failed && !end) AndroidUtilities.runOnUIThread(() -> load(offset));
            return;
        }
        TextView view = (TextView) holder.itemView;
        view.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, colors));
        view.setGravity(Gravity.CENTER);
        view.setText(getString(failed ? R.string.Retry : R.string.ProfileWallEmpty));
    }
}
