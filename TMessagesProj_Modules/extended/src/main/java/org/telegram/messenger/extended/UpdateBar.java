package org.telegram.messenger.extended;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.graphics.Canvas;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.MediaActionDrawable;
import org.telegram.ui.Components.RadialProgress2;
import org.telegram.ui.IUpdateLayout;

/**
 * The bar at the bottom of the chat list while a Soneta update is available: tap to download it,
 * to cancel the download, then to install it. Built like the beta build's UpdateLayout, on
 * SonetaUpdater.
 */
public class UpdateBar extends IUpdateLayout {

    private final Activity activity;
    private final ViewGroup container;

    private FrameLayout layout;
    private RadialProgress2 icon;
    private AnimatedTextView textView;

    public UpdateBar(Activity activity, ViewGroup container) {
        super(activity, container);
        this.activity = activity;
        this.container = container;
    }

    @Override
    public void updateFileProgress(Object[] args) {
        final SonetaUpdater updater = SonetaUpdater.getInstance();
        if (layout == null || textView == null || !updater.isDownloading()) {
            return;
        }
        final float progress = updater.getProgress();
        icon.setProgress(progress, true);
        textView.setText(LocaleController.formatString(R.string.AppUpdateDownloading, (int) (progress * 100)));
        layout.invalidate();
    }

    @Override
    public void createUpdateUI(int currentAccount) {
        if (container == null || layout != null) {
            return;
        }
        layout = new FrameLayout(activity);
        layout.setVisibility(View.INVISIBLE);
        layout.setTranslationY(dp(44));
        layout.setBackground(Theme.getSelectorDrawable(0x40ffffff, false));
        container.addView(layout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 44, Gravity.LEFT | Gravity.BOTTOM));
        layout.setOnClickListener(v -> {
            final SonetaUpdater updater = SonetaUpdater.getInstance();
            if (icon.getIcon() == MediaActionDrawable.ICON_DOWNLOAD) {
                updater.download();
            } else if (icon.getIcon() == MediaActionDrawable.ICON_CANCEL) {
                updater.cancelDownload();
            } else {
                updater.install(activity);
            }
            updateAppUpdateViews(currentAccount, true);
        });

        textView = new AnimatedTextView(activity, true, true, true) {
            @Override
            protected void onDraw(Canvas canvas) {
                canvas.save();
                canvas.translate(dp(15), 0);
                super.onDraw(canvas);
                canvas.translate((getMeasuredWidth() - width()) / 2f - dp(30), dp(11));
                icon.draw(canvas);
                canvas.restore();
            }
        };
        textView.setTextSize(dp(15));
        textView.setTypeface(AndroidUtilities.bold());
        textView.setTextColor(0xffffffff);
        textView.setGravity(Gravity.CENTER);
        layout.addView(textView, LayoutHelper.createFrameMatchParent());
        textView.setText(LocaleController.getString(R.string.AppUpdate), false);

        icon = new RadialProgress2(textView);
        icon.setColors(0xffffffff, 0xffffffff, Theme.getColor(Theme.key_featuredStickers_addButton), Theme.getColor(Theme.key_featuredStickers_addButton));
        icon.setProgressRect(0, 0, dp(22), dp(22));
        icon.setCircleRadius(dp(11));
        icon.setAsMini();
    }

    @Override
    public void updateAppUpdateViews(int currentAccount, boolean animated) {
        if (container == null) {
            return;
        }
        final SonetaUpdater updater = SonetaUpdater.getInstance();
        if (updater.getRelease() != null) {
            createUpdateUI(currentAccount);
            if (updater.getDownloadedFile() != null) {
                icon.setIcon(MediaActionDrawable.ICON_UPDATE, true, animated);
                textView.setText(LocaleController.getString(R.string.AppUpdateNow), animated);
            } else if (updater.isDownloading()) {
                final float progress = updater.getProgress();
                icon.setIcon(MediaActionDrawable.ICON_CANCEL, true, animated);
                icon.setProgress(progress, animated);
                textView.setText(LocaleController.formatString(R.string.AppUpdateDownloading, (int) (progress * 100)), animated);
            } else {
                icon.setIcon(MediaActionDrawable.ICON_DOWNLOAD, true, animated);
                textView.setText(LocaleController.getString(R.string.AppUpdate), animated);
            }
            if (layout.getTag() != null) {
                return;
            }
            layout.setVisibility(View.VISIBLE);
            layout.setTag(1);
            if (animated) {
                layout.animate().translationY(0).setInterpolator(CubicBezierInterpolator.EASE_OUT).setListener(null).setDuration(180).start();
            } else {
                layout.setTranslationY(0);
            }
        } else {
            if (layout == null || layout.getTag() == null) {
                return;
            }
            layout.setTag(null);
            if (animated) {
                layout.animate().translationY(dp(44)).setInterpolator(CubicBezierInterpolator.EASE_OUT).setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (layout.getTag() == null) {
                            layout.setVisibility(View.INVISIBLE);
                        }
                    }
                }).setDuration(180).start();
            } else {
                layout.setTranslationY(dp(44));
                layout.setVisibility(View.INVISIBLE);
            }
        }
    }
}
