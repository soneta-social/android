package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextPaint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NewsMarket;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.TreeSet;

/**
 * [SONETA-MARKET] A price chart (FeedPrototype's PriceChart, github.com/IlyaGrshin/FeedPrototype, GPL-2.0, as Soneta for
 * iOS vendors it): the candles of one period as a line through their closes over a fading fill, or as candlesticks, with a
 * dashed line at the period's opening price and the period's high and low marked. Everything is drawn from the current
 * state every frame of a transition, three springs driving it:
 * <ul>
 * <li>the style (0 line, 1 candles): every candle grows out of its point on the line (its close), its body toward its
 * open and its wick toward its high and low, from left to right, while the line and its fill fade;</li>
 * <li>new candles: the line morphs from its old shape to the new one, the price axis follows; candles of the same
 * interval slide in by their time, another period's crossfade;</li>
 * <li>the first appearance: drawn up from the bottom edge, left to right.</li>
 * </ul>
 * A long press or a sideways drag scrubs: a crosshair and a dot follow the finger, gliding along the line, snapping to
 * candle centres as candles, and each new candle is reported with a tick.
 */
public class NewsPriceChartView extends View {

    public interface Formatter {
        String format(double price);
    }

    private static final float SCRUB_DIMMED_ALPHA = 0.25f;

    public int upColor = 0xFF34C759, downColor = 0xFFFF3B30, baselineColor = 0xFFB9B9BE, labelColor = 0xFF8E8E93;
    public int crosshairColor = 0xFFB9B9BE, backgroundColor = Color.WHITE;
    public Formatter formatPrice = price -> String.format(java.util.Locale.US, "%.3f", price);
    /** The finger moved onto another candle (its index), or let go (null). */
    public Utilities.Callback<Integer> scrubbingChanged;
    /** Room above the highest price and below the lowest one, for their labels. */
    public float verticalInset = dp(22);
    /** Room right of the last price for its live dot: the line and the candles end there, the opening line runs on. */
    public float trailingInset = dp(14);
    /** Extra room above the plot as candles (for the candle's prices over the chart). */
    public float candlesTopInset = 0;
    /** The high and low labels keep this far from the chart's sides. */
    public float labelSideInset = dp(2);
    public boolean showsLiveDot = true;

    private ArrayList<NewsMarket.Candle> candles = new ArrayList<>();
    private boolean candlesStyle;
    private int scrubIndex = -1;
    private float scrubX = Float.NaN;
    /** Where the dimmed part starts; kept after the finger lifts, while it fades back in. */
    private float scrubDimX = Float.NaN;
    private final Spring dimSpring = new Spring(1f, 0.2f, 1f);

    private Snapshot previous;
    private Polyline line = new Polyline(new float[0], new double[0]);
    private Range range = new Range(0, 1);
    private Label highLabel, lowLabel;

    private final Spring dataSpring = new Spring(1f, 0.55f, 0.9f);
    private final Spring styleSpring = new Spring(0f, 0.8f, 1f);
    private final Spring appearSpring = new Spring(1f, 1f, 1f);
    private final Spring labelsSpring = new Spring(1f, 0.2f, 1f);
    private long lastFrame;
    private long liveBumpAt = -1;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baselinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint candlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crosshairPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path(), fillPath = new Path(), upPath = new Path(), downPath = new Path(), dashPath = new Path();
    private final RectF rect = new RectF();

    private final int touchSlop;
    private float downX, downY;
    private boolean tracking, scrubbing;
    private final Runnable longPress = () -> {
        if (tracking && !scrubbing) beginScrub(downX);
    };

    public NewsPriceChartView(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        baselinePaint.setStyle(Paint.Style.STROKE);
        baselinePaint.setStrokeWidth(dp(1));
        baselinePaint.setPathEffect(new DashPathEffect(new float[] {dp(2), dp(3)}, 0));
        crosshairPaint.setStyle(Paint.Style.STROKE);
        crosshairPaint.setStrokeWidth(Math.max(1, dp(0.66f)));
        labelPaint.setTextSize(dp(11));
        labelPaint.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
        labelPaint.setFontFeatureSettings("tnum");
    }

    public ArrayList<NewsMarket.Candle> getCandles() {
        return candles;
    }

    private static boolean animations() {
        return SharedConfig.animationsEnabled();
    }

