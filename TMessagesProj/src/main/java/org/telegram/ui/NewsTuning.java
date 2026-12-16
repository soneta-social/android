package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.lerp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.NewsFeedMix;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.tl.TL_feed;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.LinkSpanDrawable;
import org.telegram.ui.Components.RLottieDrawable;
import org.telegram.ui.Components.SeekBarView;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;
import java.util.List;

/**
 * [SONETA-TUNE] News's "Tune Your Feed" panel (after FeedPrototype, github.com/IlyaGrshin/FeedPrototype, GPL-2.0, as
 * Soneta for iOS has it): a menu out of the header's sparkles across the screen, one slider per interest category whose
 * shares always add up to 100 % ({@link NewsFeedMix#shares}: dragging one rescales the others in the proportions they had
 * when the finger came down), and Apply. Apply "thinks" in the panel ({@link Analysis}) until For you has reloaded with
 * the categories the mix turns on, then shows a checkmark, sends a ripple over the screen and closes.
 */
public class NewsTuning {

    /** What Apply hands the screen. */
    public interface Actions {
        /**
         * Stores the mix ({@code shares} of the categories {@code ids}), sets the categories it turns on and reloads For
         * you; {@code done} once the feed has reloaded (or the save or the reload gave up).
         */
        void apply(int[] ids, double[] shares, Runnable done);

        /** The wave over the screen out of the checkmark, at a point on the screen. */
        void ripple(float screenX, float screenY);

        /** Folds the menu. */
        void close();

        /** [SONETA-LOCAL-FEED] The note's link: the account has no server feed to tune, Premium brings it. */
        void premium();
    }

    /** The analysis "thinks" at least this long, then until the feed has reloaded, at most {@link #MAX_THINKING}. */
    private static final long MIN_THINKING = 2400;
    private static final long MAX_THINKING = 10000;
    /** From the convergence to the checkmark, from the checkmark to the wave, and the checkmark's stay before the menu folds. */
    private static final long CONVERGE_DURATION = 600;
    private static final long RIPPLE_DELAY = 300;
    private static final long CHECKMARK_HOLD = 1500;

    private static final int ROW_HEIGHT = 46;
    private static final int INSET = 18;

    /** A category's icon: its custom emoji, its emoji, or "#". */
    private static final class TopicIcon {
        Drawable drawable;
        AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable animated;
    }

    /** The panel: rebound with the current categories every time the menu opens. */
    @SuppressLint("ViewConstructor")
    public static class Panel extends FrameLayout {
        private final int currentAccount;
        private final Theme.ResourcesProvider resourcesProvider;
        private final LinearLayout content;
        private final TextView titleView, subtitleView, emptyView;
        private final ScrollView rowsScroll;
        private final LinearLayout rowsLayout;
        private final ButtonWithCounterView applyButton;
        private final LinkSpanDrawable.LinksTextView premiumNote;
        /** [SONETA-LOCAL-FEED] For you is the server's, with Premium: Apply shows the note instead of applying. */
        private boolean premiumOnly;
        private final ArrayList<Row> rows = new ArrayList<>();
        private Analysis analysis;

        private int[] ids = new int[0];
        private double[] shares = new double[0];
        /** The shares when the finger came down: the others are rescaled from these, not from the last frame. */
        private double[] dragStart;
        private int dragDetent;
        private Actions actions;
        private boolean working, workDone, thoughtLongEnough, converged;
        private int generation;

        public Panel(Context context, int currentAccount, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.currentAccount = currentAccount;
            this.resourcesProvider = resourcesProvider;

            content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(INSET), dp(16), dp(INSET), dp(INSET));
            addView(content, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            titleView = new TextView(context);
            titleView.setText(getString(R.string.NewsTuneTitle));
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
            titleView.setTypeface(AndroidUtilities.bold());
            content.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            subtitleView = new TextView(context);
            subtitleView.setText(getString(R.string.NewsTuneSubtitle));
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            subtitleView.setMaxLines(2);
            subtitleView.setEllipsize(TextUtils.TruncateAt.END);
            content.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 6));

