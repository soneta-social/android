package org.telegram.messenger;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * [SONETA-MARKET] A cashtag's market card in News search (after FeedPrototype's $GRAM card, as Soneta for iOS has it):
 * the pure parts. The candles come from Bybit's public spot API (no key), Binance's public market data if Bybit fails;
 * Telegram's API has no market data.
 */
public final class NewsMarket {

    private NewsMarket() {
    }

    /** Quoted in these: a ticker that is one of them has no market of its own here. */
    public static final Set<String> QUOTE_TICKERS = new HashSet<>(Arrays.asList("USDT", "USDC", "USD"));

    /**
     * The ticker a search query names when it is a cashtag: "$TON" or "$ton" gives "TON". A cashtag is "$" and 2 to 10
     * letters or digits, starting with a letter (Telegram's cashtags are up to 8; the exchanges' symbols up to 10).
     */
    public static String cashtagTicker(String query) {
        if (query == null) return null;
        final String trimmed = query.trim();
        if (!trimmed.startsWith("$")) return null;
        final String ticker = trimmed.substring(1).toUpperCase(Locale.US);
        if (ticker.length() < 2 || ticker.length() > 10) return null;
        for (int i = 0; i < ticker.length(); i++) {
            final char c = ticker.charAt(i);
            final boolean letter = c >= 'A' && c <= 'Z', digit = c >= '0' && c <= '9';
            if (i == 0 ? !letter : !letter && !digit) return null;
        }
        return ticker;
    }

    /** The spot pair a ticker trades as, against USDT; null for a quote currency. */
    public static String symbol(String ticker) {
        if (ticker == null || QUOTE_TICKERS.contains(ticker)) return null;
        return ticker + "USDT";
    }

    /** One interval of trading: the price at its start, its extremes and its last price. */
    public static final class Candle {
        /** The interval's start, seconds since 1970. */
        public final double time;
        public final double open, high, low, close;

        public Candle(double time, double open, double high, double low, double close) {
            this.time = time;
            this.open = open;
            this.high = high;
            this.low = low;
            this.close = close;
        }

        public boolean isUp() {
            return close >= open;
        }

