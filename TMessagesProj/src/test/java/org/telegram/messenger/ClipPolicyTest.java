package org.telegram.messenger;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;

import static org.junit.Assert.*;

public class ClipPolicyTest {
    @Test public void acceptsPortraitAndSquareThroughThreeMinutes() {
        assertTrue(ClipPolicy.accepts(0.1, 720, 1280));
        assertTrue(ClipPolicy.accepts(180, 720, 720));
        assertFalse(ClipPolicy.accepts(180.01, 720, 1280));
        assertFalse(ClipPolicy.accepts(0, 720, 720));
        assertFalse(ClipPolicy.accepts(10, 0, 720));
        assertFalse(ClipPolicy.accepts(10, 1280, 720));
    }

    @Test public void sparseBatchesRespectPageBudgetAndErrors() {
        assertTrue(ClipPolicy.shouldContinue(false, false, 3, false, 2, 3));
        assertFalse(ClipPolicy.shouldContinue(false, false, 3, false, 3, 3));
        assertTrue(ClipPolicy.shouldContinue(false, false, 1, true, 10, 3));
        assertFalse(ClipPolicy.shouldContinue(false, false, 0, true, 10, 3));
        assertFalse(ClipPolicy.shouldContinue(true, false, 2, true, 0, 3));
        assertFalse(ClipPolicy.shouldContinue(false, true, 2, true, 0, 3));
    }

    @Test public void textOnlyRefreshWaitsForFreshBatch() {
        ArrayList<Integer> clips = new ArrayList<>(Arrays.asList(3, 1, 2));
        HashSet<Integer> previous = new HashSet<>(clips);
        assertFalse(ClipPolicy.promote(clips, previous));
        assertEquals(Arrays.asList(3, 1, 2), clips);
        clips.add(5);
        clips.add(4);
        assertTrue(ClipPolicy.promote(clips, previous));
        assertEquals(Arrays.asList(5, 4, 3, 1, 2), clips);
    }
}