            emptyView = new TextView(context);
            emptyView.setText(getString(R.string.NewsTuneLoading));
            emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            emptyView.setGravity(Gravity.CENTER);
            content.addView(emptyView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 12, 0, 12));

            rowsScroll = new ScrollView(context);
            rowsScroll.setVerticalScrollBarEnabled(false);
            rowsScroll.setOverScrollMode(OVER_SCROLL_NEVER);
            rowsLayout = new LinearLayout(context);
            rowsLayout.setOrientation(LinearLayout.VERTICAL);
            rowsScroll.addView(rowsLayout, new ScrollView.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            content.addView(rowsScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            applyButton = new ButtonWithCounterView(context, resourcesProvider);
            applyButton.setText(getString(R.string.NewsTuneApply), false);
            applyButton.setRoundRadius(12);
            applyButton.setOnClickListener(v -> apply());
            content.addView(applyButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 12, 0, 0));

            // [SONETA-LOCAL-FEED] Under Apply, once it is pressed without Premium: For you and its tuning come with it.
            premiumNote = new LinkSpanDrawable.LinksTextView(context, resourcesProvider);
            premiumNote.setText(AndroidUtilities.replaceSingleLinkBoldKey(getString(R.string.NewsTunePremium), Theme.key_featuredStickers_addButton, resourcesProvider, () -> {
                if (actions != null) actions.premium();
            }));
            premiumNote.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            premiumNote.setGravity(Gravity.CENTER);
            premiumNote.setVisibility(GONE);
            premiumNote.setOnClickListener(v -> {
                if (actions != null) actions.premium();
            });
            content.addView(premiumNote, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 10, 0, 0));

            updateColors();
        }

        private int primaryColor() {
            return Theme.getColor(Theme.key_actionBarDefaultSubmenuItem, resourcesProvider);
        }

        private int secondaryColor() {
            return Theme.multAlpha(primaryColor(), 0.55f);
        }

        private int accentColor() {
            return Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        }

        public void updateColors() {
            titleView.setTextColor(primaryColor());
            subtitleView.setTextColor(secondaryColor());
            emptyView.setTextColor(secondaryColor());
            premiumNote.setTextColor(secondaryColor());
            for (Row row : rows) row.updateColors();
        }

        /**
         * Shows {@code categories} with {@code startShares} (a share per category, adding up to 1). A panel still thinking
         * is left as it is: it closes by itself.
         */
        public void bind(List<TL_feed.InterestCategory> categories, double[] startShares, Actions actions) {
            if (working) return;
            this.actions = actions;
            generation++;
            if (analysis != null) {
                removeView(analysis);
                analysis = null;
            }
            content.setAlpha(1f);
            rowsLayout.removeAllViews();
            rows.clear();
            ids = new int[categories.size()];
            for (int i = 0; i < ids.length; i++) ids[i] = categories.get(i).id;
            shares = startShares != null && startShares.length == ids.length ? startShares.clone() : NewsFeedMix.evenShares(ids.length);
            for (int i = 0; i < categories.size(); i++) {
                final Row row = new Row(getContext(), i, categories.get(i));
                rows.add(row);
                rowsLayout.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, ROW_HEIGHT));
            }
            emptyView.setVisibility(rows.isEmpty() ? VISIBLE : GONE);
            rowsScroll.setVisibility(rows.isEmpty() ? GONE : VISIBLE);
            rowsScroll.scrollTo(0, 0);
            premiumNote.setVisibility(GONE);
            applyButton.setEnabled(premiumOnly || !rows.isEmpty());
            applyButton.setAlpha(premiumOnly || !rows.isEmpty() ? 1f : 0.5f);
            updateNameWidths();
            updateRows(-1);
            updateColors();
            requestLayout();
        }

        public boolean isWorking() {
            return working;
        }

        /** [SONETA-LOCAL-FEED] Set before {@link #bind}: Apply then shows the Premium note instead of applying. */
        public void setPremiumOnly(boolean premiumOnly) {
            this.premiumOnly = premiumOnly;
        }

        /** [SONETA-LOCAL-FEED] Apply without Premium: the button shakes and the note says what tuning needs. */
        public void showPremiumNote(boolean animated) {
            if (!premiumOnly) return;
            if (animated) {
                try {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                } catch (Exception ignore) {
                }
                AndroidUtilities.shakeViewSpring(applyButton, 5);
            }
            if (premiumNote.getVisibility() == VISIBLE) return;
            premiumNote.setVisibility(VISIBLE);
            if (animated) {
                premiumNote.setAlpha(0f);
                premiumNote.animate().alpha(1f).setDuration(200).start();
            } else {
                premiumNote.setAlpha(1f);
            }
        }

        /** The names share one column, as wide as the longest up to 110dp. */
        private void updateNameWidths() {
            float width = 0;
            for (Row row : rows) width = Math.max(width, row.nameView.getPaint().measureText(row.nameView.getText().toString()));
            final int nameWidth = Math.min(dp(110), (int) Math.ceil(width) + dp(2));
            for (Row row : rows) {
                final ViewGroup.LayoutParams params = row.nameView.getLayoutParams();
                params.width = nameWidth;
                row.nameView.setLayoutParams(params);
            }
        }

        /** The sliders and percents from the shares; {@code skip} is the slider under the finger. */
        private void updateRows(int skip) {
            final int[] percents = NewsFeedMix.percents(shares);
            for (int i = 0; i < rows.size(); i++) {
                final Row row = rows.get(i);
                if (i != skip) row.slider.setProgress((float) shares[i]);
                row.percentView.setText(percents[i] + "%");
                row.setContentDescription(row.nameView.getText() + ", " + percents[i] + "%");
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            // Across the screen, as FeedPrototype's panel: the menu keeps 8dp from the screen's edges, the panel 16dp.
            int width = AndroidUtilities.displaySize.x - dp(32);
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
                width = Math.min(width, MeasureSpec.getSize(widthMeasureSpec));
            }
            width = Math.min(width, dp(480));
            // The rows scroll when they would push Apply off the screen.
            int maxHeight = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(heightMeasureSpec);
            final LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) rowsScroll.getLayoutParams();
            params.height = LayoutHelper.WRAP_CONTENT;
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            if (getMeasuredHeight() > maxHeight && rowsScroll.getVisibility() == VISIBLE) {
                params.height = Math.max(dp(ROW_HEIGHT * 2), rowsScroll.getMeasuredHeight() - (getMeasuredHeight() - maxHeight));
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            }
        }

        private void onDragStart(int index) {
            dragStart = shares.clone();
            dragDetent = (int) Math.round(shares[index] / NewsFeedMix.TOPIC_THRESHOLD);
        }

        private void onDrag(int index, float progress, boolean stop) {
            if (working) return;
            if (dragStart == null) onDragStart(index); // a tap moves the thumb without a press first
            shares = NewsFeedMix.shares(dragStart, index, progress);
            // A tick every 5 % of the dragged row, 0 and 100 included.
            final int detent = (int) Math.round(shares[index] / NewsFeedMix.TOPIC_THRESHOLD);
            if (detent != dragDetent) {
                dragDetent = detent;
                try {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                } catch (Exception ignore) {
                }
            }
            updateRows(stop ? -1 : index);
            if (stop) dragStart = null;
        }

        /**
         * Think, then apply: the rows fade, their icons fly into the analysis' ring, the work runs meanwhile; once it is
         * done (and the ring has turned a while) the bubbles merge into the checkmark, the wave runs out of it and the menu
         * folds. Closed meanwhile (a tap outside), the work still finishes: the categories are set and the feed reloads.
         */
        private void apply() {
            if (premiumOnly) {
                if (!working) showPremiumNote(true);
                return;
            }
            if (working || rows.isEmpty() || actions == null) return;
            working = true;
            workDone = thoughtLongEnough = converged = false;
            final int token = ++generation;
            try {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            } catch (Exception ignore) {
            }
            final ArrayList<Analysis.Bubble> bubbles = new ArrayList<>();
            final int[] location = new int[2], own = new int[2];
            getLocationInWindow(own);
            for (Row row : rows) {
                row.iconView.getLocationInWindow(location);
                final Analysis.Bubble bubble = new Analysis.Bubble();
                bubble.icon = row.icon;
                bubble.sourceX = location[0] - own[0] + row.iconView.getWidth() / 2f;
                bubble.sourceY = location[1] - own[1] + row.iconView.getHeight() / 2f;
                bubbles.add(bubble);
                row.iconView.setVisibility(INVISIBLE);
            }
            analysis = new Analysis(getContext(), bubbles, primaryColor(), secondaryColor(), accentColor());
            addView(analysis, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
            // The icons fly out instead; everything else fades.
            content.animate().alpha(0f).setDuration(250).start();
            final Actions actions = this.actions;
            final Runnable[] done = new Runnable[1];
            done[0] = () -> {
                if (done[0] == null) return;
                done[0] = null;
                if (token != generation) return;
                workDone = true;
                convergeIfReady();
            };
            actions.apply(ids.clone(), shares.clone(), () -> AndroidUtilities.runOnUIThread(() -> {
                if (done[0] != null) done[0].run();
            }));
            AndroidUtilities.runOnUIThread(() -> {
                if (done[0] != null) done[0].run();
            }, MAX_THINKING);
            AndroidUtilities.runOnUIThread(() -> {
                if (token != generation) return;
                thoughtLongEnough = true;
                convergeIfReady();
            }, MIN_THINKING);
        }

        private void convergeIfReady() {
            if (!workDone || !thoughtLongEnough || converged) return;
            converged = true;
            final Analysis analysis = this.analysis;
            if (analysis == null || !analysis.isShown()) {
                working = false; // closed meanwhile: the categories are set and the feed reloads, nobody watches the end
                return;
            }
            final int token = generation;
            analysis.converge();
            AndroidUtilities.runOnUIThread(() -> {
                if (token != generation || !analysis.isShown()) {
                    working = false;
                    return;
                }
                analysis.finish();
                AndroidUtilities.runOnUIThread(() -> {
                    if (token != generation || !analysis.isShown()) {
                        working = false;
                        return;
                    }
                    final float[] center = analysis.getDropCenterOnScreen();
                    if (actions != null) actions.ripple(center[0], center[1]);
                    AndroidUtilities.runOnUIThread(() -> {
                        working = false;
                        if (token == generation && isShown() && actions != null) actions.close();
                    }, CHECKMARK_HOLD);
                }, RIPPLE_DELAY);
            }, CONVERGE_DURATION);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            // The work goes on without the panel (the categories are set, the feed reloads): only its ending is dropped.
            if (working) {
                generation++;
                working = false;
            }
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            return working || super.onInterceptTouchEvent(ev);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return working || super.onTouchEvent(event);
        }

        /** One slider: the category's icon and name, the slider and its percent. */
        private class Row extends LinearLayout {
            final int index;
            final TopicIcon icon = new TopicIcon();
            final View iconView;
            final TextView nameView, percentView;
            final SeekBarView slider;

            Row(Context context, int index, TL_feed.InterestCategory category) {
                super(context);
                this.index = index;
                setOrientation(HORIZONTAL);
                setGravity(Gravity.CENTER_VERTICAL);

                if (category.emoji_document_id != 0) {
                    iconView = new View(context) {
                        @Override
                        protected void onDraw(Canvas canvas) {
                            drawIcon(canvas, icon, getWidth() / 2f, getHeight() / 2f, dp(20), 1f, primaryColor());
                        }

                        @Override
                        protected void onAttachedToWindow() {
                            super.onAttachedToWindow();
                            if (icon.animated != null) icon.animated.attach();
                        }

                        @Override
                        protected void onDetachedFromWindow() {
                            super.onDetachedFromWindow();
                            if (icon.animated != null) icon.animated.detach();
                        }
                    };
                    icon.animated = new AnimatedEmojiDrawable.SwapAnimatedEmojiDrawable(iconView, dp(20));
                    icon.animated.setCurrentAccount(currentAccount);
                    icon.animated.set(category.emoji_document_id, false);
                } else {
                    if (category.emoji != null) {
                        icon.drawable = Emoji.getEmojiDrawable(category.emoji);
                        if (icon.drawable == null) icon.drawable = Emoji.getEmojiDrawable(category.emoji.replace("️", ""));
                    }
                    iconView = new View(context) {
                        @Override
                        protected void onDraw(Canvas canvas) {
                            drawIcon(canvas, icon, getWidth() / 2f, getHeight() / 2f, dp(20), 1f, accentColor());
                        }
                    };
                }
                addView(iconView, LayoutHelper.createLinear(26, 26));

                nameView = new TextView(context);
                nameView.setText(category.title);
                nameView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
                nameView.setSingleLine();
                nameView.setEllipsize(TextUtils.TruncateAt.END);
                addView(nameView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 10, 0, 0, 0));

                slider = new SeekBarView(context, resourcesProvider);
                slider.setReportChanges(true);
                slider.setDelegate(new SeekBarView.SeekBarViewDelegate() {
                    @Override
                    public void onSeekBarDrag(boolean stop, float progress) {
                        onDrag(Row.this.index, progress, stop);
                    }

                    @Override
                    public void onSeekBarPressed(boolean pressed) {
                        if (pressed) onDragStart(Row.this.index);
                    }

                    @Override
                    public CharSequence getContentDescription() {
                        return nameView.getText();
                    }
                });
                addView(slider, LayoutHelper.createLinear(0, 38, 1f, Gravity.CENTER_VERTICAL, 4, 0, 4, 0));

                percentView = new TextView(context);
                percentView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
                percentView.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
                percentView.setFontFeatureSettings("tnum");
                percentView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                percentView.setSingleLine();
                addView(percentView, LayoutHelper.createLinear(44, LayoutHelper.WRAP_CONTENT));
            }

            void updateColors() {
                nameView.setTextColor(primaryColor());
                percentView.setTextColor(secondaryColor());
                slider.setColors(Theme.multAlpha(primaryColor(), 0.12f), accentColor());
                iconView.invalidate();
            }
        }
    }

    private static TextPaint hashPaint;

    /** A category's icon around ({@code cx}, {@code cy}): its emoji, or "#" in {@code color}. */
    private static void drawIcon(Canvas canvas, TopicIcon icon, float cx, float cy, int size, float alpha, int color) {
        final Drawable drawable = icon.animated != null ? icon.animated : icon.drawable;
        if (drawable != null) {
            drawable.setBounds((int) (cx - size / 2f), (int) (cy - size / 2f), (int) (cx + size / 2f), (int) (cy + size / 2f));
            drawable.setAlpha((int) (255 * alpha));
            drawable.draw(canvas);
            return;
        }
        if (hashPaint == null) {
            hashPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            hashPaint.setTypeface(AndroidUtilities.bold());
            hashPaint.setTextAlign(Paint.Align.CENTER);
        }
        hashPaint.setTextSize(size * 0.9f);
        hashPaint.setColor(color);
        hashPaint.setAlpha((int) (Color.alpha(color) * alpha));
        canvas.drawText("#", cx, cy - (hashPaint.descent() + hashPaint.ascent()) / 2f, hashPaint);
    }

    /**
     * The panel "thinking" over the new mix after Apply (FeedPrototype's NewsFeedAnalysisView): the rows' icons fly out of
     * their rows as bubbles into a ring turning around the News tab's icon, and light up in turn, a tick each, over a
     * shimmering "Preparing your feed…"; {@link #converge()} pulls them into the center, where they merge into a drop that
     * turns blue, and {@link #finish()} swells it and draws a checkmark on it, "Your feed is ready".
     */
    @SuppressLint("ViewConstructor")
    static class Analysis extends View {

        static class Bubble {
            TopicIcon icon;
            float sourceX, sourceY;
            /** Where the convergence took it from. */
            float fromX, fromY, fromSize;
            /** When it last lit up, ms of uptime. */
            long litAt = -1;
        }

        private static final float MAX_RING = 240, MAX_BUBBLE = 48, MIN_BUBBLE = 30, BUBBLE_START = 28;
        private static final float PULSE_GROWTH = 8, MERGED = 44, CHECKMARK = 96, CAPTION_GAP = 16, CAPTION_HEIGHT = 24;
        private static final float FEED_ICON = 56;
        /** One turn of the ring, seconds. */
        private static final float PERIOD = 9f;

        private final ArrayList<Bubble> bubbles;
        private final int primary, secondary, accent;
        private final boolean reduceMotion;
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dropPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint checkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint captionPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix shimmerMatrix = new Matrix();
        private LinearGradient shimmer;
        private final RLottieDrawable feedIcon;
        private final Path checkPath = new Path(), checkSegment = new Path();
        private final PathMeasure checkMeasure = new PathMeasure();
        private final RectF rect = new RectF();
        private final String preparing = getString(R.string.NewsTunePreparing), ready = getString(R.string.NewsTuneReady);

        private final long start = SystemClock.uptimeMillis();
        private long convergeAt = -1, finishAt = -1;
        private float ringDiameter, bubbleSize, centerX, centerY;
        private float dropFromSize;
        private int pulseIndex;
        private boolean pulseScheduled;
        private final Runnable pulse = this::pulseNext;

        Analysis(Context context, ArrayList<Bubble> bubbles, int primary, int secondary, int accent) {
            super(context);
            this.bubbles = bubbles;
            this.primary = primary;
            this.secondary = secondary;
            this.accent = accent;
            // The system's animator scale off, or Telegram's animations off: the ring does not turn, nothing breathes.
            reduceMotion = !SharedConfig.animationsEnabled() || android.os.Build.VERSION.SDK_INT >= 26 && !android.animation.ValueAnimator.areAnimatorsEnabled();
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(dp(1.5f));
            ringPaint.setColor(Theme.multAlpha(primary, 0.12f));
            bubblePaint.setColor(Theme.multAlpha(primary, 0.08f));
            dropPaint.setColor(accent);
            checkPaint.setStyle(Paint.Style.STROKE);
            checkPaint.setStrokeCap(Paint.Cap.ROUND);
            checkPaint.setStrokeJoin(Paint.Join.ROUND);
            checkPaint.setStrokeWidth(dp(7));
            checkPaint.setColor(Color.WHITE);
            captionPaint.setTextSize(dp(17));
            captionPaint.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
            captionPaint.setTextAlign(Paint.Align.CENTER);
            feedIcon = new RLottieDrawable(R.raw.tab_news, dp(FEED_ICON), dp(FEED_ICON), true, null);
            feedIcon.setCurrentFrame(feedIcon.getFramesCount() - 1, false);
            feedIcon.setColorFilter(new android.graphics.PorterDuffColorFilter(accent, android.graphics.PorterDuff.Mode.SRC_IN));
            feedIcon.setMasterParent(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            AndroidUtilities.cancelRunOnUIThread(pulse);
            pulseScheduled = false;
            feedIcon.recycle(false);
        }

        /** Sizes the ring to the panel: as wide as it leaves room for, with the caption below; the bubbles shrink to share it. */
        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            final float captionSpace = dp(CAPTION_GAP + CAPTION_HEIGHT);
            float diameter = Math.min(dp(MAX_RING), Math.min(w - dp(40) - dp(MAX_BUBBLE), h - dp(32) - dp(MAX_BUBBLE) - captionSpace));
            diameter = Math.max(dp(100), diameter);
            final int count = Math.max(1, bubbles.size());
            bubbleSize = Math.max(dp(MIN_BUBBLE), Math.min(dp(MAX_BUBBLE), (float) Math.floor(Math.PI * diameter / count * 0.78)));
            ringDiameter = diameter;
            final float blockHeight = diameter + bubbleSize + captionSpace;
            final float top = (float) Math.floor((h - blockHeight) / 2f);
            centerX = (float) Math.floor(w / 2f);
            centerY = top + (diameter + bubbleSize) / 2f;
        }

        private float seconds(long since) {
            return (SystemClock.uptimeMillis() - since) / 1000f;
        }

        /** Bubble {@code index} on the ring turned by {@code turn}: clockwise from the top. */
        private void orbitPoint(int index, float turn, float[] out) {
            final float radius = ringDiameter / 2f;
            final double angle = -Math.PI / 2 + index * 2 * Math.PI / Math.max(1, bubbles.size()) + turn;
            out[0] = centerX + radius * (float) Math.cos(angle);
            out[1] = centerY + radius * (float) Math.sin(angle);
        }

        private final float[] point = new float[2];

        /** Where bubble {@code index} is and how big, before the convergence. */
        private float orbitState(int index, float t, float[] out) {
            final Bubble bubble = bubbles.get(index);
            final float turn = reduceMotion ? 0 : Math.max(0, t - 0.45f) / PERIOD * 2f * (float) Math.PI;
            orbitPoint(index, turn, point);
            final float delay = 0.05f + index * 0.045f;
            final float p = spring(t - delay, 0.75f, 0.78f);
            out[0] = lerp(bubble.sourceX, point[0], p);
            out[1] = lerp(bubble.sourceY, point[1], p);
            float size = lerp(dp(BUBBLE_START), bubbleSize, p);
            if (bubble.litAt > 0) {
                final float d = (SystemClock.uptimeMillis() - bubble.litAt) / 1000f;
                final float swell = d < 0.16f ? CubicBezierInterpolator.EASE_OUT.getInterpolation(d / 0.16f) : 1f - spring(d - 0.16f, 0.45f, 0.6f);
                size += dp(PULSE_GROWTH) * Math.max(-0.3f, swell);
            }
            return size;
        }

        private void pulseNext() {
            pulseScheduled = false;
            // A closed menu keeps its content: no ticks from it (the next frame drawn starts them again).
            if (convergeAt >= 0 || bubbles.isEmpty() || !isShown()) return;
            final Bubble bubble = bubbles.get(pulseIndex % bubbles.size());
            pulseIndex++;
            bubble.litAt = SystemClock.uptimeMillis();
            try {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            } catch (Exception ignore) {
            }
            pulseScheduled = true;
            AndroidUtilities.runOnUIThread(pulse, 320);
        }

        /** The bubbles leave the ring for its centre, where they merge into one drop that turns blue. */
        void converge() {
            if (convergeAt >= 0) return;
            AndroidUtilities.cancelRunOnUIThread(pulse);
            final float t = seconds(start);
            for (int i = 0; i < bubbles.size(); i++) {
                final Bubble bubble = bubbles.get(i);
                bubble.fromSize = orbitState(i, t, point);
                bubble.fromX = point[0];
                bubble.fromY = point[1];
            }
            convergeAt = SystemClock.uptimeMillis();
            invalidate();
        }

        /** The blue drop swells, a checkmark is drawn on it, and the caption says the feed is ready. */
        void finish() {
            if (finishAt >= 0) return;
            dropFromSize = dp(MERGED);
            finishAt = SystemClock.uptimeMillis();
            try {
                performHapticFeedback(HapticFeedbackConstants.CONFIRM, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            } catch (Exception ignore) {
            }
            invalidate();
        }

        float[] getDropCenterOnScreen() {
            final int[] location = new int[2];
            getLocationOnScreen(location);
            return new float[] {location[0] + centerX, location[1] + centerY};
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float t = seconds(start);
            final float tc = convergeAt >= 0 ? seconds(convergeAt) : -1;
            // The bubbles light up in turn, a tick each, from once they have reached the ring.
            if (!pulseScheduled && convergeAt < 0 && !bubbles.isEmpty()) {
                pulseScheduled = true;
                AndroidUtilities.runOnUIThread(pulse, t < 0.75f ? (long) ((0.75f - t) * 1000) : 320);
            }
            final float tf = finishAt >= 0 ? seconds(finishAt) : -1;

            // The ring draws itself in, and shrinks into the centre with the bubbles.
            float ringScale = 1f, ringAlpha = 1f;
            if (tc >= 0) {
                final float q = CubicBezierInterpolator.EASE_IN.getInterpolation(Math.min(1f, tc / 0.35f));
                ringScale = lerp(1f, 0.2f, q);
                ringAlpha = 1f - q;
            }
            if (ringAlpha > 0) {
                final float sweep = 360f * smoothstep(0f, 1f, (t - 0.15f) / 0.8f);
                final float r = ringDiameter / 2f * ringScale;
                rect.set(centerX - r, centerY - r, centerX + r, centerY + r);
                ringPaint.setAlpha((int) (Color.alpha(Theme.multAlpha(primary, 0.12f)) * ringAlpha));
                canvas.drawArc(rect, -90, sweep, false, ringPaint);
            }

            // The News icon in the middle, breathing.
            float iconAlpha = smoothstep(0f, 1f, (t - 0.3f) / 0.4f), iconScale = 1f;
            if (!reduceMotion && tc < 0) {
                iconScale = 1f + 0.05f * (1f - (float) Math.cos(Math.max(0, t - 0.3f) * Math.PI / 0.9f));
            }
            if (tc >= 0) {
                final float q = CubicBezierInterpolator.EASE_IN.getInterpolation(Math.min(1f, tc / 0.3f));
                iconAlpha *= 1f - q;
                iconScale *= lerp(1f, 0.5f, q);
            }
            if (iconAlpha > 0) {
                final float half = dp(FEED_ICON) / 2f * iconScale;
                feedIcon.setBounds((int) (centerX - half), (int) (centerY - half), (int) (centerX + half), (int) (centerY + half));
                feedIcon.setAlpha((int) (255 * iconAlpha));
                feedIcon.draw(canvas);
            }

            // The bubbles: on their way, on the ring, converging, hidden under the swelling drop.
            final float bubblesAlpha = tf >= 0 ? Math.max(0f, 1f - tf / 0.2f) : 1f;
            for (int i = 0; i < bubbles.size() && bubblesAlpha > 0; i++) {
                final Bubble bubble = bubbles.get(i);
                float x, y, size, glyphAlpha = 1f, discAlpha;
                if (tc < 0) {
                    size = orbitState(i, t, point);
                    x = point[0];
                    y = point[1];
                    discAlpha = Math.min(1f, spring(t - (0.05f + i * 0.045f), 0.75f, 0.78f) * 1.5f);
                } else {
                    final float q = spring(tc - i * 0.02f, 0.5f, 0.82f);
                    x = lerp(bubble.fromX, centerX, q);
                    y = lerp(bubble.fromY, centerY, q);
                    size = lerp(bubble.fromSize, dp(MERGED), q);
                    glyphAlpha = Math.max(0f, 1f - tc / 0.15f);
                    discAlpha = 1f;
                }
                bubblePaint.setAlpha((int) (Color.alpha(Theme.multAlpha(primary, 0.08f)) * discAlpha * bubblesAlpha));
                canvas.drawCircle(x, y, size / 2f, bubblePaint);
                if (glyphAlpha > 0) {
                    // Lit: the glyph in the accent colour ("#"), an emoji stays as it is.
                    int color = primary;
                    if (bubble.litAt > 0 && tc < 0) {
                        final float d = (SystemClock.uptimeMillis() - bubble.litAt) / 1000f;
                        final float lit = d < 0.16f ? d / 0.16f : Math.max(0f, 1f - (d - 0.16f) / 0.35f);
                        color = androidx.core.graphics.ColorUtils.blendARGB(primary, accent, lit);
                    }
                    drawIcon(canvas, bubble.icon, x, y, (int) Math.min(dp(22), size * 0.55f), glyphAlpha * bubblesAlpha, color);
                }
            }

            // The drop they merge into: blue once they have stuck together, swelling into the checkmark's disc.
            if (tc >= 0) {
                float dropAlpha = 0.92f * smoothstep(0f, 1f, (tc - 0.3f) / 0.3f);
                float dropSize = dp(MERGED);
                if (tf >= 0) {
                    dropAlpha = 0.92f;
                    dropSize = lerp(dropFromSize, dp(CHECKMARK), spring(tf, 0.6f, 0.62f));
                }
                if (dropAlpha > 0) {
                    dropPaint.setAlpha((int) (255 * dropAlpha));
                    canvas.drawCircle(centerX, centerY, dropSize / 2f, dropPaint);
                }
                if (tf >= 0) {
                    final float draw = CubicBezierInterpolator.EASE_OUT.getInterpolation(Math.max(0f, Math.min(1f, (tf - 0.12f) / 0.35f)));
                    if (draw > 0) {
                        final float s = dropSize, left = centerX - s / 2f, top = centerY - s / 2f;
                        checkPath.reset();
                        checkPath.moveTo(left + s * 0.29f, top + s * 0.52f);
                        checkPath.lineTo(left + s * 0.44f, top + s * 0.66f);
                        checkPath.lineTo(left + s * 0.72f, top + s * 0.37f);
                        checkMeasure.setPath(checkPath, false);
                        checkSegment.reset();
                        checkMeasure.getSegment(0, checkMeasure.getLength() * draw, checkSegment, true);
                        checkPaint.setStrokeWidth(dp(7) * s / dp(CHECKMARK));
                        canvas.drawPath(checkSegment, checkPaint);
                    }
                }
            }

            // The caption under the ring: shimmering while it thinks, then the feed is ready.
            final float captionY = centerY + (ringDiameter + bubbleSize) / 2f + dp(CAPTION_GAP) + dp(CAPTION_HEIGHT) / 2f;
            final float captionAlpha = smoothstep(0f, 1f, (t - 0.3f) / 0.4f);
            final float baseline = captionY - (captionPaint.descent() + captionPaint.ascent()) / 2f;
            final CharSequence text = TextUtils.ellipsize(preparing, captionPaint, getWidth() - dp(32), TextUtils.TruncateAt.END);
            final float swap = tf >= 0 ? Math.min(1f, tf / 0.25f) : 0f;
            if (swap < 1f && captionAlpha > 0) {
                final float width = captionPaint.measureText(text, 0, text.length());
                if (shimmer == null) {
                    shimmer = new LinearGradient(0, 0, 1, 0,
                        new int[] {Theme.multAlpha(secondary, 0.45f), secondary, Theme.multAlpha(secondary, 0.45f)},
                        new float[] {0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
                }
                // A brighter band sweeping across the caption, as a "thinking" text, every 1.4 s.
                final float sweep = (t % 1.4f) / 1.4f;
                final float band = width * 0.3f, from = centerX - width / 2f - band;
                shimmerMatrix.reset();
                shimmerMatrix.setScale(band, 1f);
                shimmerMatrix.postTranslate(from + (width + band) * sweep, 0);
                shimmer.setLocalMatrix(shimmerMatrix);
                if (reduceMotion) {
                    captionPaint.setShader(null);
                    captionPaint.setColor(secondary);
                    captionPaint.setAlpha((int) (Color.alpha(secondary) * captionAlpha * (1f - swap)));
                } else {
                    // The shader gives the colour; the paint's alpha fades it.
                    captionPaint.setShader(shimmer);
                    captionPaint.setColor(Color.BLACK);
                    captionPaint.setAlpha((int) (255 * captionAlpha * (1f - swap)));
                }
                canvas.drawText(text, 0, text.length(), centerX, baseline, captionPaint);
                captionPaint.setShader(null);
            }
            if (swap > 0f) {
                captionPaint.setColor(primary);
                captionPaint.setAlpha((int) (Color.alpha(primary) * swap));
                final CharSequence done = TextUtils.ellipsize(ready, captionPaint, getWidth() - dp(32), TextUtils.TruncateAt.END);
                canvas.drawText(done, 0, done.length(), centerX, baseline, captionPaint);
            }

            invalidate();
        }

        private static float smoothstep(float edge0, float edge1, float x) {
            final float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
            return t * t * (3f - 2f * t);
        }

        /**
         * A spring's progress {@code t} seconds into it (0 before it starts), as UIKit's spring of {@code duration} and
         * {@code damping}: an underdamped oscillator settling on 1.
         */
        static float spring(float t, float duration, float damping) {
            if (t <= 0) return 0f;
            if (t >= duration * 1.6f) return 1f;
            final double omega = 2 * Math.PI / (duration * 0.9);
            final double zeta = Math.min(0.999, damping);
            final double wd = omega * Math.sqrt(1 - zeta * zeta);
            final double decay = Math.exp(-zeta * omega * t);
            return (float) (1 - decay * (Math.cos(wd * t) + zeta * omega / wd * Math.sin(wd * t)));
        }
    }
}
