package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;

/**
 * [SONETA-BUBBLES] The Expanded feed's placeholder while its posts load: the message skeletons a channel shows while its
 * history loads (ChatActivity's chat list draws them), here top down as the feed runs. Each is an incoming bubble in
 * the chat's service tint with a light sweeping over it, and the channel's avatar at its foot, as the feed's bubbles
 * have it. Whole, it fills the page; as a row, it is one post high (the feed's next page on its way).
 */
public class FeedBubbleSkeletonView extends View {

    // ChatActivity's SKELETON_SATURATION and SKELETON_LIGHT_OVERLAY_ALPHA.
    private static final float SATURATION = 1.4f;
    private static final int LIGHT_OVERLAY_ALPHA = 22;

    private final Theme.ResourcesProvider resourcesProvider;
    private final boolean row;
    private View backgroundView;

    // A skeleton's right edge and height, drawn anew for each width.
    private final ArrayList<int[]> skeletons = new ArrayList<>();
    private int skeletonsWidth;

    private final Paint skeletonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint servicePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outlinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ColorMatrix colorMatrix = new ColorMatrix();
    private final MessageDrawable bubble;
    private final MessageDrawable.PathDrawParams bubbleParams = new MessageDrawable.PathDrawParams();
    private final RectF rect = new RectF();
    private final Matrix gradientMatrix = new Matrix();
    private LinearGradient gradient, outlineGradient;
    private int gradientWidth, color0, color1;

    public FeedBubbleSkeletonView(Context context, boolean row, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.row = row;
        this.resourcesProvider = resourcesProvider;
        bubble = new MessageDrawable(MessageDrawable.TYPE_TEXT, false, false, resourcesProvider);
        outlinePaint.setStyle(Paint.Style.STROKE);
        outlinePaint.setStrokeWidth(dp(1));
    }

    /** The wallpaper under the feed: the service tint is cut from it where the skeleton stands, as a chat's is. */
    public void setBackgroundView(View backgroundView) {
        this.backgroundView = backgroundView;
    }

    // The feed's grid: a bubble from the avatar's column (ChatActivity's skeletons in a chat with avatars), a post's
    // gap between them.
    private static int left() { return dp(51); }
    private static int gap() { return dp(16); }
    private static int padding() { return dp(4); }

