package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NewsMarket;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * [SONETA-MARKET] The card on top of a cashtag's News search results (after FeedPrototype's $GRAM card, as Soneta for
 * iOS has it): the ticker, the price and its change over the period (or at the candle under the finger), the chart, the
 * periods and the line / candles switch. No "Buy": Soneta sells nothing.
 */
@SuppressLint("ViewConstructor")
public class NewsMarketCard extends FrameLayout {

    /**
     * A cashtag's market: the candles of each period the card has shown, loaded from Bybit's public spot API, Binance's
     * public market data if Bybit fails ({@link NewsMarket}); Telegram's API has no market data. Owned by the search for
     * the cashtag it shows; the card only reads it and reports the user's choices.
     */
    public static final class Model {
        /** The first period's candles are on their way: no card yet. */
        public static final int LOADING = 0;
        public static final int LOADED = 1;
        /** Neither exchange trades the ticker against USDT (or none answered): no card. */
        public static final int UNAVAILABLE = 2;

        /** A blocked network holds a request until it times out: the fallback comes soon. */
        private static final int TIMEOUT_MS = 8000;
        private static final long REFRESH_MS = 60000;
        private static final ExecutorService NETWORK = Executors.newCachedThreadPool(runnable -> {
            final Thread thread = new Thread(runnable, "NewsMarket");
            thread.setDaemon(true);
            return thread;
        });

        public final String ticker, symbol;
        private int status = LOADING;
        private NewsMarket.Period period = NewsMarket.Period.DAY;
        private boolean candlesStyle;
        private final EnumMap<NewsMarket.Period, ArrayList<NewsMarket.Candle>> candles = new EnumMap<>(NewsMarket.Period.class);
        /** The exchange the shown candles came from. */
        private String exchange;
        /** Bumped on every change. */
        private int version;
        /** The card has drawn its chart up from the axis once; it does not again when the list binds it anew. */
        boolean didPlayAppearance;
        /** The model changed (on the main thread). */
        public Runnable updated;

