package org.telegram.messenger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * [SONETA-LOCAL-FEED] The merge behind News's Added built on the device ({@link NewsLocalFeed}): the subscribed
 * channels' posts, newest first, out of each channel's history. Pure, for the tests; NewsLocalFeed sends the requests.
 * <p>
 * A channel's posts are loaded in a <i>run</i>: its history with nothing missing, from where the run started (the
 * channel's newest post, or under a page's cursor) down to the oldest message loaded. A page under a cursor lists a
 * post only once no channel can still have a newer one that is not loaded: under a run with older posts left, or under
 * a channel not loaded there yet, the page waits for that channel. So only the channels a page needs are asked for: a
 * channel whose newest post (as the chat list has it) is older than the page's last post is never loaded for it.
 */
public final class NewsLocalFeedModel {

    /** A post's place in the feed: newer is greater (by date, then channel, then id). */
    public static final class Position implements Comparable<Position> {
        public final int date;
        public final long dialogId;
        public final int id;

        public Position(int date, long dialogId, int id) {
            this.date = date;
            this.dialogId = dialogId;
            this.id = id;
        }

        @Override
        public int compareTo(Position o) {
            if (date != o.date) return Integer.compare(date, o.date);
            if (dialogId != o.dialogId) return Long.compare(dialogId, o.dialogId);
            return Integer.compare(id, o.id);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Position)) return false;
            Position p = (Position) o;
            return date == p.date && dialogId == p.dialogId && id == p.id;
        }

        @Override
        public int hashCode() {
            return (int) (31 * (31 * date + dialogId) + id);
        }

        @Override
        public String toString() {
            return dialogId + ":" + id + "@" + date;
        }
    }

    /** A post: its place and the message it is, which the model only carries. */
    public static final class Post {
        public final Position position;
        public final Object message;

        public Post(Position position, Object message) {
            this.position = position;
            this.message = message;
        }
    }

    /** A request for a channel's history, messages.getHistory's offsets: on with its run, or a new run. */
    public static final class Fetch {
        public final long dialogId;
        public final int offsetId, offsetDate;
        /** A new run, which covers what is under {@code upper} (null: everything, from the channel's newest post). */
        final boolean fresh;
        final Position upper;
        final int generation;

        Fetch(long dialogId, int offsetId, int offsetDate, boolean fresh, Position upper, int generation) {
            this.dialogId = dialogId;
            this.offsetId = offsetId;
            this.offsetDate = offsetDate;
            this.fresh = fresh;
            this.upper = upper;
            this.generation = generation;
        }
    }

    /** What a page needs: its posts, newest first, once no channel is to be loaded first. */
    public static final class Plan {
        public final ArrayList<Fetch> fetches;
        public final ArrayList<Post> posts;
        /** Nothing is older than the page's posts. */
        public final boolean last;

        Plan(ArrayList<Fetch> fetches, ArrayList<Post> posts, boolean last) {
            this.fetches = fetches;
            this.posts = posts;
            this.last = last;
        }
    }

    private static final class Channel {
        final long dialogId;
        /** The channel's newest message as the chat list has it; null when unknown. */
        Position top;
        int generation;
        boolean started;
        /** The run covers the channel's messages under this (null: from its newest one when it started). */
        Position upper;
        /** The newest and the oldest message the run loaded, posts or not; null when it loaded none. */
        Position newest, lower;
        /** The run reaches the channel's first message: nothing older is left. */
        boolean exhausted;
        /** The run's posts, newest first. */
        final ArrayList<Post> posts = new ArrayList<>();

        Channel(long dialogId) {
            this.dialogId = dialogId;
        }

        void clearRun() {
            generation++;
            started = exhausted = false;
            upper = newest = lower = null;
            posts.clear();
        }
    }

    private final Map<Long, Channel> channels = new HashMap<>();

    /**
     * The channels the feed follows, each with its newest message (null when unknown). A channel that is no longer
     * followed is forgotten; the others keep what they loaded.
     */
    public void setChannels(Map<Long, Position> tops) {
        for (Iterator<Long> it = channels.keySet().iterator(); it.hasNext(); ) {
            if (!tops.containsKey(it.next())) it.remove();
        }
        for (Map.Entry<Long, Position> entry : tops.entrySet()) {
            Channel channel = channels.get(entry.getKey());
            if (channel == null) channels.put(entry.getKey(), channel = new Channel(entry.getKey()));
            channel.top = entry.getValue();
        }
    }

    /** Forgets every run: everything is loaded anew (a pull to refresh). */
    public void reset() {
        for (Channel channel : channels.values()) channel.clearRun();
    }

    /**
     * Whether the channel's run has everything under {@code below} (null: the newest posts) from where it starts. A run
     * from the channel's newest message no longer does once a newer one came, unless the page is under the run's top.
     */
    private static boolean covers(Channel channel, Position below) {
        if (!channel.started) return false;
        if (channel.upper != null) return below != null && below.compareTo(channel.upper) <= 0;
        boolean nothingNewer = channel.top == null || channel.newest != null && channel.top.id <= channel.newest.id;
        if (nothingNewer) return true;
        return below != null && channel.newest != null && below.compareTo(channel.newest) <= 0;
    }

    /**
     * The newest place where the channel may have a post the model does not have, under {@code below}; null when it
     * has them all. {@code inclusive} tells whether that place itself may be one.
     */
    private static Position unknownTop(Channel channel, Position below, boolean[] inclusive) {
        if (covers(channel, below)) {
            if (channel.exhausted) return null;
            inclusive[0] = false;
            return channel.lower;
        }
        if (channel.top != null && (below == null || channel.top.compareTo(below) < 0)) {
            inclusive[0] = true;
            return channel.top;
        }
        inclusive[0] = false;
        return below != null ? below : MAX;
    }

    private static final Position MAX = new Position(Integer.MAX_VALUE, Long.MAX_VALUE, Integer.MAX_VALUE);

    /** Whether something newer than {@code position} may be missing from the channel. */
    private static boolean mayHaveNewer(Position unknownTop, boolean inclusive, Position position) {
        int compare = unknownTop.compareTo(position);
        return compare > 0 || compare == 0 && inclusive;
    }

    /**
     * The page of up to {@code limit} posts under {@code below} (null: the newest), or the channels to load first, at
     * most {@code maxFetches}, those that may have the newest missing posts first.
     */
    public Plan plan(Position below, int limit, int maxFetches) {
        ArrayList<Post> candidates = new ArrayList<>();
        for (Channel channel : channels.values()) {
            if (!covers(channel, below)) continue;
            for (Post post : channel.posts) {
                if (below == null || post.position.compareTo(below) < 0) candidates.add(post);
            }
        }
        Collections.sort(candidates, (a, b) -> b.position.compareTo(a.position));
        // The page's last post if every channel had what it needs: a channel that can't have anything newer is not needed.
        Position threshold = candidates.size() >= limit ? candidates.get(limit - 1).position : null;
        ArrayList<Channel> needed = new ArrayList<>();
        HashMap<Channel, Position> tops = new HashMap<>();
        boolean[] inclusive = new boolean[1];
        for (Channel channel : channels.values()) {
            Position top = unknownTop(channel, below, inclusive);
            if (top == null) continue;
            if (threshold != null && !mayHaveNewer(top, inclusive[0], threshold)) continue;
            needed.add(channel);
            tops.put(channel, top);
        }
        if (needed.isEmpty()) {
            ArrayList<Post> page = new ArrayList<>(candidates.subList(0, Math.min(limit, candidates.size())));
            return new Plan(new ArrayList<>(), page, threshold == null);
        }
        Collections.sort(needed, (a, b) -> {
            int compare = tops.get(b).compareTo(tops.get(a));
            return compare != 0 ? compare : Long.compare(a.dialogId, b.dialogId);
        });
        ArrayList<Fetch> fetches = new ArrayList<>();
        for (int i = 0; i < needed.size() && fetches.size() < maxFetches; i++) {
            fetches.add(fetchFor(needed.get(i), below));
        }
        return new Plan(fetches, new ArrayList<>(), false);
    }

    private static Fetch fetchFor(Channel channel, Position below) {
        if (covers(channel, below)) {
            // On with the run, under its oldest message.
            return new Fetch(channel.dialogId, channel.lower.id, 0, false, null, channel.generation);
        }
        if (below == null || channel.top != null && channel.top.compareTo(below) < 0) {
            // Everything the channel has is under the page's top: from its newest message.
            return new Fetch(channel.dialogId, 0, 0, true, null, channel.generation);
        }
        // Under the page's cursor: from its date (offset_date takes the messages before it), the same second included.
        return new Fetch(channel.dialogId, 0, below.date + 1, true, below, channel.generation);
    }

    /**
     * A fetch's answer: the posts among the messages (newest first), the newest and oldest of all the messages it
     * returned (null when none), and whether they reach the channel's first message.
     */
    public void loaded(Fetch fetch, List<Post> posts, Position newest, Position oldest, boolean reachedFirst) {
        Channel channel = channels.get(fetch.dialogId);
        if (channel == null || channel.generation != fetch.generation) return;
        if (fetch.fresh) {
            channel.clearRun();
            channel.started = true;
            channel.upper = fetch.upper;
            // From the channel's newest: the chat list's newest message counts as seen, even if the history skips it
            // (a message deleted since), or the run would never cover the newest page.
            channel.newest = fetch.upper == null && channel.top != null && (newest == null || channel.top.compareTo(newest) > 0) ? channel.top : newest;
            channel.lower = oldest;
            channel.exhausted = reachedFirst || oldest == null;
            for (Post post : posts) {
                // Only what is under the run's top is the run's (the cursor's second has newer posts too).
                if (fetch.upper == null || post.position.compareTo(fetch.upper) < 0) channel.posts.add(post);
            }
        } else {
            if (!channel.started || channel.lower == null || channel.lower.id != fetch.offsetId) return;
            if (oldest == null || oldest.compareTo(channel.lower) >= 0) {
                // Nothing older came: the run has it all.
                channel.exhausted = true;
                return;
            }
            for (Post post : posts) {
                if (post.position.compareTo(channel.lower) < 0) channel.posts.add(post);
            }
            channel.lower = oldest;
            channel.exhausted = reachedFirst;
        }
    }

    /**
     * A fetch the server refused for good (a channel gone private, one the user was removed from): the channel adds
     * nothing until it has a newer message than now.
     */
    public void refused(Fetch fetch) {
        Channel channel = channels.get(fetch.dialogId);
        if (channel == null || channel.generation != fetch.generation) return;
        channel.clearRun();
        channel.started = true;
        channel.exhausted = true;
        channel.newest = channel.top;
    }
}