        /** The way to {@code other}, by {@code t} (0…1): its time, prices in between. */
        public Candle interpolated(Candle other, double t) {
            return new Candle(other.time,
                open + (other.open - open) * t,
                high + (other.high - high) * t,
                low + (other.low - low) * t,
                close + (other.close - close) * t);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Candle)) return false;
            final Candle c = (Candle) o;
            return time == c.time && open == c.open && high == c.high && low == c.low && close == c.close;
        }

        @Override
        public int hashCode() {
            return Double.hashCode(time) * 31 + Double.hashCode(close);
        }
    }

    /** The periods the card switches between. */
    public enum Period {
        DAY("1D", 48, "30", "30m"),
        WEEK("1W", 42, "240", "4h"),
        MONTH("1M", 60, "720", "12h"),
        YEAR("1Y", 52, "W", "1w");

        public final String title;
        /** 7–8 dp per candle on a phone's card, as the prototype measured: thinner, the candles read as specks. */
        public final int candleCount;
        public final String bybitInterval, binanceInterval;

        Period(String title, int candleCount, String bybitInterval, String binanceInterval) {
            this.title = title;
            this.candleCount = candleCount;
            this.bybitInterval = bybitInterval;
            this.binanceInterval = binanceInterval;
        }
    }

    public static String bybitKlineUrl(String symbol, Period period) {
        return "https://api.bybit.com/v5/market/kline?category=spot&symbol=" + symbol + "&interval=" + period.bybitInterval + "&limit=" + period.candleCount;
    }

    public static String binanceKlineUrl(String symbol, Period period) {
        return "https://data-api.binance.vision/api/v3/klines?symbol=" + symbol + "&interval=" + period.binanceInterval + "&limit=" + period.candleCount;
    }

    /**
     * Bybit's /v5/market/kline answer: result.list of [start ms, open, high, low, close, volume, turnover] strings, newest
     * first. Oldest first here; null for an error (retCode not 0, an unknown symbol) or no candles.
     */
    public static ArrayList<Candle> parseBybitCandles(String json) {
        try {
            final JSONObject object = new JSONObject(json);
            if (object.has("retCode") && object.optInt("retCode", -1) != 0) return null;
            final JSONObject result = object.optJSONObject("result");
            final JSONArray list = result != null ? result.optJSONArray("list") : null;
            if (list == null) return null;
            final ArrayList<Candle> candles = new ArrayList<>();
            for (int i = 0; i < list.length(); i++) {
                final Candle candle = candle(list.optJSONArray(i));
                if (candle != null) candles.add(candle);
            }
            Collections.reverse(candles);
            return candles.isEmpty() ? null : candles;
        } catch (JSONException e) {
            return null;
        }
    }

    /**
     * Binance's /api/v3/klines answer: rows of [open time ms, open, high, low, close, …], the prices as strings, oldest
     * first. Null for an error object or no candles.
     */
    public static ArrayList<Candle> parseBinanceCandles(String json) {
        try {
            final String trimmed = json.trim();
            if (!trimmed.startsWith("[")) return null;
            final JSONArray rows = new JSONArray(trimmed);
            final ArrayList<Candle> candles = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                final Candle candle = candle(rows.optJSONArray(i));
                if (candle != null) candles.add(candle);
            }
            return candles.isEmpty() ? null : candles;
        } catch (JSONException e) {
            return null;
        }
    }

    private static Candle candle(JSONArray row) {
        if (row == null || row.length() < 5) return null;
        final double[] values = new double[5];
        for (int i = 0; i < 5; i++) {
            final Object value = row.opt(i);
            double number;
            if (value instanceof Number) {
                number = ((Number) value).doubleValue();
            } else if (value instanceof String) {
                try {
                    number = Double.parseDouble((String) value);
                } catch (NumberFormatException e) {
                    return null;
                }
            } else {
                return null;
            }
            if (Double.isNaN(number) || Double.isInfinite(number)) return null;
            values[i] = number;
        }
        return new Candle(values[0] / 1000.0, values[1], values[2], values[3], values[4]);
    }

    /** The change over the candles shown, or up to a scrubbed candle: from the first candle's open to a price. */
    public static final class Change {
        public final double delta, percent;

        public Change(double delta, double percent) {
            this.delta = delta;
            this.percent = percent;
        }

        public boolean isUp() {
            return delta >= 0;
        }
    }

    public static Change change(ArrayList<Candle> candles, double price) {
        if (candles == null || candles.isEmpty()) return null;
        final double open = candles.get(0).open;
        if (open <= 0) return null;
        final double delta = price - open;
        return new Change(delta, delta / open * 100.0);
    }

    /**
     * How many decimals a price shows: two from $10, four from $0.01 (the moves of a coin under $10 are in the fourth),
     * and enough below that to show four significant digits, up to ten.
     */
    public static int priceDigits(double value) {
        value = Math.abs(value);
        if (value >= 10.0 || value == 0.0) return 2;
        if (value >= 0.01) return 4;
        final int leadingZeros = (int) Math.floor(-Math.log10(value));
        return Math.min(10, leadingZeros + 4);
    }

    public static String priceText(double value) {
        return priceText(value, priceDigits(value));
    }

    /** "$1.1153", "$97,412.50", "$0.00001234": grouped thousands, {@code digits} decimals. */
    public static String priceText(double value, int digits) {
        return "$" + number(value, digits);
    }

    /** "97,412.50": grouped thousands, {@code digits} decimals, no currency. */
    public static String number(double value, int digits) {
        final NumberFormat format = NumberFormat.getNumberInstance(Locale.US);
        format.setGroupingUsed(true);
        format.setMinimumFractionDigits(digits);
        format.setMaximumFractionDigits(digits);
        return format.format(value);
    }

    /** "+$0.0120 (+1.05%)", "−$3.20 (−0.41%)": the sign is a real minus, the amount in the price's decimals. */
    public static String changeText(Change change, double price) {
        final String sign = change.isUp() ? "+" : "−";
        final String percent = String.format(Locale.US, "%.2f", Math.abs(change.percent));
        return sign + priceText(Math.abs(change.delta), priceDigits(price)) + " (" + sign + percent + "%)";
    }
}
