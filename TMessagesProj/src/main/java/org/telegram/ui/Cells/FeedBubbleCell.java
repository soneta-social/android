package org.telegram.ui.Cells;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.text.style.CharacterStyle;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManagerFixed;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * [SONETA-BUBBLES] A news post drawn as in a chat: the post's messages (an album's parts, or the message alone) in
 * chat bubbles, with the channel's avatar and name, laid out on the chat grid as a chat lays out an album.
 * One row of the feed per post, as {@link FeedItemCell} was, so the feed's reads, ads and telemetry keep their model.
 */
public class FeedBubbleCell extends FrameLayout {

    public interface Host {
        /** A tap on the bubble outside its media, links and buttons, or on its comments button. */
        void onBubbleOpen(FeedBubbleCell row, MessageObject message);
        /** A long press on the bubble. */
        void onBubbleLongPress(FeedBubbleCell row, ChatMessageCell cell, MessageObject message);
        /** A tap on a photo or a video of the post. */
        void onBubbleMedia(FeedBubbleCell row, ChatMessageCell cell);
        /** A tap (or a long press) on a link in the post. */
        void onBubbleLink(FeedBubbleCell row, ChatMessageCell cell, CharacterStyle span, boolean longPress);
        /** A tap on the channel's avatar or name. */
        void onBubbleChannel(FeedBubbleCell row, TLRPC.Chat chat, int postId);
        /** The share button next to the bubble. */
        void onBubbleShare(FeedBubbleCell row, MessageObject message);
        /** A link preview's or an Instant View button. */
        void onBubbleWebPage(FeedBubbleCell row, MessageObject message, String url);
        /** [SONETA-REACTIONS] A tap (or a long press) on a reaction under the post; x and y are in the cell. */
        void onBubbleReaction(FeedBubbleCell row, ChatMessageCell cell, TLRPC.ReactionCount reaction, boolean longPress, float x, float y);
        /** [SONETA-REACTIONS] Whether a double tap on the bubble sets the quick reaction, as in a chat. */
        boolean hasBubbleDoubleTap(FeedBubbleCell row, ChatMessageCell cell);
        /** [SONETA-REACTIONS] A double tap on the bubble; x and y are in the cell. */
        void onBubbleDoubleTap(FeedBubbleCell row, ChatMessageCell cell, float x, float y);
    }

    // The bubble copies of the feed's messages: the feed's own are shared with the chats it opens, and a bubble
    // needs the avatar forced on. Kept while the feed holds the originals.
    private static final Map<MessageObject, MessageObject> copies = new WeakHashMap<>();

    private final int currentAccount;
    private final Theme.ResourcesProvider resourcesProvider;
    private final BubbleList list;
    private final GridLayoutManagerFixed layoutManager;
    private final Adapter adapter = new Adapter();

    private Host host;
    private MessageObject message;
    private ArrayList<MessageObject> album;
    // The post's bubble messages, newest first, as a chat's adapter holds them (its layout is reversed).
    private final ArrayList<MessageObject> rows = new ArrayList<>();
    private MessageObject.GroupedMessages group;

