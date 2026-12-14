package org.telegram.messenger;

/**
 * [SONETA-TABBAR] When the News feed folds the main tab bar to its circle (as Soneta for iOS does, after iOS 26's
 * minimize on scroll): scrolled down by {@code travel} from the highest point since the bar was last whole, it folds;
 * scrolled up by {@code travel} from the lowest point since it folded, or back near the top, it unfolds. Positions are in
 * pixels and grow as the content scrolls down.
 */
public final class NewsTabBarMinimize {

    private final float travel;
    private boolean minimized;
    private boolean hasAnchor;
    private float anchor;

    /** {@code travel}: how far a scroll must run, in pixels, to fold or unfold the bar. */
    public NewsTabBarMinimize(float travel) {
        this.travel = travel;
    }

    public boolean isMinimized() {
        return minimized;
    }

    /**
     * {@code position} grows as the content scrolls down, from any origin; {@code nearTop} is whether the list is close
     * to its top, where the bar is always whole. Returns whether the bar is folded now.
     */
    public boolean update(float position, boolean nearTop) {
        if (!hasAnchor) {
            hasAnchor = true;
            anchor = position;
            minimized = false;
            return false;
        }
        if (nearTop) {
            minimized = false;
            anchor = position;
        } else if (minimized) {
            if (position < anchor - travel) {
                minimized = false;
                anchor = position;
            } else {
                anchor = Math.max(anchor, position);
            }
        } else {
            if (position > anchor + travel) {
                minimized = true;
                anchor = position;
            } else {
                anchor = Math.min(anchor, position);
            }
        }
        return minimized;
    }

    /** The bar was made whole from elsewhere (a tap on its circle, another page): the next scroll down folds it again. */
    public void reset() {
        minimized = false;
        hasAnchor = false;
    }
}
