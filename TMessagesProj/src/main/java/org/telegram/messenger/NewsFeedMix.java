package org.telegram.messenger;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * [SONETA-TUNE] The shares of News's tuning panel (after FeedPrototype's NewsFeedTuningView, as Soneta for iOS has
 * them): one share per row, the shares always adding up to 1. The rows are the server's interest categories; the server
 * takes a category only on or off, so a row at 5 % or more is selected ({@link #selectedTopics}). The mix the panel
 * applied is kept per account, to open the panel with it next time.
 */
public final class NewsFeedMix {

    /** The slider's first detent: a row at this share or more turns its category on. */
    public static final double TOPIC_THRESHOLD = 0.05;

    private static final String PREFS_KEY = "soneta_news_feed_mix";

    private NewsFeedMix() {
    }

    /**
     * Row {@code index} takes {@code value} (0…1); the other rows share the rest in the proportions they had in
     * {@code start}, the shares when the finger came down, so pulling one row to 100 % and back gives the rest their old
     * mix again. When the others were all at 0 they split the rest evenly.
     */
    public static double[] shares(double[] start, int index, double value) {
        if (index < 0 || index >= start.length) {
            return start.clone();
        }
        value = Math.min(1.0, Math.max(0.0, value));
        if (start.length == 1) {
            return new double[] {1.0};
        }
        final double othersBefore = 1.0 - start[index];
        final double[] shares = start.clone();
        for (int other = 0; other < shares.length; other++) {
            if (other == index) continue;
            shares[other] = othersBefore > 0.0001 ? start[other] * (1.0 - value) / othersBefore : (1.0 - value) / (shares.length - 1);
        }
        shares[index] = value;
        return shares;
    }

    /** Equal shares for {@code count} rows. */
    public static double[] evenShares(int count) {
        final double[] shares = new double[Math.max(0, count)];
        for (int i = 0; i < shares.length; i++) shares[i] = 1.0 / count;
        return shares;
    }

    /** Whole percents that add up to exactly 100 (largest remainder): the rows show these. */
    public static int[] percents(double[] shares) {
        double total = 0;
        for (double share : shares) total += share;
        final int[] percents = new int[shares.length];
        if (total <= 0) {
            return percents;
        }
        final double[] exact = new double[shares.length];
        int sum = 0;
        for (int i = 0; i < shares.length; i++) {
            exact[i] = shares[i] / total * 100.0;
            percents[i] = (int) Math.floor(exact[i]);
            sum += percents[i];
        }
        final Integer[] order = new Integer[shares.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (l, r) -> {
            final double a = exact[l] - Math.floor(exact[l]), b = exact[r] - Math.floor(exact[r]);
            return a != b ? Double.compare(b, a) : Integer.compare(l, r);
        });
        int remaining = 100 - sum;
        for (int position = 0; remaining > 0 && order.length > 0; position++, remaining--) {
            percents[order[position % order.length]]++;
        }
        return percents;
    }

    /** The categories a mix turns on: a row at {@link #TOPIC_THRESHOLD} or more. */
    public static ArrayList<Integer> selectedTopics(int[] ids, double[] shares) {
        final ArrayList<Integer> selected = new ArrayList<>();
        for (int i = 0; i < Math.min(ids.length, shares.length); i++) {
            if (shares[i] >= TOPIC_THRESHOLD - 0.0001) selected.add(ids[i]);
        }
        return selected;
    }

    /**
     * The shares the panel opens with: the last applied mix when it names any of the rows, else the server's selected
     * categories evenly, else every row evenly.
     */
    public static double[] startShares(int[] ids, Map<Integer, Double> mix, Collection<Integer> selected) {
        if (mix != null && !mix.isEmpty()) {
            final double[] shares = new double[ids.length];
            double total = 0;
            boolean named = false;
            for (int i = 0; i < ids.length; i++) {
                final Double share = mix.get(ids[i]);
                if (share != null) named = true;
                shares[i] = share != null ? Math.max(0, share) : 0;
                total += shares[i];
            }
            if (named && total > 0) {
                for (int i = 0; i < shares.length; i++) shares[i] /= total;
                return shares;
            }
        }
        if (selected != null && !selected.isEmpty()) {
            int count = 0;
            for (int id : ids) if (selected.contains(id)) count++;
            if (count > 0) {
                final double[] shares = new double[ids.length];
                for (int i = 0; i < ids.length; i++) shares[i] = selected.contains(ids[i]) ? 1.0 / count : 0;
                return shares;
            }
        }
        return evenShares(ids.length);
    }

    /** "12:0.25,7:0.75": the mix as it is stored. */
    public static String encode(Map<Integer, Double> mix) {
        final StringBuilder builder = new StringBuilder();
        for (Map.Entry<Integer, Double> entry : mix.entrySet()) {
            if (builder.length() > 0) builder.append(',');
            builder.append(entry.getKey()).append(':').append(String.format(Locale.US, "%.4f", entry.getValue()));
        }
        return builder.toString();
    }

    /** The stored mix; entries that do not parse are left out. */
    public static LinkedHashMap<Integer, Double> decode(String value) {
        final LinkedHashMap<Integer, Double> mix = new LinkedHashMap<>();
        if (value == null || value.isEmpty()) {
            return mix;
        }
        for (String entry : value.split(",")) {
            final int colon = entry.indexOf(':');
            if (colon <= 0) continue;
            try {
                final int id = Integer.parseInt(entry.substring(0, colon).trim());
                final double share = Double.parseDouble(entry.substring(colon + 1).trim());
                if (!Double.isNaN(share) && !Double.isInfinite(share) && share >= 0) mix.put(id, share);
            } catch (NumberFormatException ignore) {
            }
        }
        return mix;
    }

    public static LinkedHashMap<Integer, Double> load(int account) {
        return decode(MessagesController.getMainSettings(account).getString(PREFS_KEY, null));
    }

    public static void save(int account, int[] ids, double[] shares) {
        final LinkedHashMap<Integer, Double> mix = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(ids.length, shares.length); i++) mix.put(ids[i], shares[i]);
        final SharedPreferences.Editor editor = MessagesController.getMainSettings(account).edit();
        editor.putString(PREFS_KEY, encode(mix)).apply();
    }
}