    /** Shows {@code newCandles}, morphing from what is on screen when {@code animated}. */
    public void setCandles(ArrayList<NewsMarket.Candle> newCandles, boolean animated) {
        if (newCandles == null) newCandles = new ArrayList<>();
        if (newCandles.equals(candles)) return;
        animated &= animations();
        // A live tick: only the last close moved. At the price's scale that is a fraction of a pixel, so the live dot swells
        // for a moment to show it arrived.
        if (animated && newCandles.size() == candles.size() && !candles.isEmpty()
            && newCandles.get(0).time == candles.get(0).time
            && last(newCandles).time == last(candles).time && last(newCandles).close != last(candles).close) {
            liveBumpAt = System.currentTimeMillis();
        }
        if (animated && !candles.isEmpty() && !newCandles.isEmpty()) {
            // Interrupting a transition starts the next one from where it is.
            final Snapshot snapshot = currentSnapshot();
            snapshot.timeMap = TimeMap.of(snapshot.candles);
            final TimeMap newMap = TimeMap.of(newCandles);
            snapshot.isShift = snapshot.timeMap != null && newMap != null && snapshot.timeMap.slides(newMap);
            previous = snapshot;
            dataSpring.value = 0;
            dataSpring.velocity = 0;
            dataSpring.target = 1;
        } else {
            previous = null;
            dataSpring.value = dataSpring.target = 1;
        }
        candles = new ArrayList<>(newCandles);
        line = Polyline.of(candles);
        range = Range.of(candles);
        updateLabels();
        if (scrubIndex >= candles.size()) scrubIndex = candles.isEmpty() ? -1 : candles.size() - 1;
        invalidate();
    }

    public void setCandlesStyle(boolean candles, boolean animated) {
        candlesStyle = candles;
        styleSpring.target = candles ? 1 : 0;
        if (!animated || !animations()) {
            styleSpring.value = styleSpring.target;
            styleSpring.velocity = 0;
        }
        invalidate();
    }

    /** Lays the chart flat on its bottom edge, ready for {@link #playAppearance()}. */
    public void prepareAppearance() {
        if (!animations()) return;
        appearSpring.value = appearSpring.target = 0;
        appearSpring.velocity = 0;
        invalidate();
    }

    /** Draws the chart up from the bottom, left to right; the opening line, the labels and the live dot come in at the end. */
    public void playAppearance() {
        appearSpring.target = 1;
        invalidate();
    }

    private static NewsMarket.Candle last(ArrayList<NewsMarket.Candle> candles) {
        return candles.get(candles.size() - 1);
    }

    /* State */

    private static final class Snapshot {
        Polyline line;
        Range range;
        int color;
        double baseline;
        ArrayList<NewsMarket.Candle> candles;
        Label high, low;
        TimeMap timeMap;
        boolean isShift;
    }

    private static final class Label {
        String text;
        float u;
        double price;

        Label(String text, float u, double price) {
            this.text = text;
            this.u = u;
            this.price = price;
        }
    }

    private void updateLabels() {
        if (candles.isEmpty()) {
            highLabel = lowLabel = null;
            return;
        }
        int high = 0, low = 0;
        for (int i = 1; i < candles.size(); i++) {
            if (candles.get(i).high > candles.get(high).high) high = i;
            if (candles.get(i).low < candles.get(low).low) low = i;
        }
        final float n = candles.size();
        highLabel = new Label(formatPrice.format(candles.get(high).high), (high + 0.5f) / n, candles.get(high).high);
        lowLabel = new Label(formatPrice.format(candles.get(low).low), (low + 0.5f) / n, candles.get(low).low);
    }

    private float progress() {
        return Math.max(0f, Math.min(1f, dataSpring.value));
    }

    private int colorFor(ArrayList<NewsMarket.Candle> candles) {
        if (candles.isEmpty()) return upColor;
        return last(candles).close >= candles.get(0).open ? upColor : downColor;
    }

    private Polyline currentLine() {
        return previous == null ? line : Polyline.blend(previous.line, line, progress());
    }

    private Range currentRange() {
        return previous == null ? range : previous.range.interpolated(range, progress());
    }

    private int currentColor() {
        final int color = colorFor(candles);
        return previous == null ? color : ColorUtils.blendARGB(previous.color, color, progress());
    }

    private double currentBaseline() {
        final double baseline = candles.isEmpty() ? 0 : candles.get(0).open;
        return previous == null ? baseline : previous.baseline + (baseline - previous.baseline) * progress();
    }

    private Label[] currentLabels() {
        if (highLabel == null) return null;
        if (previous == null || previous.high == null) return new Label[] {highLabel, lowLabel};
        final float p = progress();
        return new Label[] {blend(previous.high, highLabel, p), blend(previous.low, lowLabel, p)};
    }

    private static Label blend(Label a, Label b, float p) {
        return new Label(p < 0.5f ? a.text : b.text, a.u + (b.u - a.u) * p, a.price + (b.price - a.price) * p);
    }

