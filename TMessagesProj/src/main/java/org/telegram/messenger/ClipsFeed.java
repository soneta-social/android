package org.telegram.messenger;

import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.tl.TL_feed;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;

public final class ClipsFeed {
    private static final int LIMIT = 30;
    public final ArrayList<MessageObject> items = new ArrayList<>();
    public boolean loading, refreshing, error, started;
    private final int account, guid;
    private final boolean forYou;
    private final NewsLocalFeed local;
    private final Runnable premiumRequired;
    private final Utilities.Callback<Boolean> changed;
    private final HashSet<String> seen = new HashSet<>();
    private final HashMap<String, FeedTelemetry.Attribution> attributions = new HashMap<>();
    private final HashMap<String, Integer> postIds = new HashMap<>();
    private HashSet<MessageObject> previous;
    private TL_feed.FeedPosition offset;
    private int target, remaining;
    private boolean exhausted, destroyed, queued, retryRefresh;

    public ClipsFeed(int account, int guid, boolean forYou, boolean device, Runnable premiumRequired, Utilities.Callback<Boolean> changed) {
        this.account = account;
        this.guid = guid;
        this.forYou = forYou;
        this.changed = changed;
        this.premiumRequired = premiumRequired;
        local = device && !forYou ? new NewsLocalFeed(account, guid) : null;
    }

    public void destroy() {
        destroyed = true;
        if (local != null) local.destroy();
    }

    public void feedback(MessageObject message, boolean liked) {
        if (!liked) items.remove(message);
        if (local != null) return;
        TLRPC.Chat chat = MessagesController.getInstance(account).getChat(-message.getDialogId());
        String key = postKey(message.messageOwner);
        FeedReports.event(account, new FeedTelemetry.Event(message.getDialogId(),
                chat != null && !chat.min ? chat.access_hash : 0, postIds.getOrDefault(key, message.getId()),
                liked ? FeedTelemetry.Event.LIKE : FeedTelemetry.Event.DISLIKE, null,
                forYou ? "feed" : "added", attributions.get(key), FeedReports.now(account), Utilities.random.nextLong()));
    }

    public void refresh() {
        if (loading) {
            queued = true;
            return;
        }
        started = refreshing = true;
        if (forYou) previous = new HashSet<>(items);
        target = 3;
        remaining = 3;
        request(true);
    }

    public void more() {
        if (loading || exhausted || error) return;
        remaining = 2;
        target = items.size() + 1;
        request(false);
    }

    public void retry() {
        if (loading) return;
        if (error ? retryRefresh : exhausted) {
            refresh();
        } else {
            error = false;
            exhausted = false;
            more();
        }
    }

    private void request(boolean refresh) {
        loading = true;
        error = false;
        changed.run(false);
        if (local != null) {
            local.load(refresh ? null : offset, LIMIT, refresh, result -> receive(result, refresh));
            return;
        }
        TLObject request;
        if (forYou) {
            TL_feed.TL_feed_getForYou req = new TL_feed.TL_feed_getForYou();
            req.limit = LIMIT;
            request = req;
        } else {
            TL_feed.TL_feed_getFeed req = new TL_feed.TL_feed_getFeed();
            req.limit = LIMIT;
            req.offset_position = refresh ? null : offset;
            request = req;
        }
        ConnectionsManager cm = ConnectionsManager.getInstance(account);
        int id = cm.sendRequest(request, (response, err) ->
            AndroidUtilities.runOnUIThread(() -> {
                if (destroyed) return;
                // The account configuration can still advertise a server feed
                // after the server has stopped offering it to this account.
                if (err != null && "PREMIUM_ACCOUNT_REQUIRED".equals(err.text)) {
                    premiumRequired.run();
                } else {
                    receive(response, refresh);
                }
            }));
        cm.bindRequestToGuid(id, guid);
    }

    private void cache(ArrayList<TLRPC.User> users, ArrayList<TLRPC.Chat> chats) {
        MessagesController controller = MessagesController.getInstance(account);
        controller.putUsers(users, false);
        controller.putChats(chats, false);
        MessagesStorage.getInstance(account).putUsersAndChats(users, chats, true, true);
    }

