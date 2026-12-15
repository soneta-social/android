package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.LinearLayout;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.ActionBarPopupWindow;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.Components.blur3.utils.Blur3Utils;
import org.telegram.utils.glass.source.GlassSourceBitmap;

/**
 * [SONETA-POST-MENU] A feed post's menu as a chat shows a message's (ChatActivity.createMenu): the post stays where it
 * is, full size, over the dimmed screen, cut to the feed's visible band as a chat cuts a message to its list; the
 * reactions the channel allows float over the menu, and the menu opens at the press. Both are glass over the screen as
 * it was when the menu opened.
 */
public class FeedPostMenu {

    // A chat's dim: black at 20% (ChatActivity.dimBehindView), in 320ms.
    private static final float DIM = .2f;

    private final BaseFragment fragment;
    private final View post;
    private final Theme.ResourcesProvider resourcesProvider;
    private final Context context;

    private final GlassSourceBitmap glassSource = new GlassSourceBitmap();
    private final BlurredBackgroundDrawableViewFactory glass = new BlurredBackgroundDrawableViewFactory(glassSource);
    private final ActionBarPopupWindow.ActionBarPopupWindowLayout menu;
    private final Rect backgroundPaddings = new Rect();

    private ReactionsContainerLayout reactions;
    private MessageObject reactionsMessage;
    private TLRPC.ChatFull reactionsChatFull;

    private int clipTop = 0, clipBottom = Integer.MAX_VALUE / 2;

    private ActionBarPopupWindow window;
    private ViewGroup overlay;
    private Scrim scrim;
    private ValueAnimator scrimAnimator;
    private ViewTreeObserver.OnPreDrawListener preDraw;
    private Runnable onDismiss;
    private boolean closing;

    public FeedPostMenu(BaseFragment fragment, View post, Theme.ResourcesProvider resourcesProvider) {
        this.fragment = fragment;
        this.post = post;
        this.resourcesProvider = resourcesProvider;
        this.context = fragment.getParentActivity();

        menu = new ActionBarPopupWindow.ActionBarPopupWindowLayout(context, R.drawable.popup_fixed_alert4, resourcesProvider, 0);
        menu.setMinimumWidth(dp(200));
        Drawable shadow = context.getResources().getDrawable(R.drawable.popup_fixed_alert4).mutate();
        shadow.getPadding(backgroundPaddings);
        ThemeBind.backgroundColor(menu, Theme.key_actionBarDefaultSubmenuBackground, resourcesProvider);
        menu.setBackground(glass.create(menu, true)
            .setColorProvider(BlurredBackgroundProviderImpl.messageMenuBackground(resourcesProvider))
            .setRadius(dp(12))
            .setPadding(dp(8)));
    }

    /** The band of the window (from its top) the post shows in over the dim: under the header, over the tab bar. */
    public FeedPostMenu setClip(int top, int bottom) {
        clipTop = top;
        clipBottom = bottom;
        return this;
    }

    public FeedPostMenu setOnDismiss(Runnable onDismiss) {
        this.onDismiss = onDismiss;
        return this;
    }

    /** An action: the menu closes, then it runs. */
    public ActionBarMenuSubItem add(int icon, CharSequence text, Runnable action) {
        ActionBarMenuSubItem item = new ActionBarMenuSubItem(context, false, false, resourcesProvider);
        item.setMinimumWidth(dp(200));
        item.setTextAndIcon(text, icon);
        item.setOnClickListener(v -> {
            dismiss();
            action.run();
        });
        menu.addView(item);
        return item;
    }