    public FeedBubbleCell(Context context, int currentAccount, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.currentAccount = currentAccount;
        this.resourcesProvider = resourcesProvider;
        setClipChildren(false);
        setClipToPadding(false);

        list = new BubbleList(context, resourcesProvider);
        layoutManager = new GridLayoutManagerFixed(context, 1000, LinearLayoutManager.VERTICAL, true) {
            @Override
            public boolean shouldLayoutChildFromOpositeSide(View child) {
                return false;
            }

            @Override
            public boolean canScrollVertically() {
                return false; // the feed scrolls, not the post
            }

            @Override
            protected boolean hasSiblingChild(int position) {
                if (group == null || position < 0 || position >= rows.size()) return false;
                MessageObject.GroupedMessagePosition pos = group.getPosition(rows.get(position));
                if (pos == null || pos.minX == pos.maxX || pos.minY != pos.maxY || pos.minY == 0) return false;
                for (int a = 0; a < group.posArray.size(); a++) {
                    MessageObject.GroupedMessagePosition p = group.posArray.get(a);
                    if (p != pos && p.minY <= pos.minY && p.maxY >= pos.minY) return true;
                }
                return false;
            }
        };
        layoutManager.setSpanSizeLookup(new GridLayoutManagerFixed.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                if (group != null && position >= 0 && position < rows.size()) {
                    MessageObject.GroupedMessagePosition pos = group.getPosition(rows.get(position));
                    if (pos != null) return pos.spanSize;
                }
                return 1000;
            }
        });
        list.setLayoutManager(layoutManager);
        list.setItemAnimator(null);
        list.setNestedScrollingEnabled(false);
        list.setOverScrollMode(OVER_SCROLL_NEVER);
        list.setClipToPadding(false);
        list.setClipChildren(false);
        list.setPadding(0, dp(4), 0, dp(4));
        list.addItemDecoration(new RecyclerView.ItemDecoration() {
            // As a chat's: a part spanning several rows of the album overlaps the parts under it.
            @Override
            public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                outRect.bottom = 0;
                if (!(view instanceof ChatMessageCell)) return;
                ChatMessageCell cell = (ChatMessageCell) view;
                MessageObject.GroupedMessages group = cell.getCurrentMessagesGroup();
                MessageObject.GroupedMessagePosition position = cell.getCurrentPosition();
                if (group == null || position == null || position.siblingHeights == null) return;
                float maxHeight = Math.max(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y) * 0.5f;
                int h = cell.getExtraInsetHeight();
                for (int a = 0; a < position.siblingHeights.length; a++) {
                    h += (int) Math.ceil(maxHeight * position.siblingHeights[a]);
                }
                h += (position.maxY - position.minY) * Math.round(7 * AndroidUtilities.density);
                for (int a = 0; a < group.posArray.size(); a++) {
                    MessageObject.GroupedMessagePosition pos = group.posArray.get(a);
                    if (pos.minY != position.minY || pos.minX == position.minX && pos.maxX == position.maxX && pos.minY == position.minY && pos.maxY == position.maxY) {
                        continue;
                    }
                    if (pos.minY == position.minY) {
                        h -= (int) Math.ceil(maxHeight * pos.ph) - dp(4);
                        break;
                    }
                }
                outRect.bottom = -h;
            }
        });
        list.setAdapter(adapter);
        list.setOnItemClickListener(new RecyclerListView.OnItemClickListenerExtended() {
            @Override
            public void onItemClick(View view, int position, float x, float y) {
                if (host != null && message != null) host.onBubbleOpen(FeedBubbleCell.this, message);
            }

            // [SONETA-REACTIONS] A double tap reacts, as in a chat; a single tap then waits for the second one.
            @Override
            public boolean hasDoubleTap(View view, int position) {
                return host != null && view instanceof ChatMessageCell && host.hasBubbleDoubleTap(FeedBubbleCell.this, (ChatMessageCell) view);
            }

            @Override
            public void onDoubleTap(View view, int position, float x, float y) {
                if (host != null && view instanceof ChatMessageCell) host.onBubbleDoubleTap(FeedBubbleCell.this, (ChatMessageCell) view, x, y);
            }
        });
        list.setOnItemLongClickListener((view, position) -> {
            if (host == null || message == null || !(view instanceof ChatMessageCell)) return false;
            host.onBubbleLongPress(this, (ChatMessageCell) view, message);
            return true;
        });
        addView(list, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    public void setHost(Host host) {
        this.host = host;
    }

    // [SONETA-POST-MENU] Where the last touch went down, in the row: a long press opens the post's menu there.
    private float touchX, touchY;

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchX = ev.getX();
            touchY = ev.getY();
        }
        return super.dispatchTouchEvent(ev);
    }

    public float getTouchX() {
        return touchX;
    }

    public float getTouchY() {
        return touchY;
    }

    public MessageObject getMessage() {
        return message;
    }

    /** The post's messages as the feed lists them: an album's parts by id, or the message alone. */
    public ArrayList<MessageObject> getPost() {
        if (album != null && !album.isEmpty()) return album;
        ArrayList<MessageObject> single = new ArrayList<>(1);
        if (message != null) single.add(message);
        return single;
    }

    /** The feed's message a bubble shows a copy of. */
    public MessageObject getOriginal(MessageObject bubble) {
        for (MessageObject original : getPost()) {
            if (original.getId() == bubble.getId() && original.getDialogId() == bubble.getDialogId()) return original;
        }
        return message;
    }

    /** The bubble cell showing a message of the post, if it is laid out. */
    public ChatMessageCell findCell(int messageId) {
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child instanceof ChatMessageCell && ((ChatMessageCell) child).getMessageObject() != null && ((ChatMessageCell) child).getMessageObject().getId() == messageId) {
                return (ChatMessageCell) child;
            }
        }
        return null;
    }

    /** [SONETA-REACTIONS] The bubble message that holds the post's reactions: an album's primary part, or the message. */
    public MessageObject getPrimary() {
        if (group != null) return group.findPrimaryMessageObject();
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** [SONETA-REACTIONS] Whether the post shows this message: its reactions are the post's. */
    public boolean shows(long dialogId, int messageId) {
        for (MessageObject row : rows) {
            if (row.getId() == messageId && row.getDialogId() == dialogId) return true;
        }
        return false;
    }

    /** [SONETA-REACTIONS] The cell that draws the post's reactions (an album's bottom left part), if it is laid out. */
    public ChatMessageCell findReactionsCell() {
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (!(child instanceof ChatMessageCell)) continue;
            ChatMessageCell cell = (ChatMessageCell) child;
            MessageObject.GroupedMessagePosition position = cell.getCurrentPosition();
            if (group == null || position != null && (position.flags & MessageObject.POSITION_FLAG_BOTTOM) != 0 && (position.flags & MessageObject.POSITION_FLAG_LEFT) != 0) {
                return cell;
            }
        }
        return null;
    }

    /** [SONETA-REACTIONS] The post's reactions changed (here or on the server): the bubbles lay them out again. */
    @SuppressLint("NotifyDataSetChanged")
    public void updateReactions() {
        for (MessageObject row : rows) {
            row.forceUpdate = true;
            row.reactionsChanged = true;
        }
        adapter.notifyDataSetChanged();
        requestLayout();
    }

    public RecyclerListView getList() {
        return list;
    }

    @SuppressLint("NotifyDataSetChanged")
    public void setMessage(MessageObject message, ArrayList<MessageObject> album) {
        this.message = message;
        this.album = album;
        rows.clear();
        group = null;
        ArrayList<MessageObject> post = getPost();
        if (post.size() > 1) {
            group = new MessageObject.GroupedMessages();
            group.groupId = message.getGroupId();
            for (MessageObject original : post) group.messages.add(bubbleCopy(original));
            group.calculate();
            for (int i = group.messages.size() - 1; i >= 0; i--) rows.add(group.messages.get(i));
        } else if (!post.isEmpty()) {
            rows.add(bubbleCopy(post.get(0)));
        }
        adapter.notifyDataSetChanged();
        requestLayout();
    }

    private MessageObject bubbleCopy(MessageObject original) {
        MessageObject copy = copies.get(original);
        if (copy == null || copy.messageOwner != original.messageOwner) {
            copy = new MessageObject(currentAccount, original.messageOwner, false, true);
            copy.forceAvatar = true; // the channel's avatar and name on every post, as in the public posts search
            copy.generateLayout(null);
            copies.put(original, copy);
        }
        return copy;
    }

    private class BubbleList extends RecyclerListView {
        BubbleList(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context, resourcesProvider);
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            View root = getRootView();
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child instanceof ChatMessageCell) {
                    ((ChatMessageCell) child).setParentViewSize(root.getMeasuredWidth(), root.getMeasuredHeight());
                }
            }
            drawGroupBackground(canvas);
            super.dispatchDraw(canvas);
            drawGroupElements(canvas);
            drawAvatar(canvas);
        }

        // An album's time, name, caption, comments and reactions span its parts: the list draws them over all the
        // parts, after them, as a chat's list does (ChatActivity.drawChildElement).
        private void drawGroupElements(Canvas canvas) {
            if (group == null) return;
            for (int type = 0; type < 4; type++) {
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i);
                    if (!(child instanceof ChatMessageCell)) continue;
                    ChatMessageCell cell = (ChatMessageCell) child;
                    MessageObject.GroupedMessagePosition position = cell.getCurrentPosition();
                    if (cell.getCurrentMessagesGroup() != group || position == null) continue;
                    boolean left = (position.flags & MessageObject.POSITION_FLAG_LEFT) != 0;
                    boolean draw;
                    if (type == 0) draw = position.last;
                    else if (type == 1) draw = position.minX == 0 && position.minY == 0 && cell.hasNameLayout();
                    else if (type == 2) draw = (position.flags & cell.captionFlag()) != 0;
                    else draw = (position.flags & MessageObject.POSITION_FLAG_BOTTOM) != 0 && left;
                    if (!draw) continue;
                    float alpha = cell.shouldDrawAlphaLayer() ? cell.getAlpha() : 1f;
                    canvas.save();
                    canvas.translate(cell.getX(), cell.getY() + cell.getPaddingTop());
                    if (type == 0) cell.drawTime(canvas, alpha, true);
                    else if (type == 1) cell.drawNamesLayout(canvas, alpha);
                    else if (type == 2) cell.drawCaptionLayout(canvas, !left, alpha);
                    else {
                        cell.drawCommentLayout(canvas, alpha);
                        cell.drawReactionsLayout(canvas, alpha, null);
                    }
                    canvas.restore();
                }
            }
        }

        private void drawGroupBackground(Canvas canvas) {
            if (group == null) return;
            ChatMessageCell anyCell = null;
            int left = 0, top = 0, right = 0, bottom = 0;
            boolean pinnedTop = false, pinnedBottom = false;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (!(child instanceof ChatMessageCell)) continue;
                ChatMessageCell cell = (ChatMessageCell) child;
                if (cell.getCurrentMessagesGroup() != group || cell.getCurrentPosition() == null) continue;
                int l = cell.getLeft() + cell.getBackgroundDrawableLeft();
                int r = cell.getLeft() + cell.getBackgroundDrawableRight();
                int t = cell.getTop() + cell.getPaddingTop() + cell.getBackgroundDrawableTop();
                int b = cell.getTop() + cell.getPaddingTop() + cell.getBackgroundDrawableBottom();
                if ((cell.getCurrentPosition().flags & MessageObject.POSITION_FLAG_TOP) == 0) t -= dp(10);
                if ((cell.getCurrentPosition().flags & MessageObject.POSITION_FLAG_BOTTOM) == 0) b += dp(10);
                if (anyCell == null) {
                    anyCell = cell;
                    left = l; top = t; right = r; bottom = b;
                } else {
                    left = Math.min(left, l); top = Math.min(top, t);
                    right = Math.max(right, r); bottom = Math.max(bottom, b);
                }
                pinnedTop = cell.isPinnedTop();
                pinnedBottom = cell.isPinnedBottom();
            }
            if (anyCell == null) return;
            anyCell.drawBackground(canvas, left, top, right, bottom, pinnedTop, pinnedBottom, false, 0);
            group.transitionParams.drawCaptionLayout = group.hasCaption;
        }

        // The channel's avatar at the bottom of the post, as a chat's list draws it.
        private void drawAvatar(Canvas canvas) {
            ChatMessageCell avatarCell = null;
            int postTop = Integer.MAX_VALUE, postBottom = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (!(child instanceof ChatMessageCell)) continue;
                ChatMessageCell cell = (ChatMessageCell) child;
                postTop = Math.min(postTop, cell.getTop());
                int bottom = cell.getTop() + cell.getLayoutHeight();
                if (cell.getAvatarImage() != null && bottom >= postBottom) {
                    postBottom = bottom;
                    avatarCell = cell;
                }
            }
            if (avatarCell == null) return;
            ImageReceiver avatar = avatarCell.getAvatarImage();
            int y = Math.max(postTop + dp(4), postBottom - dp(44));
            avatar.setImageY(y);
            avatar.setVisible(true, false);
            avatar.setAlpha(1f);
            canvas.save();
            canvas.translate(avatarCell.getX(), 0);
            avatar.draw(canvas);
            canvas.restore();
        }
    }

    private class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ChatMessageCell cell = new ChatMessageCell(parent.getContext(), currentAccount, false, null, resourcesProvider) {
                @Override
                public void invalidate() {
                    super.invalidate();
                    list.invalidate();
                }
            };
            cell.isChat = true;
            cell.setClipChildren(false);
            cell.setClipToPadding(false);
            cell.setDelegate(new Delegate());
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ChatMessageCell cell = (ChatMessageCell) holder.itemView;
            MessageObject bubble = rows.get(position);
            View root = getRootView();
            cell.setParentViewSize(root.getMeasuredWidth(), root.getMeasuredHeight());
            boolean grouped = group != null;
            cell.setMessageObject(bubble, grouped ? group : null, grouped, grouped, false);
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }
    }

    private class Delegate implements ChatMessageCell.ChatMessageCellDelegate {
        @Override
        public boolean canPerformActions() {
            return true;
        }

        @Override
        public boolean canPerformReply() {
            return false;
        }

        @Override
        public void didPressImage(ChatMessageCell cell, float x, float y, boolean fullPreview) {
            if (host != null) host.onBubbleMedia(FeedBubbleCell.this, cell);
        }

        @Override
        public void didPressUrl(ChatMessageCell cell, CharacterStyle url, boolean longPress) {
            if (host != null && url != null) host.onBubbleLink(FeedBubbleCell.this, cell, url, longPress);
        }

        @Override
        public void didPressChannelAvatar(ChatMessageCell cell, TLRPC.Chat chat, int postId, float touchX, float touchY, boolean asForward) {
            if (host != null && chat != null) host.onBubbleChannel(FeedBubbleCell.this, chat, asForward ? postId : 0);
        }

        @Override
        public void didPressSideButton(ChatMessageCell cell) {
            if (host != null && message != null) host.onBubbleShare(FeedBubbleCell.this, message);
        }

        @Override
        public void didPressCommentButton(ChatMessageCell cell) {
            if (host != null && message != null) host.onBubbleOpen(FeedBubbleCell.this, message);
        }

        @Override
        public void didLongPress(ChatMessageCell cell, float x, float y) {
            if (host != null && message != null) host.onBubbleLongPress(FeedBubbleCell.this, cell, message);
        }

        @Override
        public void didPressWebPage(ChatMessageCell cell, TLRPC.WebPage webpage, String url, boolean safe) {
            if (host != null && url != null) host.onBubbleWebPage(FeedBubbleCell.this, cell.getMessageObject(), url);
        }

        @Override
        public void didPressInstantButton(ChatMessageCell cell, int type) {
            MessageObject bubble = cell.getMessageObject();
            if (host == null || bubble == null || bubble.messageOwner == null || !(bubble.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage)) return;
            TLRPC.WebPage webpage = bubble.messageOwner.media.webpage;
            if (webpage != null && webpage.url != null) host.onBubbleWebPage(FeedBubbleCell.this, bubble, webpage.url);
        }

        @Override
        public void didPressReaction(ChatMessageCell cell, TLRPC.ReactionCount reaction, boolean longpress, float x, float y) {
            if (host != null && reaction != null) host.onBubbleReaction(FeedBubbleCell.this, cell, reaction, longpress, x, y);
        }

        @Override
        public boolean needPlayMessage(ChatMessageCell cell, MessageObject messageObject, boolean muted) {
            if (messageObject.isVoice() || messageObject.isRoundVideo()) {
                boolean result = MediaController.getInstance().playMessage(messageObject, muted);
                MediaController.getInstance().setVoiceMessagesPlaylist(null, false);
                return result;
            } else if (messageObject.isMusic()) {
                ArrayList<MessageObject> playlist = new ArrayList<>();
                for (MessageObject row : rows) if (row.isMusic()) playlist.add(row);
                return MediaController.getInstance().setPlaylist(playlist, messageObject, 0);
            }
            return false;
        }
    }

    public static class Factory extends UItem.UItemFactory<FeedBubbleCell> {
        static { setup(new Factory()); }

        @Override
        public FeedBubbleCell createView(Context context, RecyclerListView listView, int currentAccount, int classGuid, Theme.ResourcesProvider resourcesProvider) {
            return new FeedBubbleCell(context, currentAccount, resourcesProvider);
        }

        @Override
        public void bindView(View view, UItem item, boolean divider, UniversalAdapter adapter, UniversalRecyclerView listView) {
            FeedBubbleCell cell = (FeedBubbleCell) view;
            cell.setHost(listView instanceof Host ? (Host) listView : null);
            //noinspection unchecked
            cell.setMessage((MessageObject) item.object, (ArrayList<MessageObject>) item.object2);
        }

        public static UItem of(MessageObject message, ArrayList<MessageObject> album) {
            UItem item = UItem.ofFactory(Factory.class);
            item.object = message;
            item.object2 = album == null ? null : new ArrayList<>(album);
            item.id = message.getId();
            item.longValue = message.getDialogId();
            return item;
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            return a.id == b.id && a.longValue == b.longValue;
        }

        @Override
        public boolean contentsEquals(UItem a, UItem b) {
            return a.object == b.object && java.util.Objects.equals(a.object2, b.object2);
        }
    }
}