    private Snapshot currentSnapshot() {
        final Snapshot snapshot = new Snapshot();
        final float p = progress();
        snapshot.line = currentLine();
        snapshot.range = currentRange();
        snapshot.color = currentColor();
        snapshot.baseline = currentBaseline();
        snapshot.candles = previous != null && p < 0.5f ? previous.candles : candles;
        final Label[] labels = currentLabels();
        if (labels != null) {
            snapshot.high = labels[0];
            snapshot.low = labels[1];
        }
        return snapshot;
    }

    /** Where the line and the candles end. */
    private float plotWidth() {
        return Math.max(1, getWidth() - trailingInset);
    }

    /** Where a point at height {@code y} is while the chart rises from its bottom edge: points further right start later. */
    private float risenY(float x, float y, float plotWidth, float height) {
        final float a = Math.max(0f, Math.min(1f, appearSpring.value));
        if (a >= 1f) return y;
        final float stagger = 0.5f;
        final float local = smoothstep(0f, 1f, a * (1f + stagger) - stagger * Math.max(0f, Math.min(1f, x / plotWidth)));
        return height + (y - height) * local;
    }

    /* Drawing */

    private interface PriceY {
        float y(double price);
    }

    private static final class CandleItem {
        final NewsMarket.Candle candle;
        final float x, growth;