        private final EnumSet<NewsMarket.Period> loading = EnumSet.noneOf(NewsMarket.Period.class);
        private final ArrayList<HttpURLConnection> connections = new ArrayList<>();
        private volatile boolean stopped;
        /** Loads the shown period again every minute while the card exists, so the last candle follows the price. */
        private final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (stopped) return;
                if (status == LOADED) load(period);
                AndroidUtilities.runOnUIThread(this, REFRESH_MS);
            }
        };

        private Model(String ticker, String symbol) {
            this.ticker = ticker;
            this.symbol = symbol;
        }

        /** The market of a cashtag query ("$TON"), or null when the query is none or names a quote currency. */
        public static Model of(String query) {
            final String ticker = NewsMarket.cashtagTicker(query);
            final String symbol = NewsMarket.symbol(ticker);
            return symbol == null ? null : new Model(ticker, symbol);
        }

        public int getStatus() {
            return status;
        }

        public void start() {
            stopped = false;
            load(period);
            AndroidUtilities.cancelRunOnUIThread(refresh);
            AndroidUtilities.runOnUIThread(refresh, REFRESH_MS);
        }

        public void stop() {
            stopped = true;
            AndroidUtilities.cancelRunOnUIThread(refresh);
            loading.clear();
            final ArrayList<HttpURLConnection> open;
            synchronized (connections) {
                open = new ArrayList<>(connections);
                connections.clear();
            }
            if (!open.isEmpty()) {
                NETWORK.execute(() -> {
                    for (HttpURLConnection connection : open) {
                        try {
                            connection.disconnect();
                        } catch (Exception ignore) {
                        }
                    }
                });
            }
        }

        void select(NewsMarket.Period period) {
            if (period == this.period) return;
            this.period = period;
            changed();
            load(period);
        }

        void toggleStyle() {
            candlesStyle = !candlesStyle;
            changed();
        }

        ArrayList<NewsMarket.Candle> currentCandles() {
            final ArrayList<NewsMarket.Candle> list = candles.get(period);
            return list != null ? list : new ArrayList<>();
        }

        private void changed() {
            version++;
            if (updated != null) updated.run();
        }

        private void load(NewsMarket.Period period) {
            if (stopped || loading.contains(period)) return;
            loading.add(period);
            fetch(NewsMarket.bybitKlineUrl(symbol, period), true, bybit -> {
                if (bybit != null) {
                    received(bybit, period, "Bybit");
                    return;
                }
                fetch(NewsMarket.binanceKlineUrl(symbol, period), false, binance -> {
                    if (binance != null) {
                        received(binance, period, "Binance");
                        return;
                    }
                    loading.remove(period);
                    if (status == LOADING) {
                        status = UNAVAILABLE;
                        changed();
                    }
                });
            });
        }

        private void received(ArrayList<NewsMarket.Candle> list, NewsMarket.Period period, String exchange) {
            loading.remove(period);
            candles.put(period, list);
            this.exchange = exchange;
            status = LOADED;
            changed();
        }

        private void fetch(String url, boolean bybit, Utilities.Callback<ArrayList<NewsMarket.Candle>> done) {
            NETWORK.execute(() -> {
                ArrayList<NewsMarket.Candle> result = null;
                HttpURLConnection connection = null;
                try {
                    if (!stopped) {
                        connection = (HttpURLConnection) new URL(url).openConnection();
                        synchronized (connections) {
                            connections.add(connection);
                        }
                        connection.setConnectTimeout(TIMEOUT_MS);
                        connection.setReadTimeout(TIMEOUT_MS);
                        connection.setUseCaches(false);
                        connection.setRequestProperty("User-Agent", "Soneta");
                        if (connection.getResponseCode() == HttpURLConnection.HTTP_OK) {
                            try (InputStream in = connection.getInputStream()) {
                                final String json = readText(in);
                                result = bybit ? NewsMarket.parseBybitCandles(json) : NewsMarket.parseBinanceCandles(json);
                            }
                        }
                    }
                } catch (Exception ignore) {
                    // no market here: the fallback, or no card
                } finally {
                    if (connection != null) {
                        synchronized (connections) {
                            connections.remove(connection);
                        }
                        connection.disconnect();
                    }
                }
                final ArrayList<NewsMarket.Candle> candles = result;
                AndroidUtilities.runOnUIThread(() -> {
                    if (!stopped) done.run(candles);
                });
            });
        }

        private static String readText(InputStream in) throws java.io.IOException {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /* The card */

    private static final int UP = 0xFF34C759, DOWN = 0xFFFF3B30;
    private static final int MARGIN_X = 8, MARGIN_Y = 6, RADIUS = 18;
    private static final int PADDING = 16, TOP = 12, ICON = 40;
    private static final int PRICE_TOP = TOP + ICON + 12, PRICE_HEIGHT = 41, CHANGE_HEIGHT = 20, CANDLE_LINE_HEIGHT = 18;
    private static final int CHART_TOP = PRICE_TOP + PRICE_HEIGHT + 2 + CHANGE_HEIGHT + 8, CHART_HEIGHT = 196;
    private static final int CONTROLS_TOP = CHART_TOP + CHART_HEIGHT + 8, CONTROLS_HEIGHT = 34;
    private static final int HEIGHT = CONTROLS_TOP + CONTROLS_HEIGHT + 16;

    private final Theme.ResourcesProvider resourcesProvider;
    private final Paint islandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final View iconView;
    private final TextView titleView, subtitleView, changeView, candleLineView;
    private final AnimatedTextView priceView;
    private final NewsPriceChartView chartView;
    private final PeriodControl periods;
    private final StyleButton styleButton;

    private Model model;
    private int appliedVersion = -1;
    private Integer scrubIndex;

    public NewsMarketCard(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setWillNotDraw(false);
        setPadding(dp(MARGIN_X), dp(MARGIN_Y), dp(MARGIN_X), dp(MARGIN_Y));
        setClipToPadding(false);

        iconView = new View(context) {
            private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final TextPaint letters = new TextPaint(Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(Canvas canvas) {
                if (model == null) return;
                // The ticker's first letters on a disc of the accent colour: the exchanges' logos are theirs to show.
                disc.setColor(Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider));
                canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, getWidth() / 2f, disc);
                final String text = model.ticker.substring(0, Math.min(model.ticker.length(), model.ticker.length() > 3 ? 2 : 3));
                letters.setColor(Color.WHITE);
                letters.setTypeface(AndroidUtilities.bold());
                letters.setTextSize(dp(text.length() > 2 ? 13 : 16));
                letters.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(text, getWidth() / 2f, getHeight() / 2f - (letters.descent() + letters.ascent()) / 2f, letters);
            }
        };
        addView(iconView, LayoutHelper.createFrame(ICON, ICON, Gravity.TOP | Gravity.LEFT, PADDING, TOP, 0, 0));

        final LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_VERTICAL);
        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setSingleLine();
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        subtitleView.setSingleLine();
        subtitleView.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addView(titles, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, ICON, Gravity.TOP | Gravity.LEFT, PADDING + ICON + 12, TOP, PADDING, 0));

        priceView = new AnimatedTextView(context, false, true, false);
        priceView.setTextSize(dp(34));
        priceView.setTypeface(AndroidUtilities.bold());
        priceView.getPaint().setFontFeatureSettings("tnum");
        priceView.setAnimationProperties(0.35f, 0, 250, CubicBezierInterpolator.EASE_OUT_QUINT);
        priceView.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        addView(priceView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, PRICE_HEIGHT, Gravity.TOP | Gravity.LEFT, PADDING - 1, PRICE_TOP, PADDING, 0));

        changeView = new TextView(context);
        changeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        changeView.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
        changeView.setFontFeatureSettings("tnum");
        changeView.setSingleLine();
        changeView.setEllipsize(TextUtils.TruncateAt.END);
        changeView.setGravity(Gravity.CENTER_VERTICAL);
        addView(changeView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, CHANGE_HEIGHT, Gravity.TOP | Gravity.LEFT, PADDING, PRICE_TOP + PRICE_HEIGHT + 2, PADDING, 0));

        chartView = new NewsPriceChartView(context);
        chartView.formatPrice = NewsMarket::priceText;
        chartView.candlesTopInset = dp(CANDLE_LINE_HEIGHT + 2);
        chartView.labelSideInset = dp(PADDING);
        chartView.scrubbingChanged = index -> {
            scrubIndex = index;
            updateTexts(index == null);
        };
        addView(chartView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, CHART_HEIGHT, Gravity.TOP | Gravity.LEFT, 0, CHART_TOP, 0, 0));

        // Over the chart, its prices as candles: drawn above it, it takes no touches.
        candleLineView = new TextView(context);
        candleLineView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        candleLineView.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
        candleLineView.setFontFeatureSettings("tnum");
        candleLineView.setSingleLine();
        candleLineView.setEllipsize(TextUtils.TruncateAt.END);
        candleLineView.setAlpha(0f);
        candleLineView.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(candleLineView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, CANDLE_LINE_HEIGHT, Gravity.TOP | Gravity.LEFT, PADDING, CHART_TOP, PADDING, 0));

        periods = new PeriodControl(context);
        addView(periods, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, CONTROLS_HEIGHT, Gravity.TOP | Gravity.LEFT, PADDING, CONTROLS_TOP, PADDING + CONTROLS_HEIGHT + 12, 0));

        styleButton = new StyleButton(context);
        styleButton.setOnClickListener(v -> {
            if (model == null) return;
            try {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            } catch (Exception ignore) {
            }
            model.toggleStyle();
        });
        ScaleStateListAnimator.apply(styleButton, .12f, 1.5f);
        addView(styleButton, LayoutHelper.createFrame(CONTROLS_HEIGHT, CONTROLS_HEIGHT, Gravity.TOP | Gravity.RIGHT, 0, CONTROLS_TOP, PADDING, 0));
    }

    private int color(int key) {
        return Theme.getColor(key, resourcesProvider);
    }

    /** Shows {@code model} (the search's): a new one starts without a transition, the same one animates its changes. */
    public void bind(Model model) {
        final boolean isNewModel = this.model != model;
        final boolean animated = !isNewModel && appliedVersion >= 0;
        this.model = model;
        if (model == null) return;
        updateColors();
        titleView.setText("$" + model.ticker);
        subtitleView.setText(model.ticker + " / USDT" + (model.exchange != null ? " · " + model.exchange : ""));
        iconView.invalidate();
        periods.setSelected(model.period, animated);
        styleButton.setCandles(model.candlesStyle, animated);
        if (appliedVersion != model.version || isNewModel) {
            appliedVersion = model.version;
            if (isNewModel) {
                scrubIndex = null;
            }
            chartView.setCandlesStyle(model.candlesStyle, animated);
            chartView.setCandles(model.currentCandles(), animated);
            if (isNewModel && !model.didPlayAppearance && !model.currentCandles().isEmpty()) {
                model.didPlayAppearance = true;
                chartView.prepareAppearance();
                AndroidUtilities.runOnUIThread(chartView::playAppearance, 250);
            }
        }
        updateTexts(animated);
        if (animated) {
            candleLineView.animate().alpha(model.candlesStyle ? 1f : 0f).setDuration(250).start();
        } else {
            candleLineView.animate().cancel();
            candleLineView.setAlpha(model.candlesStyle ? 1f : 0f);
        }
    }

    public void updateColors() {
        final int text = color(Theme.key_windowBackgroundWhiteBlackText);
        final int secondary = color(Theme.key_windowBackgroundWhiteGrayText);
        islandPaint.setColor(color(Theme.key_windowBackgroundWhite));
        titleView.setTextColor(text);
        subtitleView.setTextColor(secondary);
        priceView.setTextColor(text);
        candleLineView.setTextColor(secondary);
        chartView.upColor = UP;
        chartView.downColor = DOWN;
        chartView.labelColor = secondary;
        chartView.baselineColor = Theme.multAlpha(secondary, 0.6f);
        chartView.crosshairColor = Theme.multAlpha(secondary, 0.6f);
        chartView.backgroundColor = color(Theme.key_windowBackgroundWhite);
        periods.invalidate();
        styleButton.invalidate();
        invalidate();
    }

    /** The price and its change since the period opened: now, or at the scrubbed candle with its date. */
    private void updateTexts(boolean animated) {
        if (model == null) return;
        final ArrayList<NewsMarket.Candle> candles = model.currentCandles();
        final NewsMarket.Candle scrubbed = scrubIndex != null && scrubIndex >= 0 && scrubIndex < candles.size() ? candles.get(scrubIndex) : null;
        final Double price = scrubbed != null ? Double.valueOf(scrubbed.close) : candles.isEmpty() ? null : Double.valueOf(candles.get(candles.size() - 1).close);
        priceView.setText(price != null ? NewsMarket.priceText(price) : "—", animated && SharedConfig.animationsEnabled());

        final SpannableStringBuilder change = new SpannableStringBuilder();
        final NewsMarket.Change delta = price != null ? NewsMarket.change(candles, price) : null;
        if (delta != null) {
            change.append(NewsMarket.changeText(delta, price), new ForegroundColorSpan(delta.isUp() ? UP : DOWN), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            final String caption = scrubbed != null ? dateText(scrubbed.time, model.period) : periodCaption(model.period);
            change.append("  ").append(caption, new ForegroundColorSpan(color(Theme.key_windowBackgroundWhiteGrayText)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        changeView.setText(change);

        final NewsMarket.Candle candle = scrubbed != null ? scrubbed : candles.isEmpty() ? null : candles.get(candles.size() - 1);
        if (candle != null) {
            final int digits = NewsMarket.priceDigits(candle.close);
            candleLineView.setText("O " + NewsMarket.number(candle.open, digits) + "  H " + NewsMarket.number(candle.high, digits)
                + "  L " + NewsMarket.number(candle.low, digits) + "  C " + NewsMarket.number(candle.close, digits));
        } else {
            candleLineView.setText("");
        }
        setContentDescription("$" + model.ticker + ", " + (price != null ? NewsMarket.priceText(price) : "") + ", " + change);
    }

    private static String periodCaption(NewsMarket.Period period) {
        switch (period) {
            case WEEK: return getString(R.string.NewsMarketPastWeek);
            case MONTH: return getString(R.string.NewsMarketPastMonth);
            case YEAR: return getString(R.string.NewsMarketPastYear);
            default: return getString(R.string.NewsMarketPastDay);
        }
    }

    /** A scrubbed candle's time: with the hour within a month, with the year beyond. */
    private static String dateText(double time, NewsMarket.Period period) {
        java.util.Locale locale = LocaleController.getInstance().getCurrentLocale();
        if (locale == null) locale = java.util.Locale.getDefault();
        final String skeleton = period == NewsMarket.Period.YEAR ? "MMMdyyyy" : "MMMdHHmm";
        return new SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(new Date((long) (time * 1000)));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(HEIGHT) + getPaddingTop() + getPaddingBottom(), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // An island of its own over the wallpaper, as the posts' bubbles are.
        rect.set(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(), getHeight() - getPaddingBottom());
        canvas.drawRoundRect(rect, dp(RADIUS), dp(RADIUS), islandPaint);
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        canvas.save();
        rect.set(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(), getHeight() - getPaddingBottom());
        clipPath.rewind();
        clipPath.addRoundRect(rect, dp(RADIUS), dp(RADIUS), Path.Direction.CW);
        canvas.clipPath(clipPath);
        super.dispatchDraw(canvas);
        canvas.restore();
    }

    private final Path clipPath = new Path();

    /** The track's and the style button's fill. */
    private int controlColor() {
        return Theme.multAlpha(color(Theme.key_windowBackgroundWhiteBlackText), 0.07f);
    }

    /** 1D / 1W / 1M / 1Y: a track with a thumb sliding to the chosen one. */
    private class PeriodControl extends View {
        private final NewsMarket.Period[] items = NewsMarket.Period.values();
        private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final AnimatedFloat thumb = new AnimatedFloat(this, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
        private int selected;

        PeriodControl(Context context) {
            super(context);
            textPaint.setTextSize(dp(13));
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
        }

        void setSelected(NewsMarket.Period period, boolean animated) {
            selected = period.ordinal();
            thumb.set(selected, !animated);
            invalidate();
            setContentDescription(period.title);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float w = getWidth(), h = getHeight();
            final float r = h / 2f;
            trackPaint.setColor(controlColor());
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, r, r, trackPaint);
            final float slot = w / items.length;
            final float t = thumb.set(selected);
            final float inset = dp(2);
            rect.set(t * slot + inset, inset, (t + 1) * slot - inset, h - inset);
            final int background = color(Theme.key_windowBackgroundWhite);
            final boolean dark = AndroidUtilities.computePerceivedBrightness(background) < 0.5f;
            thumbPaint.setColor(dark ? Theme.multAlpha(color(Theme.key_windowBackgroundWhiteBlackText), 0.16f) : background);
            if (!dark) thumbPaint.setShadowLayer(dp(2), 0, dp(0.66f), 0x1F000000);
            else thumbPaint.clearShadowLayer();
            canvas.drawRoundRect(rect, r - inset, r - inset, thumbPaint);
            final int text = color(Theme.key_windowBackgroundWhiteBlackText);
            for (int i = 0; i < items.length; i++) {
                final float near = Math.max(0f, 1f - Math.abs(t - i));
                textPaint.setColor(ColorUtils.blendARGB(Theme.multAlpha(text, 0.6f), text, near));
                canvas.drawText(items[i].title, slot * (i + 0.5f), h / 2f - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint);
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) return true;
            if (event.getActionMasked() == MotionEvent.ACTION_UP && model != null) {
                final int index = Math.max(0, Math.min(items.length - 1, (int) (event.getX() / getWidth() * items.length)));
                if (index != selected) {
                    try {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    } catch (Exception ignore) {
                    }
                    model.select(items[index]);
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }

    /** A circle with the style a tap switches to: a rising zigzag for the line, three candlesticks for the candles. */
    private class StyleButton extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final AnimatedFloat candles = new AnimatedFloat(this, 0, 220, CubicBezierInterpolator.EASE_OUT_QUINT);
        private boolean showsCandles;

        StyleButton(Context context) {
            super(context);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setStrokeWidth(dp(1.8f));
        }

        void setCandles(boolean candlesStyle, boolean animated) {
            showsCandles = candlesStyle;
            candles.set(candlesStyle ? 1f : 0f, !animated);
            setContentDescription(getString(candlesStyle ? R.string.NewsMarketLine : R.string.NewsMarketCandles));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float w = getWidth(), h = getHeight();
            fill.setColor(controlColor());
            canvas.drawCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, fill);
            final int text = color(Theme.key_windowBackgroundWhiteBlackText);
            // The icon is the style a tap switches to: candles shown, the line's icon.
            final float lineIcon = candles.set(showsCandles ? 1f : 0f);
            final float left = (w - dp(20)) / 2f, top = (h - dp(20)) / 2f;
            if (lineIcon > 0) {
                stroke.setColor(text);
                stroke.setAlpha((int) (Color.alpha(text) * lineIcon));
                path.rewind();
                path.moveTo(left + dp(2), top + dp(15));
                path.lineTo(left + dp(7), top + dp(9));
                path.lineTo(left + dp(11), top + dp(12.5f));
                path.lineTo(left + dp(18), top + dp(4.5f));
                canvas.drawPath(path, stroke);
            }
            if (lineIcon < 1) {
                fill.setColor(text);
                fill.setAlpha((int) (Color.alpha(text) * (1f - lineIcon)));
                final float[][] sticks = {{4, 5, 17, 8, 14}, {10, 2, 14, 4, 11}, {16, 6, 18, 9, 15.5f}};
                for (float[] stick : sticks) {
                    rect.set(left + dp(stick[0] - 0.75f), top + dp(stick[1]), left + dp(stick[0] + 0.75f), top + dp(stick[2]));
                    canvas.drawRect(rect, fill);
                    rect.set(left + dp(stick[0] - 2.25f), top + dp(stick[3]), left + dp(stick[0] + 2.25f), top + dp(stick[4]));
                    canvas.drawRoundRect(rect, dp(1), dp(1), fill);
                }
            }
        }
    }
}
