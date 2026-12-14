package org.telegram.messenger.news;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.messenger.NewsFeedMix;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public class NewsFeedMixTest {

    private static void assertShares(double[] shares, double... expected) {
        assertArrayEquals(expected, shares, 0.0001);
        double total = 0;
        for (double share : shares) total += share;
        assertEquals(1.0, total, 0.0001);
    }

    @Test
    public void othersKeepTheirProportions() {
        double[] start = {0.5, 0.3, 0.2};
        assertShares(NewsFeedMix.shares(start, 0, 0.0), 0.0, 0.6, 0.4);
        assertShares(NewsFeedMix.shares(start, 0, 1.0), 1.0, 0.0, 0.0);
        // Back from 100 % with the same touch-down shares: the old mix again.
        assertShares(NewsFeedMix.shares(start, 0, 0.5), start);
    }

    @Test
    public void othersAtZeroSplitTheRestEvenly() {
        assertShares(NewsFeedMix.shares(new double[] {1.0, 0.0, 0.0}, 0, 0.4), 0.4, 0.3, 0.3);
    }

    @Test
    public void valuesAreClamped() {
        assertShares(NewsFeedMix.shares(new double[] {0.5, 0.5}, 1, 1.7), 0.0, 1.0);
        assertArrayEquals(new double[] {1.0}, NewsFeedMix.shares(new double[] {1.0}, 0, 0.2), 0);
    }

    @Test
    public void percentsAddUpToAHundred() {
        assertArrayEquals(new int[] {34, 33, 33}, NewsFeedMix.percents(NewsFeedMix.evenShares(3)));
        assertArrayEquals(new int[] {13, 12, 75}, NewsFeedMix.percents(new double[] {0.125, 0.125, 0.75}));
        assertArrayEquals(new int[] {0, 0}, NewsFeedMix.percents(new double[] {0.0, 0.0}));
    }

    @Test
    public void topicsOnFromFivePercent() {
        assertEquals(Arrays.asList(1, 2), NewsFeedMix.selectedTopics(new int[] {1, 2, 3}, new double[] {0.9, 0.05, 0.049}));
    }

    @Test
    public void startSharesPreferTheAppliedMixThenTheSelection() {
        int[] ids = {1, 2, 3, 4};
        Map<Integer, Double> mix = new LinkedHashMap<>();
        mix.put(1, 0.2);
        mix.put(3, 0.6);
        mix.put(99, 0.2); // a category the server no longer lists
        assertShares(NewsFeedMix.startShares(ids, mix, Arrays.asList(2, 4)), 0.25, 0.0, 0.75, 0.0);
        assertShares(NewsFeedMix.startShares(ids, Collections.singletonMap(99, 1.0), Arrays.asList(2, 4)), 0.0, 0.5, 0.0, 0.5);
        assertShares(NewsFeedMix.startShares(ids, null, Collections.emptyList()), 0.25, 0.25, 0.25, 0.25);
    }

    @Test
    public void theStoredMixRoundTrips() {
        Map<Integer, Double> mix = new LinkedHashMap<>();
        mix.put(12, 0.25);
        mix.put(7, 0.75);
        assertEquals("12:0.2500,7:0.7500", NewsFeedMix.encode(mix));
        assertEquals(mix, NewsFeedMix.decode(NewsFeedMix.encode(mix)));
        assertTrue(NewsFeedMix.decode("x:1,5:abc,:3,6:-1").isEmpty());
        assertTrue(NewsFeedMix.decode(null).isEmpty());
    }
}