        CandleItem(NewsMarket.Candle candle, float x, float growth) {
            this.candle = candle;
            this.x = x;
            this.growth = growth;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final long now = System.nanoTime();
        final float dt = lastFrame == 0 ? 1f / 60f : Math.min(1f / 30f, (now - lastFrame) / 1e9f);
        lastFrame = now;
        dataSpring.step(dt);
        styleSpring.step(dt);
        appearSpring.step(dt);
        labelsSpring.step(dt);
        dimSpring.step(dt);
        if (dataSpring.isSettled()) previous = null;

        final float width = getWidth(), height = getHeight();
        if (width <= 0 || height <= 0 || candles.isEmpty()) {
            lastFrame = 0;
            return;
        }
        final float p = progress();
        final float s = Math.max(0f, Math.min(1f, styleSpring.value));
        final float appear = Math.max(0f, Math.min(1f, appearSpring.value));
        final Range range = currentRange();
        final float plotTop = verticalInset + candlesTopInset * s;
        final float plotHeight = Math.max(1f, height - plotTop - verticalInset);
        final PriceY y = price -> {
            final double fraction = (price - range.min) / Math.max(range.max - range.min, 1e-12);
            return plotTop + plotHeight * (1f - (float) fraction);
        };
        final int color = currentColor();
        final float plotWidth = plotWidth();

        // Across a data transition: candles of the same interval (a live tick, a refresh) are matched by their time, the
        // window slides; another period's old candles fade out fast while the new ones grow out of the morphing line.
        final ArrayList<float[]> linePoints = new ArrayList<>();
        final ArrayList<CandleItem> items = new ArrayList<>();
        ArrayList<CandleItem> previousItems = null;
        float previousAlpha = 0;
        final float slot = plotWidth / candles.size();
        final TimeMap newMap = previous != null && previous.isShift ? TimeMap.of(candles) : null;
        if (previous != null && previous.isShift && previous.timeMap != null && newMap != null) {
            final TimeMap oldMap = previous.timeMap;
            final TimeLine oldLine = TimeLine.of(previous.candles, oldMap), newLine = TimeLine.of(candles, newMap);
            final TreeSet<Double> times = new TreeSet<>();
            for (double t : oldLine.t) times.add(t);
            for (double t : newLine.t) times.add(t);
            for (double t : times) {
                final double price = oldLine.value(t) + (newLine.value(t) - oldLine.value(t)) * p;
                linePoints.add(new float[] {(oldMap.u(t) + (newMap.u(t) - oldMap.u(t)) * p) * plotWidth, y.y(price)});
            }
            final HashMap<Double, NewsMarket.Candle> oldByTime = new HashMap<>(), newByTime = new HashMap<>();
            for (NewsMarket.Candle candle : previous.candles) oldByTime.put(candle.time, candle);
            for (NewsMarket.Candle candle : candles) newByTime.put(candle.time, candle);
            final TreeSet<Double> all = new TreeSet<>(oldByTime.keySet());
            all.addAll(newByTime.keySet());
            for (double t : all) {
                final NewsMarket.Candle a = oldByTime.get(t), b = newByTime.get(t);
                final float x = (oldMap.u(t) + (newMap.u(t) - oldMap.u(t)) * p) * plotWidth;
                if (a != null && b != null) items.add(new CandleItem(a.interpolated(b, p), x, 1f));
                else if (b != null) items.add(new CandleItem(b, x, p));
                else if (a != null) items.add(new CandleItem(a, x, 1f - p));
            }
        } else {
            final Polyline current = currentLine();
            for (int i = 0; i < current.u.length; i++) linePoints.add(new float[] {current.u[i] * plotWidth, y.y(current.price[i])});
            final float n = candles.size();
            final float growth = previous == null ? 1f : smoothstep(0.1f, 1f, p);
            for (int i = 0; i < candles.size(); i++) items.add(new CandleItem(candles.get(i), (i + 0.5f) / n * plotWidth, growth));
            if (previous != null) {
                final float m = previous.candles.size();
                previousItems = new ArrayList<>();
                for (int i = 0; i < previous.candles.size(); i++) previousItems.add(new CandleItem(previous.candles.get(i), (i + 0.5f) / m * plotWidth, 1f));
                previousAlpha = 1f - smoothstep(0f, 0.4f, p);
            }
        }
        if (appear < 1f) {
            for (float[] point : linePoints) point[1] = risenY(point[0], point[1], plotWidth, height);
        }

        // The opening price, under everything, across the whole width.
        final float baselineY = (float) Math.floor(y.y(currentBaseline())) + 0.5f;
        final float baselineAlpha = smoothstep(0.5f, 1f, appear);
        if (baselineAlpha > 0) {
            baselinePaint.setColor(baselineColor);
            baselinePaint.setAlpha((int) (Color.alpha(baselineColor) * baselineAlpha));
            dashPath.reset();
            dashPath.moveTo(0, baselineY);
            dashPath.lineTo(width, baselineY);
            canvas.drawPath(dashPath, baselinePaint);
        }

        // The plot, clipped to its width; while scrubbing, what is later than the finger fades back.
        final float dimX = Float.isNaN(scrubDimX) ? plotWidth + 1 : Math.min(scrubDimX, plotWidth + 1);
        final float dim = Math.max(0f, Math.min(1f, dimSpring.value));
        if (dim < 0.999f && dimX < plotWidth + 1) {
            canvas.save();
            canvas.clipRect(0, 0, dimX, height);
            drawPlot(canvas, linePoints, items, previousItems, previousAlpha, slot, plotWidth, s, plotTop, height, y, color);
            canvas.restore();
            canvas.saveLayerAlpha(dimX, 0, plotWidth + 1, height, (int) (255 * dim));
            canvas.clipRect(dimX, 0, plotWidth + 1, height);
            drawPlot(canvas, linePoints, items, previousItems, previousAlpha, slot, plotWidth, s, plotTop, height, y, color);
            canvas.restore();
        } else {
            canvas.save();
            canvas.clipRect(0, 0, plotWidth + 1, height);
            drawPlot(canvas, linePoints, items, previousItems, previousAlpha, slot, plotWidth, s, plotTop, height, y, color);
            canvas.restore();
        }

        // The live dot on the line's end, bolder than the line: the line's only, so it fades with it; not while scrubbing.
        final float lineAlpha = 1f - smoothstep(0.35f, 0.95f, s);
        boolean animating = !dataSpring.isSettled() || !styleSpring.isSettled() || !appearSpring.isSettled() || !labelsSpring.isSettled() || !dimSpring.isSettled();
        if (showsLiveDot && scrubIndex < 0 && lineAlpha > 0) {
            final Float lineEnd = lineY(plotWidth, linePoints);
            final float cx = plotWidth, cy = lineEnd != null ? lineEnd : y.y(last(candles).close);
            final float dotAlpha = lineAlpha * smoothstep(0.85f, 1f, appear);
            final float radius = dp(4);
            if (appear >= 1f && animations()) {
                // A halo swelling out of it and fading, every 1.6 s.
                final float phase = (System.currentTimeMillis() % 1600) / 1600f;
                final float eased = CubicBezierInterpolator.EASE_OUT.getInterpolation(phase);
                dotPaint.setColor(color);
                dotPaint.setAlpha((int) (255 * 0.45f * (1f - eased) * lineAlpha));
                canvas.drawCircle(cx, cy, radius * (1f + 2.2f * eased), dotPaint);
                animating = true;
            }
            float bump = 1f;
            if (liveBumpAt > 0) {
                final float d = (System.currentTimeMillis() - liveBumpAt) / 400f;
                if (d < 1f) {
                    bump = d < 0.3f ? 1f + 0.6f * CubicBezierInterpolator.EASE_OUT.getInterpolation(d / 0.3f) : 1.6f - 0.6f * CubicBezierInterpolator.EASE_BOTH.getInterpolation((d - 0.3f) / 0.7f);
                    animating = true;
                } else {
                    liveBumpAt = -1;
                }
            }
            dotPaint.setColor(color);
            dotPaint.setAlpha((int) (255 * dotAlpha));
            canvas.drawCircle(cx, cy, radius * bump, dotPaint);
        }

        drawLabels(canvas, width, height, y);
        drawScrub(canvas, width, height, y, color, s, linePoints);

        if (animating) {
            postInvalidateOnAnimation();
        } else {
            lastFrame = 0;
        }
    }

