package org.telegram.messenger.extended;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.widget.NestedScrollView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

/** Offers a Soneta release: its version, size and notes, and a button to download or install it. */
public class UpdateSheet extends BottomSheet {

    public static boolean show(Context context) {
        final SonetaRelease release = SonetaUpdater.getInstance().getRelease();
        if (context == null || release == null) {
            return false;
        }
        try {
            new UpdateSheet(context, release).show();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private UpdateSheet(Context context, SonetaRelease release) {
        super(context, false);
        fixNavigationBar();

        final LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);

        final TextView title = new TextView(context);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        title.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setText(LocaleController.getString(R.string.AppUpdate));
        layout.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 23, 16, 23, 0));

        final TextView subtitle = new TextView(context);
        subtitle.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        subtitle.setGravity(Gravity.CENTER_HORIZONTAL);
        subtitle.setText(release.apkSize > 0
            ? LocaleController.formatString(R.string.AppUpdateVersionAndSize, release.version, AndroidUtilities.formatFileSize(release.apkSize))
            : release.version);
        layout.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 23, 2, 23, 0));

        final TextView changelog = new TextView(context);
        changelog.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        changelog.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        changelog.setLineSpacing(dp(2), 1f);
        if (TextUtils.isEmpty(release.changelog)) {
            changelog.setText(AndroidUtilities.replaceTags(LocaleController.getString(R.string.AppUpdateChangelogEmpty)));
        } else {
            changelog.setText(Emoji.replaceEmoji(release.changelog, changelog.getPaint().getFontMetricsInt(), false));
            NotificationCenter.listenEmojiLoading(changelog);
        }
        final NestedScrollView scroll = new NestedScrollView(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                // Long notes scroll inside the sheet, so the buttons stay on screen.
                final int max = (int) (AndroidUtilities.displaySize.y * 0.45f);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(changelog, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        layout.addView(scroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 23, 16, 23, 0));

        final SonetaUpdater updater = SonetaUpdater.getInstance();
        final ButtonWithCounterView action = new ButtonWithCounterView(context, null);
        if (updater.getDownloadedFile() != null) {
            action.setText(LocaleController.getString(R.string.AppUpdateNow), false);
            action.setOnClickListener(v -> {
                final Activity activity = AndroidUtilities.findActivity(getContext());
                updater.install(activity);
                dismiss();
            });
        } else {
            action.setText(LocaleController.getString(R.string.AppUpdateDownloadNow), false);
            action.setOnClickListener(v -> {
                updater.download();
                dismiss();
            });
        }
        layout.addView(action, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 16, 16, 0));

        final ButtonWithCounterView later = new ButtonWithCounterView(context, false, null);
        later.setText(LocaleController.getString(R.string.AppUpdateRemindMeLater), false);
        later.setOnClickListener(v -> dismiss());
        layout.addView(later, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 16, 4, 16, 8));

        setCustomView(layout);
    }
}
