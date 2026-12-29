package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.*;
import static org.telegram.ui.ClipsActivity.label;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.*;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.VideoPlayer;

import java.io.File;
import java.io.UnsupportedEncodingException;

final class ClipPageView extends FrameLayout implements VideoPlayer.VideoPlayerDelegate {
    private final ClipsActivity owner;
    private final TextureView texture;
    private final ProgressBar loading;
    private final TextView channel, caption, join, likes, replies, retry;
    private final ImageView heart, play, comments;
    private VideoPlayer player;
    private int reference = -1;
    private long resumeAt;
    MessageObject message;

    ClipPageView(Context context, ClipsActivity owner) {
        super(context);
        this.owner = owner;
        setLayoutParams(new RecyclerView.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        texture = new TextureView(context);
        addView(texture, createFrame(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER));
        loading = new ProgressBar(context);
        addView(loading, createFrame(44, 44, Gravity.CENTER));
        play = new ImageView(context);
        play.setImageResource(R.drawable.pip_play_large);
        addView(play, createFrame(64, 64, Gravity.CENTER));
        retry = label(context, getString(R.string.Retry), 17);
        retry.setOnClickListener(v -> start());
        addView(retry, createFrame(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER));
        setOnClickListener(v -> {
            if (player == null) return;
            if (player.getPlayWhenReady()) player.pause();
            else player.play();
        });

        LinearLayout footer = new LinearLayout(context);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0, 0xcc000000}));
        footer.setPadding(dp(6), dp(42), dp(68), dp(92) + AndroidUtilities.navigationBarHeight);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        channel = label(context, "", 16);
        channel.setTypeface(Typeface.DEFAULT_BOLD);
        channel.setGravity(Gravity.START);
        channel.setMaxLines(2);
        channel.setEllipsize(TextUtils.TruncateAt.END);
        channel.setOnClickListener(v -> owner.open(message, false));
        row.addView(channel, createLinear(0, WRAP_CONTENT, 1f));
        join = label(context, getString(R.string.ChannelJoinNoCaps), 14);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(20));
        background.setColor(0x44000000);
        background.setStroke(dp(1), Color.WHITE);
        join.setBackground(background);
        row.addView(join);
        footer.addView(row);
        caption = label(context, "", 15);
        caption.setGravity(Gravity.START);
        caption.setPadding(dp(12), 0, dp(8), dp(8));
        caption.setEllipsize(TextUtils.TruncateAt.END);
        caption.setOnClickListener(v -> {
            if (caption.getMaxLines() == 2 && caption.getLayout() != null && caption.getLineCount() > 0 &&
                    caption.getLayout().getEllipsisCount(caption.getLineCount() - 1) > 0) caption.setMaxLines(8);
            else owner.open(message, true);
        });
        footer.addView(caption);
        addView(footer, createFrame(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM));
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setGravity(Gravity.CENTER);
        heart = button(actions, R.drawable.media_like, getString(R.string.AccDescrLike), v -> {
            owner.like(message);
            reactions();
        });
        likes = count(actions);
        comments = button(actions, R.drawable.msg_viewreplies, "", v -> owner.comments(message));
        replies = count(actions);
        button(actions, R.drawable.media_share, getString(R.string.ShareFile), v -> owner.share(message));
        button(actions, R.drawable.media_more, getString(R.string.AccDescrMoreOptions), v -> owner.menu(message));
        FrameLayout.LayoutParams params = createFrame(64, WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
        params.bottomMargin = dp(98) + AndroidUtilities.navigationBarHeight;
        addView(actions, params);
    }

    private ImageView button(LinearLayout parent, int icon, String description, View.OnClickListener click) {
        ImageView button = new ImageView(getContext());
        button.setImageResource(icon);
        button.setColorFilter(Color.WHITE);
        button.setContentDescription(description);
        button.setOnClickListener(click);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setPadding(dp(11), dp(11), dp(11), dp(11));
        parent.addView(button, createLinear(50, 50));
        return button;
    }

    private TextView count(LinearLayout parent) {
        TextView count = label(getContext(), "", 13);
        count.setPadding(0, 0, 0, dp(4));
        parent.addView(count);
        return count;
    }

    void bind(MessageObject item) {
        if (message != item) resumeAt = 0;
        message = item;
        texture.setAlpha(0);
        texture.setLayoutParams(createFrame(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER));
        loading.setVisibility(VISIBLE);
        play.setVisibility(GONE);
        retry.setVisibility(GONE);
        TLRPC.Chat chat = MessagesController.getInstance(item.currentAccount).getChat(-item.getDialogId());
        channel.setText(chat.title + (chat.participants_count > 0 ? "\n" +
                LocaleController.formatPluralString("Subscribers", chat.participants_count) : ""));
        join.setVisibility(ChatObject.isNotInChat(chat) ? VISIBLE : GONE);
        join.setOnClickListener(v -> owner.join(chat, () -> {
            if (message == item) join.setVisibility(GONE);
        }));
        caption.setText(item.messageOwner.message);
        caption.setMaxLines(2);
        caption.setVisibility(TextUtils.isEmpty(caption.getText()) ? GONE : VISIBLE);
        boolean discussion = item.messageOwner.replies != null && item.messageOwner.replies.comments;
        comments.setVisibility(discussion ? VISIBLE : GONE);
        replies.setVisibility(discussion ? VISIBLE : GONE);
        comments.setContentDescription(LocaleController.formatPluralString("Comments", item.getRepliesCount()));
        replies.setText(LocaleController.formatShortNumber(item.getRepliesCount(), null));
        reactions();
    }

    private void reactions() {
        boolean chosen = false;
        int count = 0;
        if (message.messageOwner.reactions != null) {
            for (TLRPC.ReactionCount reaction : message.messageOwner.reactions.results) {
                if (reaction.reaction instanceof TLRPC.TL_reactionEmoji && "❤".equals(((TLRPC.TL_reactionEmoji) reaction.reaction).emoticon)) {
                    chosen = reaction.chosen;
                    count = reaction.count;
                }
            }
        }
        heart.setImageResource(chosen ? R.drawable.media_like_active : R.drawable.media_like);
        heart.setColorFilter(chosen ? 0xffff3659 : Color.WHITE);
        likes.setText(LocaleController.formatShortNumber(count, null));
    }

    void start() {
        if (player == null) prepare();
        if (player != null) {
            play.setVisibility(GONE);
            player.play();
        }
    }

    void prepare() {
        if (player != null) return;
        retry.setVisibility(GONE);
        loading.setVisibility(VISIBLE);
        FileLoader files = FileLoader.getInstance(message.currentAccount);
        File file = files.getPathToMessage(message.messageOwner);
        Uri uri;
        try {
            if (file.isFile() && file.length() > 0) uri = Uri.fromFile(file);
            else {
                reference = files.getFileReference(message);
                uri = VideoPlayer.VideoUri.getUri(message.currentAccount, message.getDocument(), reference);
            }
        } catch (UnsupportedEncodingException e) {
            onError(null, e);
            return;
        }
        player = new VideoPlayer();
        player.setDelegate(this);
        player.handleAudioFocus(true);
        player.setTextureView(texture);
        player.setLooping(true);
        player.preparePlayer(uri, "other");
        if (player != null && resumeAt > 0) player.seekTo(resumeAt);
    }

    void stop() {
        if (player != null) {
            resumeAt = player.getCurrentPosition();
            player.releasePlayer(false);
            player = null;
        }
        if (reference >= 0) FileLoader.getInstance(message.currentAccount).releaseFileReference(reference);
        reference = -1;
        play.setVisibility(GONE);
    }

    void floatVideo(MainTabsActivity main) {
        if (player == null) return;
        owner.floating = new ClipFloatingPlayer(main, message, player, reference);
        resumeAt = player.getCurrentPosition();
        player = null;
        reference = -1;
        main.showClipsOrChats(false);
    }

    @Override public void onStateChanged(boolean ready, int state) {
        play.setVisibility(ready || loading.getVisibility() == VISIBLE ? GONE : VISIBLE);
    }
    @Override public void onError(VideoPlayer source, Exception error) {
        if (source != player) return;
        stop();
        loading.setVisibility(GONE);
        retry.setVisibility(VISIBLE);
    }
    @Override public void onRenderedFirstFrame() {
        texture.setAlpha(1);
        loading.setVisibility(GONE);
    }
    @Override public void onVideoSizeChanged(int w, int h, int rotation, float ratio) {
        if (w <= 0 || h <= 0) return;
        float aspect = w * ratio / h;
        if (rotation == 90 || rotation == 270) aspect = 1 / aspect;
        int width = Math.min(getWidth(), Math.round(getHeight() * aspect));
        texture.setLayoutParams(new FrameLayout.LayoutParams(width, Math.round(width / aspect), Gravity.CENTER));
    }
}