    private void drawPlot(Canvas canvas, ArrayList<float[]> linePoints, ArrayList<CandleItem> items, ArrayList<CandleItem> previousItems,
                          float previousAlpha, float slot, float plotWidth, float s, float plotTop, float height, PriceY y, int color) {
        // The line and its fill, gone once the candles have grown.
        linePath.reset();
        for (int i = 0; i < linePoints.size(); i++) {
            final float[] point = linePoints.get(i);
            if (i == 0) linePath.moveTo(point[0], point[1]);
            else linePath.lineTo(point[0], point[1]);
        }
        final float fillAlpha = 1f - smoothstep(0f, 0.5f, s);
        if (fillAlpha > 0 && !linePoints.isEmpty()) {
            fillPath.set(linePath);
            fillPath.lineTo(linePoints.get(linePoints.size() - 1)[0], height);
            fillPath.lineTo(linePoints.get(0)[0], height);
            fillPath.close();
            fillPaint.setShader(new LinearGradient(0, plotTop, 0, height, Theme.multAlpha(color, 0.2f), Theme.multAlpha(color, 0f), Shader.TileMode.CLAMP));
            fillPaint.setAlpha((int) (255 * fillAlpha));
            canvas.drawPath(fillPath, fillPaint);
        }
        final float lineAlpha = 1f - smoothstep(0.35f, 0.95f, s);
        if (lineAlpha > 0) {
            linePaint.setColor(color);
            linePaint.setAlpha((int) (Color.alpha(color) * lineAlpha));
            canvas.drawPath(linePath, linePaint);
        }
        // The candles, growing out of the line left to right.
        final float candlesAlpha = Math.min(1f, s * 6f);
        drawCandles(canvas, items, slot, plotWidth, s, y, height, candlesAlpha);
        if (previousItems != null && s > 0 && previousAlpha > 0) {
            drawCandles(canvas, previousItems, plotWidth / Math.max(1, previous != null ? previous.candles.size() : 1), plotWidth, s, y, height, candlesAlpha * previousAlpha);
        }
    }

    private void drawCandles(Canvas canvas, ArrayList<CandleItem> items, float slot, float plotWidth, float s, PriceY y, float height, float alpha) {
        if (s <= 0 || items.isEmpty() || alpha <= 0) return;
        final float bodyWidth = Math.max(dp(1.5f), Math.min(slot * 0.62f, dp(10)));
        final float lineWidth = dp(2), one = dp(1);
        // How far the wave runs behind: the last candle starts growing when the first is 60% grown.
        final float stagger = 0.6f;
        upPath.reset();
        downPath.reset();
        for (CandleItem item : items) {
            final float x = item.x;
            if (x <= -slot || x >= plotWidth + slot) continue;
            final float u = Math.max(0f, Math.min(1f, x / plotWidth));
            final float t = smoothstep(0f, 1f, s * item.growth * (1f + stagger) - stagger * u);
            if (t <= 0) continue;
            final NewsMarket.Candle candle = item.candle;
            final float closeY = risenY(x, y.y(candle.close), plotWidth, height);
            final float openY = closeY + (risenY(x, y.y(candle.open), plotWidth, height) - closeY) * t;
            final float highY = closeY + (risenY(x, y.y(candle.high), plotWidth, height) - closeY) * t;
            final float lowY = closeY + (risenY(x, y.y(candle.low), plotWidth, height) - closeY) * t;
            final float w = lineWidth + (bodyWidth - lineWidth) * t;
            final float minHeight = lineWidth + (one - lineWidth) * t;
            float top = Math.min(closeY, openY), bottom = Math.max(closeY, openY);
            if (bottom - top < minHeight) {
                final float mid = (top + bottom) / 2f;
                top = mid - minHeight / 2f;
                bottom = mid + minHeight / 2f;
            }
            final float wickWidth = lineWidth + (one - lineWidth) * t;
            final Path path = candle.isUp() ? upPath : downPath;
            // Rounded bodies (a third of the width, never past half the height, so a flat candle stays a capsule) and
            // wicks with round ends.
            rect.set(x - w / 2f, top, x + w / 2f, bottom);
            final float bodyRadius = Math.min(w / 3f, rect.height() / 2f);
            path.addRoundRect(rect, bodyRadius, bodyRadius, Path.Direction.CW);
            rect.set(x - wickWidth / 2f, highY, x + wickWidth / 2f, Math.max(highY, lowY));
            final float wickRadius = Math.min(wickWidth / 2f, rect.height() / 2f);
            path.addRoundRect(rect, wickRadius, wickRadius, Path.Direction.CW);
        }
        candlePaint.setColor(upColor);
        candlePaint.setAlpha((int) (Color.alpha(upColor) * alpha));
        canvas.drawPath(upPath, candlePaint);
        candlePaint.setColor(downColor);
        candlePaint.setAlpha((int) (Color.alpha(downColor) * alpha));
        canvas.drawPath(downPath, candlePaint);
    }

