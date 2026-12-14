package org.telegram.messenger.news;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.messenger.NewsTabBarMinimize;

public class NewsTabBarMinimizeTest {

    /** As News feeds it near the top: 24 of travel, always whole within 80 of the top. */
    private static boolean offset(NewsTabBarMinimize model, float offset) {
        return model.update(offset, offset <= 80);
    }

    @Test
    public void foldsOnScrollDownAndUnfoldsOnScrollUp() {
        NewsTabBarMinimize model = new NewsTabBarMinimize(24);
        assertFalse(offset(model, 0));
        assertFalse(offset(model, 60));
        // Past the top zone, more than 24 below the last point: folds.
        assertFalse(offset(model, 80));
        assertFalse(offset(model, 100));
        assertTrue(offset(model, 130));
        assertTrue(offset(model, 400));
        // Up by less than 24: stays folded; by more: unfolds.
        assertTrue(offset(model, 380));
        assertFalse(offset(model, 370));
        // Down again from the lowest point since.
        assertFalse(offset(model, 390));
        assertTrue(offset(model, 400));
    }

    @Test
    public void theTopZoneIsAlwaysWhole() {
        NewsTabBarMinimize model = new NewsTabBarMinimize(24);
        offset(model, 500);
        assertTrue(offset(model, 600));
        assertFalse(offset(model, 50));
    }

    @Test
    public void deepInTheFeedFollowsTravelWithoutTheTop() {
        NewsTabBarMinimize model = new NewsTabBarMinimize(24);
        assertFalse(model.update(-500, false));
        assertTrue(model.update(-470, false));
        assertFalse(model.update(-500, false));
    }

    @Test
    public void resetStartsFromTheNextOffset() {
        NewsTabBarMinimize model = new NewsTabBarMinimize(24);
        offset(model, 200);
        assertTrue(offset(model, 300));
        model.reset();
        assertFalse(offset(model, 310));
        assertTrue(offset(model, 340));
    }
}