    private int[] skeleton(int index, int width) {
        if (skeletonsWidth != width) {
            skeletons.clear();
            skeletonsWidth = width;
        }
        while (skeletons.size() <= index) {
            // A channel's skeleton (ChatActivity.getNewSkeleton): a post's height, a message's width.
            int height = dp(128) + Utilities.fastRandom.nextInt(dp(64));
            int right = (int) Math.min(width * 0.8f - dp(42), dp(42) + (0.4f + Utilities.fastRandom.nextFloat() * 0.35f) * width);
            skeletons.add(new int[] {right, height});
        }
        return skeletons.get(index);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (!row) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }
        int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, padding() + skeleton(0, width)[1] + padding());
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getMeasuredWidth();
        if (width <= 0) return;
        updateColors();
        updateGradient(width);

        Paint service = Theme.getThemePaint(Theme.key_paint_chatActionBackground, resourcesProvider);
        if (servicePaint.getColor() != service.getColor()) servicePaint.setColor(service.getColor());
        if (servicePaint.getShader() != service.getShader()) {
            servicePaint.setShader(service.getShader());
            colorMatrix.setSaturation(SATURATION);
            servicePaint.setColorFilter(new ColorMatrixColorFilter(colorMatrix));
        }
        boolean gradientService = resourcesProvider != null ? resourcesProvider.hasGradientService() : Theme.hasGradientService();
        boolean drawService = SharedConfig.getDevicePerformanceClass() != SharedConfig.PERFORMANCE_CLASS_LOW && gradientService;
        double luminance = ColorUtils.calculateLuminance(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
        boolean darkOverlay = luminance <= 0.7f && gradientService;
        boolean blackOverlay = luminance <= 0.01f && gradientService;
        if (drawService) {
            Theme.applyServiceShaderMatrixForView(this, backgroundView != null ? backgroundView : getRootView(), resourcesProvider);
        }
        Paint darken = Theme.chat_actionBackgroundGradientDarkenPaint;
        int wasDarkenAlpha = darken != null ? darken.getAlpha() : 0;
        if (darken != null && blackOverlay) darken.setAlpha(wasDarkenAlpha * 4);
        if (darken == null) darkOverlay = false;

        boolean dark = resourcesProvider != null ? resourcesProvider.isDark() : Theme.isCurrentThemeDark();
        float adaptDark = dark && servicePaint.getShader() != null ? .3f : 1f;
        int wasAlpha = skeletonPaint.getAlpha();
        int wasServiceAlpha = servicePaint.getAlpha();
        servicePaint.setAlpha((int) (0xFF * adaptDark));
        skeletonPaint.setAlpha((int) (adaptDark * wasAlpha));

        // A compact chat draws no incoming bubbles (MessageDrawable skips them): the skeletons are rounded boxes there.
        boolean compact = Theme.isCompactMode(resourcesProvider);
        int radius = dp(SharedConfig.bubbleRadius);
        int bottomLimit = getMeasuredHeight();
        int top = padding();
        for (int i = 0; top < bottomLimit; i++) {
            int[] skeleton = skeleton(i, width);
            int bottom = top + skeleton[1];
            if (compact) {
                rect.set(left() + dp(6), top, skeleton[0], bottom);
                if (drawService) canvas.drawRoundRect(rect, radius, radius, servicePaint);
                canvas.drawRoundRect(rect, radius, radius, skeletonPaint);
                if (darkOverlay) canvas.drawRoundRect(rect, radius, radius, darken);
                canvas.drawRoundRect(rect, radius, radius, outlinePaint);
            } else {
                bubble.setBounds(left(), top, skeleton[0], bottom);
                if (drawService) bubble.drawCached(canvas, bubbleParams, servicePaint);
                bubble.drawCached(canvas, bubbleParams, skeletonPaint);
                if (darkOverlay) bubble.drawCached(canvas, bubbleParams, darken);
                bubble.drawCached(canvas, bubbleParams, outlinePaint);
            }
            float cx = dp(48 - 21), cy = bottom - dp(21), r = dp(21);
            if (drawService) canvas.drawCircle(cx, cy, r, servicePaint);
            canvas.drawCircle(cx, cy, r, skeletonPaint);
            if (darkOverlay) canvas.drawCircle(cx, cy, r, darken);
            canvas.drawCircle(cx, cy, r, outlinePaint);
            if (row) break;
            top = bottom + gap();
        }

        servicePaint.setAlpha(wasServiceAlpha);
        skeletonPaint.setAlpha(wasAlpha);
        if (darken != null) darken.setAlpha(wasDarkenAlpha);
        invalidate();
    }

    // ChatActivity's skeleton colors: the list selector's, lighter in the middle of the sweep.
    private void updateColors() {
        int selector = Theme.getColor(Theme.key_listSelector, resourcesProvider);
        boolean dark = ColorUtils.calculateLuminance(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider)) <= 0.7f;
        int color0 = ColorUtils.blendARGB(selector, Color.argb(dark ? 0x21 : 0x03, 0xFF, 0xFF, 0xFF), dark ? 0.9f : 0.5f);
        int color1 = ColorUtils.setAlphaComponent(selector, dark ? 24 : LIGHT_OVERLAY_ALPHA);
        if (gradient != null && this.color0 == color0 && this.color1 == color1) return;
        this.color0 = color0;
        this.color1 = color1;
        gradientWidth = dp(200);
        gradient = new LinearGradient(0, 0, gradientWidth, 0, new int[] {color1, color0, color0, color1}, new float[] {0f, .4f, .6f, 1f}, Shader.TileMode.CLAMP);
        skeletonPaint.setShader(gradient);
        int outlineColor = Color.argb(dark ? 0x2B : 0x60, 0xFF, 0xFF, 0xFF);
        outlineGradient = new LinearGradient(0, 0, gradientWidth, 0, new int[] {Color.TRANSPARENT, outlineColor, outlineColor, Color.TRANSPARENT}, new float[] {0f, .4f, .6f, 1f}, Shader.TileMode.CLAMP);
        outlinePaint.setShader(outlineGradient);
    }

    // The sweep runs across the width as a chat's does (a width every 400ms), from the clock: every skeleton on
    // screen (the page's, a row's) sweeps together.
    private void updateGradient(int width) {
        float span = width * 2f + gradientWidth * 2f;
        float translation = (SystemClock.elapsedRealtime() * (width / 400f)) % span - gradientWidth * 2f;
        gradientMatrix.setTranslate(translation, 0);
        gradient.setLocalMatrix(gradientMatrix);
        outlineGradient.setLocalMatrix(gradientMatrix);
    }

    /** The row skeleton as a list item: the feed's next page loading under its posts. */
    public static class Factory extends UItem.UItemFactory<FeedBubbleSkeletonView> {
        static { setup(new Factory()); }

        @Override
        public FeedBubbleSkeletonView createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            return new FeedBubbleSkeletonView(context, true, resourcesProvider);
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            ((FeedBubbleSkeletonView) view).setBackgroundView(item.object instanceof View ? (View) item.object : null);
        }

        @Override
        public boolean isClickable() {
            return false;
        }

        /** background: the wallpaper under the feed. */
        public static UItem of(int id, View background) {
            UItem item = UItem.ofFactory(Factory.class);
            item.id = id;
            item.object = background;
            return item;
        }
    }
}