    private void drawLabels(Canvas canvas, float width, float height, PriceY y) {
        final Label[] labels = currentLabels();
        if (labels == null) return;
        // A changing text dips out and back in around the middle of the transition.
        float alpha = 1f;
        if (previous != null && previous.high != null && (!previous.high.text.equals(highLabel.text) || !previous.low.text.equals(lowLabel.text))) {
            alpha = Math.abs(progress() * 2f - 1f);
        }
        alpha *= smoothstep(0.7f, 1f, Math.max(0f, Math.min(1f, appearSpring.value))) * Math.max(0f, Math.min(1f, labelsSpring.value));
        if (alpha <= 0) return;
        labelPaint.setColor(labelColor);
        labelPaint.setAlpha((int) (Color.alpha(labelColor) * alpha));
        final Paint.FontMetrics metrics = labelPaint.getFontMetrics();
        final float textHeight = metrics.descent - metrics.ascent;
        for (int i = 0; i < 2; i++) {
            final Label label = labels[i];
            final float textWidth = labelPaint.measureText(label.text);
            final float x = Math.max(labelSideInset, Math.min(width - textWidth - labelSideInset, label.u * plotWidth() - textWidth / 2f));
            final float pointY = y.y(label.price);
            float top = i == 0 ? pointY - dp(4) - textHeight : pointY + dp(4);
            top = Math.max(0, Math.min(height - textHeight, top));
            canvas.drawText(label.text, (float) Math.floor(x), top - metrics.ascent, labelPaint);
        }
    }

    private void drawScrub(Canvas canvas, float width, float height, PriceY y, int color, float s, ArrayList<float[]> linePoints) {
        if (scrubIndex < 0 || scrubIndex >= candles.size()) return;
        final NewsMarket.Candle candle = candles.get(scrubIndex);
        // As a line the crosshair and dot glide with the finger along the line; as candles they sit on the candle's centre.
        final float plotWidth = plotWidth();
        final float snappedX = (scrubIndex + 0.5f) / candles.size() * plotWidth;
        final float fingerX = Math.min(plotWidth, Math.max(0, Float.isNaN(scrubX) ? snappedX : scrubX));
        final float x = (float) Math.floor(fingerX + (snappedX - fingerX) * s) + 0.5f;
        // The fade starts at the crosshair on the line, past the scrubbed candle's body as candles.
        final float bodyHalfWidth = Math.max(dp(1.5f), Math.min(plotWidth / candles.size() * 0.62f, dp(10))) / 2f;
        scrubDimX = x + (bodyHalfWidth + dp(1)) * s;
        // From just above the plot: as candles, the candle's prices line sits over the chart's top.
        final float crosshairTop = Math.max(0, verticalInset + candlesTopInset * s - dp(12));
        crosshairPaint.setColor(crosshairColor);
        canvas.drawLine(x, crosshairTop, x, height, crosshairPaint);
        final Float lineDotY = lineY(x, linePoints);
        final float closeY = y.y(candle.close);
        final float cy = (lineDotY != null ? lineDotY : closeY) + (closeY - (lineDotY != null ? lineDotY : closeY)) * s;
        final float radius = dp(5);
        dotPaint.setColor(backgroundColor);
        canvas.drawCircle(x, cy, radius + dp(1), dotPaint);
        dotPaint.setColor(ColorUtils.blendARGB(color, candle.isUp() ? upColor : downColor, s));
        canvas.drawCircle(x, cy, radius - dp(1), dotPaint);
    }

    /* Scrubbing */

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (candles.isEmpty()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                tracking = true;
                scrubbing = false;
                // Claimed until the finger shows its way: a sideways drag scrubs, a vertical one is the list's.
                requestDisallow(true);
                AndroidUtilities.runOnUIThread(longPress, 150);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!tracking) return false;
                if (!scrubbing) {
                    final float dx = Math.abs(event.getX() - downX), dy = Math.abs(event.getY() - downY);
                    if (dx > touchSlop && dx > dy * 1.2f) {
                        AndroidUtilities.cancelRunOnUIThread(longPress);
                        beginScrub(event.getX());
                    } else if (dy > touchSlop) {
                        AndroidUtilities.cancelRunOnUIThread(longPress);
                        tracking = false;
                        requestDisallow(false);
                        return false;
                    }
                } else {
                    updateScrub(event.getX());
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                AndroidUtilities.cancelRunOnUIThread(longPress);
                tracking = false;
                requestDisallow(false);
                endScrub();
                return true;
        }
        return tracking;
    }

