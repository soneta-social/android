package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;
import static org.telegram.ui.Components.LayoutHelper.createFrame;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ColoredImageSpan;
import org.telegram.ui.Components.Reactions.ReactionsLayoutInBubble;
import org.telegram.ui.Components.ShareAlert;

import java.util.ArrayList;
import java.util.Collections;

public class ClipsActivity extends BaseFragment implements MainTabsActivity.TabFragmentDelegate {
    private boolean addedOnly;
    private final ClipsFeed[] feeds = new ClipsFeed[2];
    private final int[] positions = new int[2];
    private final TextView[] tabs = new TextView[2];
    private int selected, displayed;
    private boolean visible, resumed;
    private RecyclerView pager;
    private LinearLayoutManager layout;
    private PagerSnapHelper snap;
    private SwipeRefreshLayout refresh;
    private TextView status;
    private ClipPageView current, prepared;
    ClipFloatingPlayer floating;

    ClipsActivity(boolean addedOnly) {
        this.addedOnly = addedOnly;
        selected = addedOnly ? 1 : 0;
        setHasOwnBackground(true);
    }

    @Override public ActionBar createActionBar(Context context) {
        return null;
    }

    @Override public View createView(Context context) {
        stop();
        FrameLayout root = new FrameLayout(context);
        fragmentView = root;
        root.setBackgroundColor(Color.BLACK);
        refresh = new SwipeRefreshLayout(context);
        root.addView(refresh, createFrame(MATCH_PARENT, MATCH_PARENT));
        pager = new RecyclerView(context);
        layout = new LinearLayoutManager(context) {
            @Override protected void calculateExtraLayoutSpace(RecyclerView.State state, int[] extra) {
                extra[0] = 0;
                extra[1] = getHeight();
            }
        };
        pager.setLayoutManager(layout);
        pager.setItemAnimator(null);
        pager.setOverScrollMode(View.OVER_SCROLL_NEVER);
        snap = new PagerSnapHelper();
        snap.attachToRecyclerView(pager);
        refresh.addView(pager);
        refresh.setProgressViewOffset(false, AndroidUtilities.statusBarHeight, AndroidUtilities.statusBarHeight + dp(74));
        refresh.setOnRefreshListener(() -> feed().refresh());
        pager.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @Override public int getItemCount() { return displayed; }
            @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int type) {
                return new RecyclerView.ViewHolder(new ClipPageView(context, ClipsActivity.this)) {};
            }
            @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int index) {
                ClipPageView page = (ClipPageView) holder.itemView;
                releasePage(page);
                page.bind(feed().items.get(index));
            }
            @Override public void onViewRecycled(RecyclerView.ViewHolder holder) {
                releasePage((ClipPageView) holder.itemView);
            }
        });
        pager.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(RecyclerView view, int state) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) settle();
            }
        });
        pager.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> pager.post(this::settle));
        status = label(context, "", 16);
        status.setOnClickListener(v -> feed().retry());
        root.addView(status, createFrame(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER));
        LinearLayout header = new LinearLayout(context);
        header.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x99000000, 0}));
        header.setGravity(Gravity.CENTER);
        header.setPadding(0, AndroidUtilities.statusBarHeight + dp(4), 0, dp(18));
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            tabs[i] = label(context, getString(i == 0 ? R.string.NewsForYou : R.string.Added), 16);
            tabs[i].setTypeface(Typeface.DEFAULT_BOLD);
            tabs[i].setOnClickListener(v -> select(index));
            header.addView(tabs[i]);
        }
        root.addView(header, createFrame(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP));
        if (addedOnly) showLock();
        displayed = 0;
        select(selected);
        return root;
    }

    static TextView label(Context context, String text, int size) {
        TextView v = new TextView(context);
        v.setText(text);
        v.setTextSize(size);
        v.setGravity(Gravity.CENTER);
        v.setTextColor(Color.WHITE);
        v.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
        v.setPadding(dp(12), dp(12), dp(12), dp(12));
        return v;
    }

    private ClipsFeed feed() { return feeds[selected]; }

    private void showLock() {
        SpannableStringBuilder title = new SpannableStringBuilder("l ").append(getString(R.string.NewsForYou));
        title.setSpan(new ColoredImageSpan(R.drawable.msg_mini_lock3), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        tabs[0].setText(title);
    }

    private void switchToAddedOnly() {
        if (addedOnly) return;
        addedOnly = true;
        for (int i = 0; i < feeds.length; i++) {
            if (feeds[i] != null) feeds[i].destroy();
            feeds[i] = null;
            positions[i] = 0;
        }
        showLock();
        select(1);
    }

    private void select(int index) {
        if (addedOnly && index == 0) {
            AndroidUtilities.shakeViewSpring(tabs[0]);
            if (getParentActivity() != null) showAsSheet(new PremiumPreviewFragment("news_feed"));
            return;
        }
        pager.stopScroll();
        stop();
        selected = index;
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setAlpha(i == index ? 1f : .6f);
            tabs[i].setSelected(i == index);
        }
        if (feed() == null) {
            feeds[index] = new ClipsFeed(currentAccount, classGuid, index == 0, addedOnly, this::switchToAddedOnly, reset -> {
                if (reset) positions[index] = 0;
                if (index == selected && fragmentView != null) update(reset);
            });
        }
        update(true);
        if (visible && !feed().started) feed().refresh();
    }

    private void update(boolean replace) {
        ClipsFeed feed = feed();
        int old = displayed;
        displayed = feed.items.size();
        refresh.setRefreshing(feed.refreshing && displayed > 0);
        if (feed.error && displayed > 0) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred),
                    getString(R.string.Retry), feed::retry).show();
        }
        status.setVisibility(displayed == 0 ? View.VISIBLE : View.GONE);
        status.setText(getString(feed.loading ? R.string.Loading : feed.error ? R.string.Retry :
                selected == 0 ? R.string.ClipsEmpty : R.string.ClipsEmptyAdded));
        if (replace || displayed < old) {
            stop();
            pager.getAdapter().notifyDataSetChanged();
            layout.scrollToPositionWithOffset(positions[selected], 0);
            pager.post(this::settle);
        } else if (displayed > old) {
            pager.getAdapter().notifyItemRangeInserted(old, displayed - old);
            pager.post(this::settle);
        }
    }

    private void settle() {
        if (!visible || !resumed || pager == null || pager.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) return;
        ClipPageView page = (ClipPageView) snap.findSnapView(layout);
        if (page == null) return;
        int index = pager.getChildAdapterPosition(page);
        if (index < 0 || index >= displayed || page.message != feed().items.get(index)) return;
        if (page != current) {
            if (prepared == page) prepared = null;
            stop();
            positions[selected] = index;
            current = page;
            page.start();
            if (index + 3 >= displayed) feed().more();
        }
        if (prepared == null && index + 1 < displayed && ApplicationLoader.isConnectedToWiFi()) {
            prepared = (ClipPageView) layout.findViewByPosition(index + 1);
            if (prepared != null) prepared.prepare();
        }
    }

    private void releasePage(ClipPageView page) {
        if (page == current) current = null;
        if (page == prepared) prepared = null;
        page.stop();
    }

    private void stop() {
        if (current != null) current.stop();
        current = null;
        if (prepared != null) prepared.stop();
        prepared = null;
    }

    @Override public void onResume() {
        super.onResume();
        resumed = true;
        if (pager != null) pager.post(this::settle);
    }

    @Override public void onPause() {
        resumed = false;
        stop();
        super.onPause();
    }

    @Override public void onBecomeFullyVisible() {
        super.onBecomeFullyVisible();
        visible = true;
        if (floating != null) { floating.close(); floating = null; }
        if (feed() != null && !feed().started) feed().refresh();
        if (pager != null) pager.post(this::settle);
    }

    @Override public void onBecomeFullyHidden() {
        visible = false;
        stop();
        super.onBecomeFullyHidden();
    }

    @Override public void onFragmentDestroy() {
        visible = false;
        stop();
        if (floating != null) floating.close();
        for (ClipsFeed feed : feeds) if (feed != null) feed.destroy();
        super.onFragmentDestroy();
    }

    @Override public boolean canParentTabsSlide(MotionEvent event, boolean forward) { return true; }
    @Override public void onParentScrollToTop() {
        if (positions[selected] == 0) feed().refresh();
        else {
            layout.scrollToPositionWithOffset(0, 0);
            pager.post(this::settle);
        }
    }

    void open(MessageObject message, boolean post) {
        Bundle args = new Bundle();
        args.putLong("chat_id", -message.getDialogId());
        if (post) args.putInt("message_id", message.getId());
        if (getMessagesController().checkCanOpenChat(args, this)) presentFragment(new ChatActivity(args));
    }

    void comments(MessageObject message) {
        TLRPC.TL_messages_getDiscussionMessage req = new TLRPC.TL_messages_getDiscussionMessage();
        req.peer = getMessagesController().getInputPeer(message.getDialogId());
        req.msg_id = message.getId();
        int id = getConnectionsManager().sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!visible || !resumed || current == null || current.message != message) return;
            if (!(response instanceof TLRPC.TL_messages_discussionMessage) ||
                    ((TLRPC.TL_messages_discussionMessage) response).messages.isEmpty()) {
                open(message, true);
                return;
            }
            TLRPC.TL_messages_discussionMessage thread = (TLRPC.TL_messages_discussionMessage) response;
            getMessagesController().putUsers(thread.users, false);
            getMessagesController().putChats(thread.chats, false);
            ArrayList<MessageObject> posts = new ArrayList<>();
            for (TLRPC.Message post : thread.messages) posts.add(new MessageObject(currentAccount, post, true, true));
            Bundle args = new Bundle();
            args.putLong("chat_id", -posts.get(posts.size() - 1).getDialogId());
            args.putInt("message_id", Math.max(1, thread.read_inbox_max_id));
            args.putInt("unread_count", thread.unread_count);
            ChatActivity chat = new ChatActivity(args);
            chat.setThreadMessages(posts, getMessagesController().getChat(-message.getDialogId()), req.msg_id,
                    thread.read_inbox_max_id, thread.read_outbox_max_id, null);
            presentFragment(chat);
        }));
        getConnectionsManager().bindRequestToGuid(id, classGuid);
    }

    void like(MessageObject message) {
        ReactionsLayoutInBubble.VisibleReaction heart = ReactionsLayoutInBubble.VisibleReaction.fromEmojicon("❤");
        boolean added = message.selectReaction(heart, false, false);
        getSendMessagesHelper().sendReaction(message, new ArrayList<>(message.getChoosenReactions()),
                added ? heart : null, false, false, this, null);
    }

    void join(TLRPC.Chat chat, Runnable done) {
        getMessagesController().addUserToChat(chat.id, getUserConfig().getCurrentUser(), 0, null, this, done);
    }

    private String link(MessageObject message) {
        String username = ChatObject.getPublicUsername(getMessagesController().getChat(-message.getDialogId()));
        return "https://" + getMessagesController().linkPrefix + "/" +
                (TextUtils.isEmpty(username) ? "c/" + (-message.getDialogId()) : username) + "/" + message.getId();
    }

    void share(MessageObject message) {
        showDialog(new ShareAlert(getParentActivity(), new ArrayList<>(Collections.singletonList(message)),
                null, true, link(message), false, resourceProvider));
    }

    void menu(MessageObject message) {
        String[] options = {getString(R.string.ShareFile), getString(R.string.CopyLink), getString(R.string.ClipsWatch),
                getString(R.string.NewsInteresting), getString(R.string.NewsNotInterested), getString(R.string.ReportChat)};
        showDialog(new AlertDialog.Builder(getParentActivity(), resourceProvider).setItems(options, (dialog, which) -> {
            if (current == null || current.message != message) return;
            switch (which) {
                case 0: share(message); break;
                case 1:
                    AndroidUtilities.addToClipboard(link(message));
                    BulletinFactory.of(this).createCopyLinkBulletin().show();
                    break;
                case 2:
                    for (BaseFragment f : getParentLayout().getFragmentStack()) {
                        if (f instanceof MainTabsActivity) {
                            MainTabsActivity main = (MainTabsActivity) f;
                            current.floatVideo(main);
                            break;
                        }
                    }
                    break;
                case 3:
                case 4:
                    boolean liked = which == 3;
                    feed().feedback(message, liked);
                    if (!liked) {
                        positions[selected] = Math.max(0, Math.min(positions[selected], feed().items.size() - 1));
                        update(true);
                        if (displayed == 0) feed().more();
                    }
                    BulletinFactory.of(this).createSimpleBulletin(liked ? R.raw.news_thumb_up : R.raw.news_thumb_down,
                            getString(liked ? R.string.NewsInterestingDone : R.string.NewsNotInterestedDone)).show();
                    break;
                case 5: ReportBottomSheet.openMessage(this, message); break;
            }
        }).create());
    }
}
