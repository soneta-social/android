package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.QuoteSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.view.OneShotPreDrawListener;

import org.json.JSONException;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

final class ReadLaterReaderActivity extends BaseFragment {
    private static final String SIZE_KEY = "read_later_font_size";
    private static final int MIN_SIZE = 14, MAX_SIZE = 30;
    private ReadLaterEntry entry;
    private ScrollView scroll;
    private TextView body, smaller, larger;
    private int size;
    private boolean revealed;

    ReadLaterReaderActivity(ReadLaterEntry entry) {
        this.entry = entry;
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(entry.title);
        actionBar.setSubtitle(LocaleController.formatDateAudio(entry.savedAt / 1000L, false));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override public void onItemClick(int id) {
                if (id == -1) finishFragment();
            }
        });

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        scroll = new ScrollView(context);
        root.addView(scroll, LayoutHelper.createLinear(MATCH_PARENT, 0, 1f));
        body = new TextView(context);
        body.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        body.setLineSpacing(0, 1.25f);
        body.setPadding(dp(22), dp(20), dp(22), dp(36));
        body.setTextIsSelectable(true);
        body.setText(formattedText());
        scroll.addView(body, LayoutHelper.createFrame(MATCH_PARENT, WRAP_CONTENT));

        if (!revealed && !entry.maskedText().equals(entry.text)) {
            TextView reveal = button(context, getString(R.string.ReaderReveal), 15);
            reveal.setOnClickListener(v -> {
                int offset = position();
                revealed = true;
                body.setText(formattedText());
                v.setVisibility(View.GONE);
                restore(offset);
            });
            root.addView(reveal, LayoutHelper.createLinear(MATCH_PARENT, 48));
        }
        View divider = new View(context);
        divider.setBackgroundColor(getThemedColor(Theme.key_divider));
        root.addView(divider, new LinearLayout.LayoutParams(MATCH_PARENT, 1));
        LinearLayout toolbar = new LinearLayout(context);
        toolbar.setPadding(dp(8), dp(4), dp(8), dp(4));
        root.addView(toolbar, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        smaller = button(context, "A−", 16);
        larger = button(context, "A+", 21);
        smaller.setContentDescription(getString(R.string.ReaderSmaller));
        larger.setContentDescription(getString(R.string.ReaderLarger));
        smaller.setOnClickListener(v -> resize(size - 2));
        larger.setOnClickListener(v -> resize(size + 2));
        toolbar.addView(smaller, LayoutHelper.createLinear(56, 48));
        toolbar.addView(larger, LayoutHelper.createLinear(56, 48));
        TextView original = button(context, getString(R.string.OpenMessage), 14);
        original.setOnClickListener(v -> openOriginal());
        toolbar.addView(original, LayoutHelper.createLinear(0, 48, 1f));
        setSize(getUserConfig().getPreferences().getInt(SIZE_KEY, 18));
        // The list may have resumed before the previous reader saved its position.
        ReadLaterEntry saved = currentEntry();
        if (saved != null) entry = saved;
        restore(entry.position);
        return fragmentView = root;
    }

    private TextView button(Context context, String text, int sp) {
        TextView button = new TextView(context);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        button.setTypeface(AndroidUtilities.bold());
        button.setGravity(Gravity.CENTER);
        button.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlueText));
        button.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), 2));
        return button;
    }

    private SpannableString formattedText() {
        SpannableString result = new SpannableString(revealed ? entry.text : entry.maskedText());
        for (ReadLaterEntry.Range range : entry.ranges) {
            Object span;
            switch (range.style) {
                case "bold": span = new StyleSpan(Typeface.BOLD); break;
                case "italic": span = new StyleSpan(Typeface.ITALIC); break;
                case "underline": span = new UnderlineSpan(); break;
                case "strike": span = new StrikethroughSpan(); break;
                case "code": span = new TypefaceSpan("monospace"); break;
                case "quote": span = new QuoteSpan(getThemedColor(Theme.key_windowBackgroundWhiteBlueText)); break;
                default: continue;
            }
            result.setSpan(span, range.start, range.start + range.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return result;
    }

    private int position() {
        Layout layout = body.getLayout();
        if (layout == null) return entry.position;
        int y = scroll.getScrollY() - body.getPaddingTop();
        return layout.getLineStart(layout.getLineForVertical(Math.max(0, y)));
    }

    private void restore(int offset) {
        ScrollView target = scroll;
        OneShotPreDrawListener.add(target, () -> {
            if (target != scroll || body.getLayout() == null) return;
            Layout layout = body.getLayout();
            int line = layout.getLineForOffset(offset);
            target.scrollTo(0, line == 0 ? 0 : body.getPaddingTop() + layout.getLineTop(line));
        });
    }

    private void setSize(int sp) {
        size = Math.max(MIN_SIZE, Math.min(MAX_SIZE, sp));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        smaller.setEnabled(size > MIN_SIZE);
        larger.setEnabled(size < MAX_SIZE);
        smaller.setAlpha(smaller.isEnabled() ? 1f : .35f);
        larger.setAlpha(larger.isEnabled() ? 1f : .35f);
    }

    private void resize(int sp) {
        int offset = position();
        setSize(sp);
        getUserConfig().getPreferences().edit().putInt(SIZE_KEY, size).apply();
        restore(offset);
    }

    @Override
    public void onPause() {
        super.onPause();
        if (body == null || body.getLayout() == null) return;
        int offset = position();
        if (offset == entry.position) return;
        ReadLaterEntry saved = currentEntry();
        if (saved == null) return;
        entry = saved.withPosition(offset);
        ReadLaterActivity.store(getUserConfig().getReadLaterPreferences(), entry);
    }

    private ReadLaterEntry currentEntry() {
        String value = getUserConfig().getReadLaterPreferences().getString(entry.key(), null);
        if (value == null) return null;
        try {
            ReadLaterEntry saved = ReadLaterEntry.decode(value);
            return saved.savedAt == entry.savedAt ? saved : null;
        } catch (JSONException e) {
            FileLog.e(e);
            return null;
        }
    }

    private void openOriginal() {
        Bundle args = new Bundle();
        args.putLong(entry.dialogId < 0 ? "chat_id" : "user_id", Math.abs(entry.dialogId));
        args.putInt("message_id", entry.messageId);
        if (getMessagesController().checkCanOpenChat(args, this)) {
            ChatActivity chat = new ChatActivity(args);
            chat.setCurrentAccount(currentAccount);
            presentFragment(chat);
        }
    }
}