    private void requestDisallow(boolean disallow) {
        final ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(disallow);
    }

    private void beginScrub(float x) {
        scrubbing = true;
        requestDisallow(true);
        labelsSpring.target = 0;
        dimSpring.target = SCRUB_DIMMED_ALPHA;
        if (!animations()) {
            labelsSpring.value = labelsSpring.target;
            dimSpring.value = dimSpring.target;
        }
        updateScrub(x);
    }

    private void updateScrub(float x) {
        if (candles.isEmpty() || getWidth() <= 0) return;
        final int index = Math.max(0, Math.min(candles.size() - 1, (int) (x / plotWidth() * candles.size())));
        scrubX = x;
        // The crosshair moves on every change; the candle (texts, tick) only when it is another one.
        if (index != scrubIndex) {
            if (scrubIndex >= 0) {
                try {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                } catch (Exception ignore) {
                }
            }
            scrubIndex = index;
            if (scrubbingChanged != null) scrubbingChanged.run(index);
        }
        invalidate();
    }

    private void endScrub() {
        if (!scrubbing) return;
        scrubbing = false;
        scrubIndex = -1;
        scrubX = Float.NaN;
        labelsSpring.target = 1;
        dimSpring.target = 1;
        if (!animations()) {
            labelsSpring.value = 1;
            dimSpring.value = 1;
        }
        invalidate();
        if (scrubbingChanged != null) scrubbingChanged.run(null);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        AndroidUtilities.cancelRunOnUIThread(longPress);
        tracking = false;
        if (scrubbing) endScrub();
        lastFrame = 0;
    }

    /* Geometry */

    /** A spring toward a target, stepped every frame in 1/240 s substeps. */
    static final class Spring {
        float value, velocity, target;
        final float stiffness, damping;

        Spring(float value, float response, float dampingRatio) {
            this.value = this.target = value;
            stiffness = (float) Math.pow(2 * Math.PI / response, 2);
            damping = (float) (4 * Math.PI * dampingRatio / response);
        }

        boolean isSettled() {
            return Math.abs(value - target) < 0.0005f && Math.abs(velocity) < 0.002f;
        }

        void step(float dt) {
            if (isSettled()) {
                value = target;
                velocity = 0;
                return;
            }
            float remaining = dt;
            while (remaining > 0) {
                final float h = Math.min(remaining, 1f / 240f);
                final float force = -stiffness * (value - target) - damping * velocity;
                velocity += force * h;
                value += velocity * h;
                remaining -= h;
            }
            if (isSettled()) {
                value = target;
                velocity = 0;
            }
        }
    }

    /**
     * The line through a period's candles across the whole width: from the first open at the left edge, through each close
     * at its candle's centre, to the last close at the right edge; {@code u} runs 0…1.
     */
    static final class Polyline {
        final float[] u;
        final double[] price;

        Polyline(float[] u, double[] price) {
            this.u = u;
            this.price = price;
        }

        static Polyline of(ArrayList<NewsMarket.Candle> candles) {
            if (candles.isEmpty()) return new Polyline(new float[0], new double[0]);
            final int n = candles.size();
            final float[] u = new float[n + 2];
            final double[] price = new double[n + 2];
            u[0] = 0;
            price[0] = candles.get(0).open;
            for (int i = 0; i < n; i++) {
                u[i + 1] = (i + 0.5f) / n;
                price[i + 1] = candles.get(i).close;
            }
            u[n + 1] = 1;
            price[n + 1] = candles.get(n - 1).close;
            return new Polyline(u, price);
        }

        double value(float x) {
            if (u.length == 0) return 0;
            if (x <= u[0]) return price[0];
            if (x >= u[u.length - 1]) return price[price.length - 1];
            int lower = 0, upper = u.length - 1;
            while (upper - lower > 1) {
                final int mid = (lower + upper) / 2;
                if (u[mid] <= x) lower = mid;
                else upper = mid;
            }
            final float span = u[upper] - u[lower];
            final double t = span > 0 ? (x - u[lower]) / span : 0;
            return price[lower] + (price[upper] - price[lower]) * t;
        }

        /** Both lines sampled at all of their points: at 0 it is exactly {@code a}, at 1 exactly {@code b}. */
        static Polyline blend(Polyline a, Polyline b, float t) {
            if (a.u.length == 0 || t >= 1f) return b;
            final TreeSet<Float> points = new TreeSet<>();
            for (float x : a.u) if (x >= 0 && x <= 1) points.add(x);
            for (float x : b.u) if (x >= 0 && x <= 1) points.add(x);
            final float[] u = new float[points.size()];
            final double[] price = new double[points.size()];
            int i = 0;
            for (float x : points) {
                u[i] = x;
                price[i] = a.value(x) + (b.value(x) - a.value(x)) * t;
                i++;
            }
            return new Polyline(u, price);
        }
    }

