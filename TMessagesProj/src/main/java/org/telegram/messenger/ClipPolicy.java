package org.telegram.messenger;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

final class ClipPolicy {
    static boolean accepts(double duration, int width, int height) {
        return duration > 0 && duration <= 180 && width > 0 && height >= width;
    }

    static boolean shouldContinue(boolean error, boolean exhausted, int remaining, boolean refreshing,
                                  int count, int target) {
        return !error && !exhausted && remaining > 0 && (refreshing || count < target);
    }

    // A refresh can span several text-only batches. Move only the first fresh
    // batch ahead of the previous session, preserving its recommendation order.
    static <T> boolean promote(List<T> items, Set<T> previous) {
        ArrayList<T> fresh = new ArrayList<>();
        for (T item : items) if (!previous.contains(item)) fresh.add(item);
        if (fresh.isEmpty()) return false;
        items.retainAll(previous);
        items.addAll(0, fresh);
        return true;
    }
}