    private void receive(TLObject response, boolean refresh) {
        if (destroyed) return;
        boolean reset = false;
        int before = seen.size();
        if (response instanceof TL_feed.ForYouFeed) {
            TL_feed.ForYouFeed feed = (TL_feed.ForYouFeed) response;
            cache(feed.users, feed.chats);
            Long recommendation = (feed.flags & 1) != 0 ? feed.recommendation_id : null;
            int rank = 0;
            for (TL_feed.FeedItem item : feed.items) {
                if (item instanceof TL_feed.TL_feedItemMessage) {
                    add(((TL_feed.TL_feedItemMessage) item).message, new FeedTelemetry.Attribution(recommendation, ++rank, "preview"));
                } else if (item instanceof TL_feed.TL_feedItemMessageGroup) {
                    FeedTelemetry.Attribution attribution = new FeedTelemetry.Attribution(recommendation, ++rank, "preview");
                    for (TLRPC.Message message : ((TL_feed.TL_feedItemMessageGroup) item).messages) add(message, attribution);
                }
            }
            exhausted = seen.size() == before;
        } else if (response instanceof TL_feed.TL_feedMessages) {
            TL_feed.TL_feedMessages feed = (TL_feed.TL_feedMessages) response;
            cache(feed.users, feed.chats);
            if (!forYou && refresh) {
                items.clear();
                seen.clear();
                postIds.clear();
                before = 0;
                reset = true;
            }
            for (TLRPC.Message message : feed.messages) add(message, null);
            offset = feed.min_position;
            if (offset == null && !feed.messages.isEmpty()) {
                TLRPC.Message last = feed.messages.get(feed.messages.size() - 1);
                offset = new TL_feed.FeedPosition();
                offset.date = last.date;
                offset.peer = last.peer_id;
                offset.id = last.id;
            }
            exhausted = forYou ? before == seen.size() : feed.messages.size() < LIMIT || before == seen.size();
        } else {
            retryRefresh = refresh;
            error = true;
        }
        if (previous != null && ClipPolicy.promote(items, previous)) {
            reset = true;
            previous = null;
        }
        boolean again = ClipPolicy.shouldContinue(error, exhausted, remaining, previous != null, items.size(), target);
        if (!again) {
            previous = null;
            refreshing = false;
        }
        loading = again;
        changed.run(reset);
        if (again) {
            remaining--;
            request(false);
        } else if (queued) {
            queued = false;
            refresh();
        }
    }

    private static String postKey(TLRPC.Message message) {
        return MessageObject.getDialogId(message) + ":" + (message.grouped_id != 0 ? "g" + message.grouped_id : message.id);
    }

    private void add(TLRPC.Message message, FeedTelemetry.Attribution attribution) {
        if (message == null || message.peer_id == null || message.peer_id.channel_id == 0 ||
                !seen.add(message.peer_id.channel_id + ":" + message.id)) return;
        if (message.grouped_id != 0) FeedTelemetry.keepLowest(postIds, postKey(message), message.id);
        if (message.noforwards ||
                (message.restriction_reason != null && !message.restriction_reason.isEmpty()) ||
                !(message.media instanceof TLRPC.TL_messageMediaDocument) || message.media.spoiler ||
                message.media.ttl_seconds != 0) return;
        MessagesController controller = MessagesController.getInstance(account);
        TLRPC.Chat chat = controller.getChat(message.peer_id.channel_id);
        if (!ChatObject.isChannelAndNotMegaGroup(chat) || chat.noforwards ||
                controller.getRestrictionReason(chat.restriction_reason) != null) return;
        TLRPC.Document doc = message.media.document;
        if (doc == null || doc.mime_type == null || MessageObject.isGifDocument(doc) || !MessageObject.isVideoDocument(doc)) return;
        boolean accepted = false;
        for (TLRPC.DocumentAttribute attr : doc.attributes) {
            if (attr instanceof TLRPC.TL_documentAttributeAnimated) return;
            if (attr instanceof TLRPC.TL_documentAttributeVideo) {
                accepted = !attr.round_message && ClipPolicy.accepts(attr.duration, attr.w, attr.h);
            }
        }
        if (accepted) {
            if (attribution != null) attributions.put(postKey(message), attribution);
            items.add(new MessageObject(account, message, false, false));
        }
    }
}