    /** The price axis: the period's lowest low to its highest high. */
    static final class Range {
        final double min, max;

        Range(double min, double max) {
            this.min = min;
            this.max = max;
        }

        static Range of(ArrayList<NewsMarket.Candle> candles) {
            double low = Double.MAX_VALUE, high = -Double.MAX_VALUE;
            for (NewsMarket.Candle candle : candles) {
                low = Math.min(low, candle.low);
                high = Math.max(high, candle.high);
            }
            if (candles.isEmpty()) {
                low = 0;
                high = 1;
            }
            // A flat period still gets an axis.
            final double minimumSpan = Math.max(Math.abs(high) * 0.002, 0.000001);
            if (high - low < minimumSpan) {
                final double mid = (high + low) / 2;
                low = mid - minimumSpan / 2;
                high = mid + minimumSpan / 2;
            }
            return new Range(low, high);
        }

        Range interpolated(Range other, float t) {
            return new Range(min + (other.min - min) * t, max + (other.max - max) * t);
        }
    }

    /** A period's candles placed by time: a candle's open time maps to its centre, {@code u} 0…1 across the plot. */
    static final class TimeMap {
        final double start, interval;
        final int count;

        TimeMap(double start, double interval, int count) {
            this.start = start;
            this.interval = interval;
            this.count = count;
        }

        static TimeMap of(ArrayList<NewsMarket.Candle> candles) {
            if (candles == null || candles.isEmpty()) return null;
            final int n = candles.size();
            final double first = candles.get(0).time, last = candles.get(n - 1).time;
            return new TimeMap(first, n > 1 ? (last - first) / (n - 1) : 1, n);
        }

        float u(double time) {
            return (float) (((time - start) / interval + 0.5) / count);
        }

        /** The same interval, overlapping: the new candles continue these, so the window slides. */
        boolean slides(TimeMap other) {
            if (count <= 1 || other.count <= 1 || Math.abs(interval - other.interval) >= other.interval * 0.01) return false;
            final double end = start + interval * (count - 1), otherEnd = other.start + other.interval * (other.count - 1);
            return other.start <= end && start <= otherEnd;
        }
    }

    /** {@link Polyline} in time: the first open half an interval before the first candle, the closes, the last close after. */
    static final class TimeLine {
        final double[] t, price;

        TimeLine(double[] t, double[] price) {
            this.t = t;
            this.price = price;
        }

        static TimeLine of(ArrayList<NewsMarket.Candle> candles, TimeMap map) {
            if (candles.isEmpty()) return new TimeLine(new double[0], new double[0]);
            final int n = candles.size();
            final double[] t = new double[n + 2], price = new double[n + 2];
            t[0] = candles.get(0).time - map.interval / 2;
            price[0] = candles.get(0).open;
            for (int i = 0; i < n; i++) {
                t[i + 1] = candles.get(i).time;
                price[i + 1] = candles.get(i).close;
            }
            t[n + 1] = candles.get(n - 1).time + map.interval / 2;
            price[n + 1] = candles.get(n - 1).close;
            return new TimeLine(t, price);
        }

        double value(double x) {
            if (t.length == 0) return 0;
            if (x <= t[0]) return price[0];
            if (x >= t[t.length - 1]) return price[price.length - 1];
            int lower = 0, upper = t.length - 1;
            while (upper - lower > 1) {
                final int mid = (lower + upper) / 2;
                if (t[mid] <= x) lower = mid;
                else upper = mid;
            }
            final double span = t[upper] - t[lower];
            final double f = span > 0 ? (x - t[lower]) / span : 0;
            return price[lower] + (price[upper] - price[lower]) * f;
        }
    }

    /** The line's height at {@code x} (its points run left to right). */
    private static Float lineY(float x, ArrayList<float[]> points) {
        if (points.isEmpty()) return null;
        if (x <= points.get(0)[0]) return points.get(0)[1];
        final float[] lastPoint = points.get(points.size() - 1);
        if (x >= lastPoint[0]) return lastPoint[1];
        for (int i = 1; i < points.size(); i++) {
            final float[] b = points.get(i);
            if (b[0] >= x) {
                final float[] a = points.get(i - 1);
                final float f = b[0] > a[0] ? (x - a[0]) / (b[0] - a[0]) : 0;
                return a[1] + (b[1] - a[1]) * f;
            }
        }
        return lastPoint[1];
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        final float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }
}
