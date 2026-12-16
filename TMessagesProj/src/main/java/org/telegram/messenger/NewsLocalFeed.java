package org.telegram.messenger;

import android.text.TextUtils;
import androidx.collection.LongSparseArray;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_feed;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

/**
 * [SONETA-LOCAL-FEED] News's Added built on the device, for an account the server gives no feed to (the news_feed app
 * config leaves it out: "premium" without Premium, "disabled"). It lists the latest posts of the subscribed broadcast
 * channels, main and archived, the {@value #CHANNEL_LIMIT} most recently active ones, merged newest first, and answers
 * as feed.getFeed does ({@link TL_feed.TL_feedMessages}, min_position the next page's cursor), so News reads both alike.
 * Each channel's posts come from messages.getHistory, asked only for the channels a page needs
 * ({@link NewsLocalFeedModel}); the newest page asks again only for channels with a newer message since. Pages are
 * built one at a time. Search is over the same channels: messages.searchGlobal, broadcasts only. After Soneta for iOS's
 * LocalChannelsFeedContext.
 */
public final class NewsLocalFeed {

    /** The channels followed: the most recently active ones. */
    private static final int CHANNEL_LIMIT = 40;
    /** Messages a channel's history request asks for. */
    private static final int FETCH_LIMIT = 20;
    /** Channels asked at once, and how many times a page may ask before it gives up. */
    private static final int PARALLEL_FETCHES = 10;
    private static final int MAX_ROUNDS = 12;

    private final int account;
    private final int classGuid;
    private final NewsLocalFeedModel model = new NewsLocalFeedModel();
    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private boolean busy, destroyed;

    public NewsLocalFeed(int account, int classGuid) {
        this.account = account;
        this.classGuid = classGuid;
    }

    /** Requests stop, and no answer comes any more. */
    public void destroy() {
        destroyed = true;
        queue.clear();
    }

    /**
     * The page under {@code below} (null: the newest posts), at most {@code limit} posts; null on a network error.
     * {@code reload} loads every channel anew (a pull to refresh) instead of reusing what was loaded.
     */
    public void load(TL_feed.FeedPosition below, int limit, boolean reload, Utilities.Callback<TL_feed.TL_feedMessages> done) {
        queue.add(() -> {
            if (reload) model.reset();
            model.setChannels(channels());
            step(position(below), limit, 0, done);
        });
        next();
    }

    private void next() {
        if (busy || destroyed || queue.isEmpty()) return;
        busy = true;
        queue.poll().run();
    }

    private void finish(Utilities.Callback<TL_feed.TL_feedMessages> done, TL_feed.TL_feedMessages result) {
        busy = false;
        if (destroyed) return;
        done.run(result);
        next();
    }

