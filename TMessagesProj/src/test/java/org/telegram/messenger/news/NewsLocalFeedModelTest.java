package org.telegram.messenger.news;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.messenger.NewsLocalFeedModel;
import org.telegram.messenger.NewsLocalFeedModel.Fetch;
import org.telegram.messenger.NewsLocalFeedModel.Plan;
import org.telegram.messenger.NewsLocalFeedModel.Position;
import org.telegram.messenger.NewsLocalFeedModel.Post;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

public class NewsLocalFeedModelTest {

    private static final int FETCH_LIMIT = 20;

    /** Channels' histories as the server has them, newest first; ids that are service messages, not posts. */
    private static final class Server {
        final Map<Long, List<Position>> histories = new HashMap<>();
        final Set<Position> service = new HashSet<>();
        final Set<Long> refused = new HashSet<>();
        final List<Fetch> fetched = new ArrayList<>();

        /** A channel whose messages are at these dates, oldest first, with ids 1, 2, 3… */
        void channel(long dialogId, int... dates) {
            List<Position> history = new ArrayList<>();
            for (int i = dates.length - 1; i >= 0; i--) history.add(new Position(dates[i], dialogId, i + 1));
            histories.put(dialogId, history);
        }

        void post(long dialogId, int date) {
            List<Position> history = histories.get(dialogId);
            int id = history.isEmpty() ? 1 : history.get(0).id + 1;
            history.add(0, new Position(date, dialogId, id));
        }

        Map<Long, Position> tops() {
            Map<Long, Position> tops = new HashMap<>();
            for (Map.Entry<Long, List<Position>> e : histories.entrySet()) tops.put(e.getKey(), e.getValue().isEmpty() ? null : e.getValue().get(0));
            return tops;
        }

        /** messages.getHistory: under offset_id, or before offset_date, or the newest; up to the limit, newest first. */
        void answer(NewsLocalFeedModel model, Fetch fetch) {
            fetched.add(fetch);
            if (refused.contains(fetch.dialogId)) {
                model.refused(fetch);
                return;
            }
            List<Position> messages = new ArrayList<>();
            for (Position p : histories.get(fetch.dialogId)) {
                if (fetch.offsetId > 0 && p.id >= fetch.offsetId) continue;
                if (fetch.offsetId == 0 && fetch.offsetDate > 0 && p.date >= fetch.offsetDate) continue;
                messages.add(p);
                if (messages.size() == FETCH_LIMIT) break;
            }
            List<Post> posts = new ArrayList<>();
            for (Position p : messages) if (!service.contains(p)) posts.add(new Post(p, p));
            Position newest = messages.isEmpty() ? null : messages.get(0);
            Position oldest = messages.isEmpty() ? null : messages.get(messages.size() - 1);
            model.loaded(fetch, posts, newest, oldest, messages.size() < FETCH_LIMIT);
        }

        /** Every post under {@code below}, newest first: what the pages must list. */
        List<Position> expected(Position below, int limit) {
            List<Position> all = new ArrayList<>();
            for (List<Position> history : histories.values()) {
                for (Position p : history) {
                    if (service.contains(p) || refused.contains(p.dialogId)) continue;
                    if (below == null || p.compareTo(below) < 0) all.add(p);
                }
            }
            all.sort((a, b) -> b.compareTo(a));
            return all.subList(0, Math.min(limit, all.size()));
        }
    }

    private static final class Page {
        final List<Position> posts = new ArrayList<>();
        boolean last;
        int fetches;
    }

    /** As NewsLocalFeed: the plan's fetches answered, until the page is there. */
    private static Page page(NewsLocalFeedModel model, Server server, Position below, int limit) {
        return page(model, server, below, limit, 10);
    }

    private static Page page(NewsLocalFeedModel model, Server server, Position below, int limit, int parallel) {
        Page page = new Page();
        for (int round = 0; round < 100; round++) {
            Plan plan = model.plan(below, limit, parallel);
            if (plan.fetches.isEmpty()) {
                for (Post post : plan.posts) page.posts.add(post.position);
                page.last = plan.last;
                return page;
            }
            for (Fetch fetch : plan.fetches) {
                server.answer(model, fetch);
                page.fetches++;
            }
        }
        throw new AssertionError("no page");
    }

    @Test
    public void theNewestPageAsksOnlyForTheChannelsItNeeds() {
        Server server = new Server();
        server.channel(-1, 100, 110, 120, 130);
        server.channel(-2, 105, 115, 125);
        server.channel(-3, 10, 20); // nothing since long ago: never on the first page
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        model.setChannels(server.tops());
        // Two at a time: the two newest channels first, and then the third is not needed.
        Page page = page(model, server, null, 3, 2);
        assertEquals(server.expected(null, 3), page.posts);
        assertFalse(page.last);
        for (Fetch fetch : server.fetched) assertTrue(fetch.dialogId != -3);
    }

    @Test
    public void aPageWaitsForABusierChannelsOlderPosts() {
        Server server = new Server();
        // -1 posts every second: its first 20 messages reach back only to 1000 - 19.
        int[] busy = new int[60];
        for (int i = 0; i < busy.length; i++) busy[i] = 1000 - 59 + i;
        server.channel(-1, busy);
        server.channel(-2, 500, 990);
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        model.setChannels(server.tops());
        Page page = page(model, server, null, 30);
        assertEquals(server.expected(null, 30), page.posts);
    }