    public FeedPostMenu addGap() {
        menu.addView(new ActionBarPopupWindow.GapView(context, resourcesProvider), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 8));
        return this;
    }

    public FeedPostMenu addView(View view, int height) {
        menu.addView(view, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, height));
        return this;
    }

    public int getItemsCount() {
        return menu.getItemsCount();
    }

    /** The reactions over the menu, as a chat's: the post's reactions message and its channel's info. */
    public ReactionsContainerLayout setReactions(MessageObject message, TLRPC.ChatFull chatFull, ReactionsContainerLayout.ReactionsContainerDelegate delegate) {
        reactions = new ReactionsContainerLayout(ReactionsContainerLayout.TYPE_DEFAULT, fragment, context, fragment.getCurrentAccount(), resourcesProvider);
        reactions.setBackgroundFactory(glass, BlurredBackgroundProviderImpl.messageMenuReactionsBackground(resourcesProvider));
        int pad = 22, sPad = 24;
        reactions.setPadding(dp(4) + (LocaleController.isRTL ? 0 : sPad), dp(4), dp(4) + (LocaleController.isRTL ? sPad : 0), dp(pad));
        reactions.setDelegate(delegate);
        reactionsMessage = message;
        reactionsChatFull = chatFull;
        return reactions;
    }

    public ReactionsContainerLayout getReactions() {
        return reactions;
    }

    public boolean isShowing() {
        return window != null && window.isShowing();
    }

    /** Opens the menu at the press, (x, y) in the post. */
    public void show(float x, float y) {
        View fragmentView = fragment.getFragmentView();
        if (window != null || closing || context == null || fragmentView == null || !post.isAttachedToWindow() || fragment.getParentLayout() == null) return;
        overlay = fragment.getParentLayout().getOverlayContainerView();
        if (overlay == null) return;

        // The dim, the post over it, and the screen as it was for the glass.
        scrim = new Scrim(context);
        overlay.addView(scrim, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        overlay.getViewTreeObserver().addOnPreDrawListener(preDraw = () -> {
            if (scrim != null) scrim.invalidate();
            return true;
        });
        ScrimOptions.makeGlobalBlurBitmaps((bitmapBg, bitmapOptions) -> {
            glassSource.setBitmap(bitmapOptions);
            Blur3Utils.checkBitmapSourceMatrixScale(glassSource, scrim != null ? scrim : fragmentView);
            glass.invalidateAllLinkedViews();
        });
        animateScrim(true);

        int[] heightLimit = new int[1];
        ChatScrimPopupContainerLayout container = new ChatScrimPopupContainerLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                // The container keeps the height it first had; the menu may still grow to the room it was given (the
                // emoji packs' line, once their names load).
                if (heightLimit[0] > 0) setMaxHeight(heightLimit[0]);
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getRepeatCount() == 0) {
                    dismiss();
                }
                return super.dispatchKeyEvent(event);
            }

            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                boolean handled = super.dispatchTouchEvent(ev);
                if (ev.getAction() == MotionEvent.ACTION_DOWN && !handled) {
                    dismiss();
                }
                return handled;
            }
        };
        Rect hit = new Rect();
        int[] position = new int[2];
        container.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (window != null && window.isShowing()) {
                    View content = window.getContentView();
                    content.getLocationInWindow(position);
                    hit.set(position[0], position[1], position[0] + content.getMeasuredWidth(), position[1] + content.getMeasuredHeight());
                    if (!hit.contains((int) event.getX(), (int) event.getY())) dismiss();
                }
            } else if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                dismiss();
            }
            return false;
        });

        boolean withReactions = reactions != null;
        if (withReactions) {
            int pad = 22;
            container.addView(reactions, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, (int) (52 + reactions.getTopOffset() / AndroidUtilities.density + pad), Gravity.RIGHT, 0, 50, 0, -20));
            container.setReactionsLayout(reactions);
            container.setClipChildren(false);
            // In its parent first: setMessage sizes the bar by its layout params.
            reactions.setMessage(reactionsMessage, reactionsChatFull, true);
            reactions.setTransitionProgress(0);
            reactions.setParentLayout(container);
        }
        container.addView(menu, LayoutHelper.createLinearRelatively(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT, withReactions ? 16 : 0, 0, withReactions ? 36 : 0, 0));
        container.setPopupWindowLayout(menu);

        // The rows' ripples follow the menu's rounded top and bottom.
        int count = menu.getItemsCount();
        for (int i = 0; i < count; i++) {
            View item = menu.getItemAt(i);
            if (item instanceof ActionBarMenuSubItem) {
                ((ActionBarMenuSubItem) item).updateSelectorBackground(i == 0, i == count - 1);
            }
        }

        ReactionsContainerLayout bar = reactions;
        window = new ActionBarPopupWindow(container, LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT) {
            @Override
            public void dismiss(boolean animated) {
                super.dismiss(animated);
                if (bar != null) bar.dismissParent(animated);
                close();
            }
        };
        window.setOnDismissListener(this::close);
        window.setPauseNotifications(true);
        window.setDismissAnimationDuration(220);
        window.setOutsideTouchable(true);
        window.setClippingEnabled(true);
        if (!withReactions || !ReactionsContainerLayout.allowSmoothEnterTransition()) {
            window.setAnimationStyle(R.style.PopupContextAnimation);
        } else {
            window.setAnimationStyle(0);
        }
        window.setFocusable(true);
        container.measure(View.MeasureSpec.makeMeasureSpec(dp(1000), View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(dp(1000), View.MeasureSpec.AT_MOST));
        window.setInputMethodMode(ActionBarPopupWindow.INPUT_METHOD_NOT_NEEDED);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        window.getContentView().setFocusableInTouchMode(true);
        menu.setFitItems(true);
        ItemOptions.setGapBackgroundColor(menu, Theme.multAlpha(Theme.getColor(Theme.key_actionBarDefaultSubmenuItem, resourcesProvider), 0.06f));

        // At the press, as a chat places it: its right edge just left of the finger, its top at it (a tall menu rises
        // to leave the finger 240dp into it), within the screen.
        View root = fragmentView.getRootView();
        int[] location = new int[2];
        post.getLocationInWindow(location);
        float pressX = location[0] + x, pressY = location[1] + y;
        fragmentView.getLocationInWindow(location);
        int fragmentTop = location[1];
        Rect visible = new Rect();
        root.getWindowVisibleDisplayFrame(visible);
        int totalHeight = Math.min(root.getHeight(), visible.bottom > 0 ? visible.bottom : root.getHeight());
        int width = container.getMeasuredWidth();
        int popupX = (int) pressX - width + backgroundPaddings.left - dp(28);
        popupX = Math.max(dp(6), Math.min(root.getWidth() - dp(6) - width, popupX));
        int height = container.getMeasuredHeight() + dp(48);
        int minY = fragmentTop + dp(24);
        int maxY = totalHeight - height - dp(8);
        int popupY;
        if (height < totalHeight) {
            popupY = (int) pressY;
            if (height - backgroundPaddings.top - backgroundPaddings.bottom > dp(240)) {
                popupY += dp(240) - height;
            }
            popupY = Utilities.clamp(popupY, maxY, minY);
        } else {
            popupY = AndroidUtilities.statusBarHeight;
        }
        heightLimit[0] = maxY + height - popupY;
        container.setMaxHeight(heightLimit[0]);
        window.showAtLocation(fragmentView, Gravity.LEFT | Gravity.TOP, popupX, popupY);
        if (withReactions) reactions.startEnterAnimation(true);
    }

    public void dismiss() {
        if (window != null) {
            window.dismiss();
        } else {
            close();
        }
    }

    /** The menu goes; the dim fades from under the post, which stays over it to the end. */
    private void close() {
        if (closing) return;
        closing = true;
        animateScrim(false);
        if (onDismiss != null) {
            Runnable done = onDismiss;
            onDismiss = null;
            done.run();
        }
    }

    private void animateScrim(boolean in) {
        if (scrim == null) return;
        if (scrimAnimator != null) scrimAnimator.cancel();
        scrimAnimator = ValueAnimator.ofFloat(scrim.progress, in ? 1f : 0f);
        scrimAnimator.addUpdateListener(a -> {
            if (scrim != null) {
                scrim.progress = (float) a.getAnimatedValue();
                scrim.invalidate();
            }
        });
        if (!in) {
            scrimAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    removeScrim();
                }
            });
        }
        scrimAnimator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        scrimAnimator.setDuration(320);
        scrimAnimator.start();
    }

    private void removeScrim() {
        if (overlay != null && preDraw != null) {
            overlay.getViewTreeObserver().removeOnPreDrawListener(preDraw);
        }
        preDraw = null;
        if (scrim != null) AndroidUtilities.removeFromParent(scrim);
        scrim = null;
    }

    /** The dim over the whole window, and the post in its place over it. */
    private class Scrim extends View {
        private final int[] postLocation = new int[2], location = new int[2];
        float progress;

        Scrim(Context context) {
            super(context);
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            // The glass maps the screen's picture onto this view, the whole window: once it has its size.
            if (Blur3Utils.checkBitmapSourceMatrixScale(glassSource, this)) glass.invalidateAllLinkedViews();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(ColorUtils.setAlphaComponent(Color.BLACK, (int) (0xFF * DIM * progress)));
            if (!post.isAttachedToWindow()) return;
            post.getLocationInWindow(postLocation);
            getLocationInWindow(location);
            canvas.save();
            canvas.clipRect(0, Math.max(0, clipTop - location[1]), getWidth(), Math.min(getHeight(), clipBottom - location[1]));
            canvas.translate(postLocation[0] - location[0], postLocation[1] - location[1]);
            post.draw(canvas);
            canvas.restore();
        }
    }
}