    private void step(NewsLocalFeedModel.Position below, int limit, int round, Utilities.Callback<TL_feed.TL_feedMessages> done) {
        if (destroyed) return;
        NewsLocalFeedModel.Plan plan = model.plan(below, limit, PARALLEL_FETCHES);
        if (plan.fetches.isEmpty()) {
            finish(done, page(plan.posts));
            return;
        }
        if (round >= MAX_ROUNDS) {
            FileLog.e("NewsLocalFeed: no page after " + round + " rounds");
            finish(done, null);
            return;
        }
        int[] left = {plan.fetches.size()};
        boolean[] failed = {false};
        Runnable answered = () -> {
            if (--left[0] > 0 || destroyed) return;
            if (failed[0]) finish(done, null);
            else step(below, limit, round + 1, done);
        };
        for (NewsLocalFeedModel.Fetch fetch : plan.fetches) {
            TLRPC.InputPeer peer = MessagesController.getInstance(account).getInputPeer(fetch.dialogId);
            if (peer == null || peer instanceof TLRPC.TL_inputPeerEmpty) {
                model.refused(fetch);
                answered.run();
                continue;
            }
            TLRPC.TL_messages_getHistory req = new TLRPC.TL_messages_getHistory();
            req.peer = peer;
            req.offset_id = fetch.offsetId;
            req.offset_date = fetch.offsetDate;
            req.limit = FETCH_LIMIT;
            int requestId = ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
                if (destroyed) return;
                if (response instanceof TLRPC.messages_Messages) {
                    TLRPC.messages_Messages messages = (TLRPC.messages_Messages) response;
                    cachePeers(messages.users, messages.chats);
                    loaded(fetch, messages.messages);
                } else if (error != null && (error.code == 400 || error.code == 403 || error.code == 406)) {
                    // The channel is gone for this user (private now, banned, deleted): the page goes on without it.
                    model.refused(fetch);
                } else {
                    failed[0] = true;
                }
                answered.run();
            }));
            ConnectionsManager.getInstance(account).bindRequestToGuid(requestId, classGuid);
        }
    }

    private void loaded(NewsLocalFeedModel.Fetch fetch, ArrayList<TLRPC.Message> messages) {
        ArrayList<NewsLocalFeedModel.Post> posts = new ArrayList<>();
        NewsLocalFeedModel.Position newest = null, oldest = null;
        for (TLRPC.Message message : messages) {
            if (message == null || message.peer_id == null || message instanceof TLRPC.TL_messageEmpty) continue;
            if (MessageObject.getDialogId(message) != fetch.dialogId) continue;
            NewsLocalFeedModel.Position position = position(message);
            if (newest == null || position.compareTo(newest) > 0) newest = position;
            if (oldest == null || position.compareTo(oldest) < 0) oldest = position;
            if (isPost(message)) posts.add(new NewsLocalFeedModel.Post(position, message));
        }
        Collections.sort(posts, (a, b) -> b.position.compareTo(a.position));
        model.loaded(fetch, posts, newest, oldest, messages.size() < FETCH_LIMIT);
    }

    /** A post shows something: not a service message (a pinned post, a new photo), not an empty one. */
    private static boolean isPost(TLRPC.Message message) {
        if (message instanceof TLRPC.TL_messageService) return false;
        return !TextUtils.isEmpty(message.message) || message.media != null && !(message.media instanceof TLRPC.TL_messageMediaEmpty);
    }

    private TL_feed.TL_feedMessages page(List<NewsLocalFeedModel.Post> posts) {
        TL_feed.TL_feedMessages result = new TL_feed.TL_feedMessages();
        for (NewsLocalFeedModel.Post post : posts) result.messages.add((TLRPC.Message) post.message);
        if (!posts.isEmpty()) {
            NewsLocalFeedModel.Position last = posts.get(posts.size() - 1).position;
            TL_feed.FeedPosition cursor = new TL_feed.FeedPosition();
            cursor.date = last.date;
            cursor.peer = MessagesController.getInstance(account).getPeer(last.dialogId);
            cursor.id = last.id;
            result.min_position = cursor;
        }
        return result;
    }

    /**
     * Posts of the subscribed channels matching {@code query}, newest first; null on a network error. Answered as a
     * page of the feed, without a cursor: search has one page.
     */
    public void search(String query, int limit, Utilities.Callback<TL_feed.TL_feedMessages> done) {
        TLRPC.TL_messages_searchGlobal req = new TLRPC.TL_messages_searchGlobal();
        req.broadcasts_only = true;
        req.q = query;
        req.filter = new TLRPC.TL_inputMessagesFilterEmpty();
        req.offset_peer = new TLRPC.TL_inputPeerEmpty();
        req.limit = limit;
        int requestId = ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (destroyed) return;
            if (!(response instanceof TLRPC.messages_Messages)) {
                done.run(null);
                return;
            }
            TLRPC.messages_Messages messages = (TLRPC.messages_Messages) response;
            cachePeers(messages.users, messages.chats);
            TL_feed.TL_feedMessages result = new TL_feed.TL_feedMessages();
            for (TLRPC.Message message : messages.messages) {
                if (message != null && message.peer_id != null && isPost(message)) result.messages.add(message);
            }
            done.run(result);
        }));
        ConnectionsManager.getInstance(account).bindRequestToGuid(requestId, classGuid);
    }

    private void cachePeers(ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats) {
        MessagesStorage.getInstance(account).putUsersAndChats(users, chats, true, true);
        MessagesController.getInstance(account).putUsers(users, false);
        MessagesController.getInstance(account).putChats(chats, false);
    }

    /** The subscribed broadcast channels, main and archived, the most recently active first, with their newest messages. */
    private HashMap<Long, NewsLocalFeedModel.Position> channels() {
        MessagesController controller = MessagesController.getInstance(account);
        ArrayList<TLRPC.Dialog> found = new ArrayList<>();
        LongSparseArray<TLRPC.Dialog> dialogs = controller.dialogs_dict;
        for (int i = 0; i < dialogs.size(); i++) {
            TLRPC.Dialog dialog = dialogs.valueAt(i);
            if (dialog == null || !DialogObject.isChatDialog(dialog.id) || DialogObject.isFolderDialogId(dialog.id)) continue;
            TLRPC.Chat chat = controller.getChat(-dialog.id);
            if (!ChatObject.isChannelAndNotMegaGroup(chat) || ChatObject.isNotInChat(chat)) continue;
            found.add(dialog);
        }
        Collections.sort(found, (a, b) -> Integer.compare(b.last_message_date, a.last_message_date));
        HashMap<Long, NewsLocalFeedModel.Position> tops = new HashMap<>();
        for (int i = 0; i < found.size() && i < CHANNEL_LIMIT; i++) {
            TLRPC.Dialog dialog = found.get(i);
            tops.put(dialog.id, dialog.top_message > 0 ? new NewsLocalFeedModel.Position(dialog.last_message_date, dialog.id, dialog.top_message) : null);
        }
        return tops;
    }

    private static NewsLocalFeedModel.Position position(TLRPC.Message message) {
        return new NewsLocalFeedModel.Position(message.date, MessageObject.getDialogId(message), message.id);
    }

    private static NewsLocalFeedModel.Position position(TL_feed.FeedPosition position) {
        if (position == null || position.peer == null) return null;
        return new NewsLocalFeedModel.Position(position.date, MessageObject.getPeerId(position.peer), position.id);
    }
}
