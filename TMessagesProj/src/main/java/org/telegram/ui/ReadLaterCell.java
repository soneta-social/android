package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLObject;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

final class ReadLaterCell extends FrameLayout implements Theme.Colorable {
    private final int account;
    private final Theme.ResourcesProvider resources;
    private final LinearLayout card;
    private final BackupImageView avatar;
    private final TextView source, date, preview;
    private final View unread;

    private ReadLaterCell(Context context, int account, Theme.ResourcesProvider resources) {
        super(context);
        this.account = account;
        this.resources = resources;
        setLayoutDirection(LocaleController.isRTL ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        addView(card, LayoutHelper.createFrame(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP, 12, 5, 12, 5));

        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(header, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        avatar = new BackupImageView(context);
        avatar.getImageReceiver().setCurrentAccount(account);
        avatar.setRoundRadius(dp(20));
        header.addView(avatar, LayoutHelper.createLinear(40, 40));

        LinearLayout metadata = new LinearLayout(context);
        metadata.setOrientation(LinearLayout.VERTICAL);
        header.addView(metadata, LayoutHelper.createLinear(0, WRAP_CONTENT, 1f, 10, 0, 10, 0));
        source = label(15, 1);
        source.setTypeface(AndroidUtilities.bold());
        metadata.addView(source, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        date = label(13, 1);
        metadata.addView(date, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, 2, 0, 0));
        unread = new View(context);
        header.addView(unread, LayoutHelper.createLinear(8, 8));

        preview = label(15, 3);
        preview.setLineSpacing(dp(2), 1f);
        card.addView(preview, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, 10, 0, 0));
        updateColors();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // The list can supply AT_MOST. Keep short posts aligned with the longer cards.
        int width = MeasureSpec.getSize(widthMeasureSpec);
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec);
    }

    private TextView label(int size, int lines) {
        TextView label = new TextView(getContext());
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        label.setGravity(Gravity.START);
        label.setMaxLines(lines);
        label.setEllipsize(TextUtils.TruncateAt.END);
        return label;
    }

    @Override
    public void updateColors() {
        card.setBackground(Theme.createRoundRectDrawable(dp(16), Theme.getColor(Theme.key_windowBackgroundWhite, resources)));
        source.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resources));
        date.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resources));
        preview.setTextColor(source.getCurrentTextColor());
        unread.setBackground(Theme.createRoundRectDrawable(dp(4), Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, resources)));
    }

    private void bind(ReadLaterEntry entry) {
        TLObject peer = MessagesController.getInstance(account).getUserOrChat(entry.dialogId);
        AvatarDrawable placeholder = new AvatarDrawable();
        placeholder.setTextSize(dp(16));
        if (peer == null) {
            placeholder.setInfo(entry.dialogId, entry.title, null);
            avatar.setImageDrawable(placeholder);
        } else {
            placeholder.setInfo(account, peer);
            avatar.setForUserOrChat(peer, placeholder);
        }
        source.setText(entry.title);
        date.setText(LocaleController.formatDateAudio(entry.savedAt / 1000L, false));
        preview.setText(entry.maskedText().replace('\n', ' ').trim());
        unread.setVisibility(entry.read ? GONE : VISIBLE);
    }

    static final class Factory extends UItem.UItemFactory<ReadLaterCell> {
        static { setup(new Factory()); }

        static UItem of(ReadLaterEntry entry) {
            UItem item = UItem.ofFactory(Factory.class);
            item.object = entry;
            return item;
        }

        @Override
        public ReadLaterCell createView(Context context, RecyclerListView list, int account, int guid, Theme.ResourcesProvider resources) {
            return new ReadLaterCell(context, account, resources);
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView list) {
            ((ReadLaterCell) view).bind((ReadLaterEntry) item.object);
        }
    }
}