    @Test
    public void pagesUnderTheCursorGoOnWhereTheRunsEnded() {
        Server server = new Server();
        int[] a = new int[50], b = new int[50];
        for (int i = 0; i < 50; i++) {
            a[i] = 1000 + 2 * i;
            b[i] = 1001 + 2 * i;
        }
        server.channel(-1, a);
        server.channel(-2, b);
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        model.setChannels(server.tops());
        Page first = page(model, server, null, 10);
        int before = server.fetched.size();
        Page second = page(model, server, first.posts.get(9), 10);
        assertEquals(server.expected(first.posts.get(9), 10), second.posts);
        // The runs had them already: nothing was asked for.
        assertEquals(before, server.fetched.size());
    }

    @Test
    public void aCursorFromAnotherLaunchStartsRunsUnderIt() {
        Server server = new Server();
        server.channel(-1, 100, 200, 300, 400);
        server.channel(-2, 150, 300, 350);
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        model.setChannels(server.tops());
        // The cursor is -2's post at 300; -1's post of the same second is over it (the greater dialog id): left out.
        Position cursor = new Position(300, -2, 2);
        Page page = page(model, server, cursor, 10);
        assertEquals(server.expected(cursor, 10), page.posts);
        assertTrue(page.last);
        for (Fetch fetch : server.fetched) assertEquals(301, fetch.offsetDate);
    }

    @Test
    public void aNewPostAsksAgainOnlyForItsChannel() {
        Server server = new Server();
        server.channel(-1, 100, 110, 120);
        server.channel(-2, 105, 115, 125);
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        model.setChannels(server.tops());
        page(model, server, null, 10);
        server.fetched.clear();
        Page same = page(model, server, null, 10);
        assertEquals(0, same.fetches);
        server.post(-1, 130);
        model.setChannels(server.tops());
        Page fresh = page(model, server, null, 10);
        assertEquals(server.expected(null, 10), fresh.posts);
        assertEquals(1, server.fetched.size());
        assertEquals(-1, server.fetched.get(0).dialogId);
    }

    @Test
    public void serviceMessagesAreNoPostsButMoveTheRun() {
        Server server = new Server();
        server.channel(-1, 100, 110, 120, 130);
        server.service.add(new Position(130, -1, 4));
        server.service.add(new Position(120, -1, 3));
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        model.setChannels(server.tops());
        Page page = page(model, server, null, 10);
        assertEquals(server.expected(null, 10), page.posts);
        assertTrue(page.last);
    }

    @Test
    public void aRefusedChannelIsLeftOut() {
        Server server = new Server();
        server.channel(-1, 100, 110);
        server.channel(-2, 105, 115);
        server.refused.add(-2L);
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        model.setChannels(server.tops());
        Page page = page(model, server, null, 10);
        assertEquals(server.expected(null, 10), page.posts);
        assertTrue(page.last);
    }

    @Test
    public void aResetLoadsEverythingAgain() {
        Server server = new Server();
        server.channel(-1, 100, 110);
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        model.setChannels(server.tops());
        page(model, server, null, 10);
        model.reset();
        server.fetched.clear();
        page(model, server, null, 10);
        assertEquals(1, server.fetched.size());
    }

    @Test
    public void aChatListTopThatTheHistoryLacksDoesNotLoop() {
        Server server = new Server();
        server.channel(-1, 100, 110);
        NewsLocalFeedModel model = new NewsLocalFeedModel();
        Map<Long, Position> tops = new HashMap<>();
        tops.put(-1L, new Position(120, -1, 5)); // deleted since: the history ends at id 2
        model.setChannels(tops);
        Page page = page(model, server, null, 10);
        assertEquals(server.expected(null, 10), page.posts);
        assertEquals(1, server.fetched.size());
        server.fetched.clear();
        page(model, server, null, 10);
        assertEquals(0, server.fetched.size());
    }

    @Test
    public void pagingThroughMatchesTheWholeMerge() {
        Random random = new Random(7);
        for (int trial = 0; trial < 40; trial++) {
            Server server = new Server();
            int channels = 1 + random.nextInt(15);
            for (int c = 1; c <= channels; c++) {
                int count = random.nextInt(120);
                int[] dates = new int[count];
                int date = random.nextInt(1000);
                for (int i = 0; i < count; i++) {
                    date += random.nextInt(4) == 0 ? 0 : random.nextInt(600); // some posts share a second
                    dates[i] = date;
                }
                server.channel(-c, dates);
                for (Position p : server.histories.get((long) -c)) if (random.nextInt(10) == 0) server.service.add(p);
            }
            NewsLocalFeedModel model = new NewsLocalFeedModel();
            model.setChannels(server.tops());
            int limit = 1 + random.nextInt(40);
            Position below = null;
            List<Position> listed = new ArrayList<>();
            for (int pages = 0; pages < 1000; pages++) {
                if (random.nextInt(5) == 0) {
                    // Another launch: the cursor from the cache, nothing loaded.
                    model = new NewsLocalFeedModel();
                    model.setChannels(server.tops());
                }
                Page page = page(model, server, below, limit);
                assertEquals("trial " + trial, server.expected(below, limit), page.posts);
                listed.addAll(page.posts);
                if (page.posts.size() < limit) break;
                below = page.posts.get(page.posts.size() - 1);
            }
            assertEquals("trial " + trial, server.expected(null, Integer.MAX_VALUE), listed);
        }
    }
}
