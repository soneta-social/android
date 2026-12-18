package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.PhotoViewer;

import java.util.ArrayList;
import java.util.Collections;

final class SavedRoundVideos extends FrameLayout implements NotificationCenter.NotificationCenterDelegate {
    interface Sender {
        void send(View view, MessageObject message);
    }

    private final BaseFragment chat;
    private final Theme.ResourcesProvider colors;
    private final int account;
    private final long self;
    private final ArrayList<MessageObject> videos = new ArrayList<>();
    private final GridView grid;
    private final TextView status;
    private final VideoAdapter adapter = new VideoAdapter();
    private int request, generation, offset;
    private boolean end, failed;

    SavedRoundVideos(BaseFragment chat, Theme.ResourcesProvider colors, Sender sender) {
        super(chat.getParentActivity());
        this.chat = chat;
        this.colors = colors;
        account = chat.getCurrentAccount();
        self = UserConfig.getInstance(account).getClientUserId();
        setBackgroundColor(Theme.getColor(Theme.key_chat_emojiPanelBackground, colors));
        grid = new GridView(getContext());
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(82));
        grid.setPadding(dp(6), dp(6), dp(6), dp(56));
        grid.setClipToPadding(false);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, index, id) -> sender.send(view, videos.get(index)));
        grid.setOnItemLongClickListener((parent, view, index, id) -> {
            showActions(videos.get(index));
            return true;
        });
        addView(grid, LayoutHelper.createFrame(-1, -1));
        status = new TextView(getContext());
        status.setGravity(Gravity.CENTER);
        status.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText, colors));
        status.setPadding(dp(18), dp(12), dp(18), dp(12));
        status.setBackgroundColor(Theme.getColor(Theme.key_chat_emojiPanelBackground, colors));
        status.setOnClickListener(v -> {
            if (failed) {
                failed = false;
                load();
            }
        });
        addView(status, LayoutHelper.createFrame(-1, -2, Gravity.CENTER));
    }

    void scrollToTop() {
        grid.smoothScrollToPosition(0);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter center = NotificationCenter.getInstance(account);
        center.addObserver(this, NotificationCenter.didReceiveNewMessages);
        center.addObserver(this, NotificationCenter.messageReceivedByServer);
        center.addObserver(this, NotificationCenter.messagesDeleted);
        refresh();
    }

    @Override protected void onDetachedFromWindow() {
        NotificationCenter center = NotificationCenter.getInstance(account);
        center.removeObserver(this, NotificationCenter.didReceiveNewMessages);
        center.removeObserver(this, NotificationCenter.messageReceivedByServer);
        center.removeObserver(this, NotificationCenter.messagesDeleted);
        cancel();
        super.onDetachedFromWindow();
    }

    @Override public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.messagesDeleted) {
            if ((Long) args[1] != 0 || (Boolean) args[2]) return;
            ArrayList<?> ids = (ArrayList<?>) args[0];
            int count = videos.size();
            for (int i = count - 1; i >= 0; i--) {
                if (ids.contains(videos.get(i).getId())) videos.remove(i);
            }
            if (count != videos.size()) {
                adapter.notifyDataSetChanged();
                if (videos.isEmpty()) refresh();
            }
        } else if (id == NotificationCenter.messageReceivedByServer) {
            if ((Long) args[3] == self && args[2] instanceof TLRPC.Message
                    && MessageObject.isRoundVideoMessage((TLRPC.Message) args[2])) refresh();
        } else if ((Long) args[0] == self && !(Boolean) args[2]) {
            for (Object item : (ArrayList<?>) args[1]) {
                MessageObject message = (MessageObject) item;
                if (message.isRoundVideo() && message.getId() > 0) {
                    refresh();
                    break;
                }
            }
        }
    }

    private void cancel() {
        generation++;
        if (request != 0) ConnectionsManager.getInstance(account).cancelRequest(request, true);
        request = 0;
    }

    private void refresh() {
        cancel();
        videos.clear();
        adapter.notifyDataSetChanged();
        offset = 0;
        failed = end = false;
        load();
    }

    private void load() {
        if (request != 0 || end || failed || !isAttachedToWindow()) return;
        status.setVisibility(videos.isEmpty() ? VISIBLE : GONE);
        status.setText(getString(R.string.Loading));
        TLRPC.TL_messages_search search = new TLRPC.TL_messages_search();
        search.peer = new TLRPC.TL_inputPeerSelf();
        search.filter = new TLRPC.TL_inputMessagesFilterRoundVideo();
        search.q = "";
        search.limit = 48;
        search.offset_id = offset;
        int token = generation;
        request = ConnectionsManager.getInstance(account).sendRequest(search, (response, error) ->
                AndroidUtilities.runOnUIThread(() -> {
                    if (generation != token) return;
                    request = 0;
                    if (!(response instanceof TLRPC.messages_Messages)) {
                        failed = true;
                        status.setText(getString(R.string.Retry));
                        status.setVisibility(VISIBLE);
                        return;
                    }
                    TLRPC.messages_Messages result = (TLRPC.messages_Messages) response;
                    MessagesController controller = MessagesController.getInstance(account);
                    controller.putUsers(result.users, false);
                    controller.putChats(result.chats, false);
                    int before = videos.size();
                    SavedRoundPage page = new SavedRoundPage(result.messages, offset, search.limit);
                    for (TLRPC.Message raw : page.messages) {
                        videos.add(new MessageObject(account, raw, false, false));
                    }
                    offset = page.nextOffset;
                    end = page.end;
                    adapter.notifyDataSetChanged();
                    status.setVisibility(videos.isEmpty() ? VISIBLE : GONE);
                    status.setText(getString(R.string.SavedRoundsEmpty));
                    if (!end && before == videos.size()) load();
                }));
    }

    private void showActions(MessageObject message) {
        AlertDialog.Builder menu = new AlertDialog.Builder(getContext(), colors);
        menu.setItems(new String[]{getString(R.string.HeaderDoneButtonPreview), getString(R.string.ShowInChat),
                getString(R.string.Delete)}, (dialog, action) -> {
            if (action == 0) {
                PhotoViewer viewer = PhotoViewer.getInstance();
                viewer.setParentActivity(chat);
                // PhotoViewer checks isVideo() to start playback. Keep the original round
                // document and its attributes intact for sending and file reference renewal.
                MessageObject preview = new MessageObject(account, message.messageOwner, false, false) {
                    @Override public boolean isVideo() { return true; }
                };
                viewer.openPhoto(preview, self, 0, 0, new PhotoViewer.EmptyPhotoViewerProvider(), true);
            } else if (action == 1) {
                Bundle args = new Bundle();
                args.putLong("user_id", self);
                args.putInt("message_id", message.getId());
                chat.presentFragment(new ChatActivity(args));
            } else {
                AlertDialog.Builder confirm = new AlertDialog.Builder(getContext(), colors);
                confirm.setMessage(getString(R.string.SavedRoundsDelete));
                confirm.setNegativeButton(getString(R.string.Cancel), null);
                confirm.setPositiveButton(getString(R.string.Delete), (d, which) ->
                        MessagesController.getInstance(account).deleteMessages(
                                new ArrayList<>(Collections.singletonList(message.getId())), null, null, self, 0, false, 0));
                chat.showDialog(confirm.create());
            }
        });
        chat.showDialog(menu.create());
    }

    private final class VideoAdapter extends BaseAdapter {
        @Override public int getCount() { return videos.size(); }
        @Override public MessageObject getItem(int position) { return videos.get(position); }
        @Override public long getItemId(int position) { return getItem(position).getId(); }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            VideoCell cell = recycled == null ? new VideoCell() : (VideoCell) recycled;
            MessageObject message = getItem(position);
            TLRPC.Document doc = message.getDocument();
            TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(doc.thumbs, 180);
            cell.image.setImage(ImageLocation.getForDocument(thumb, doc), "90_90",
                    Theme.createCircleDrawable(dp(82), Theme.getColor(Theme.key_chat_emojiPanelIcon, colors)), message);
            cell.duration.setText(AndroidUtilities.formatShortDuration((int) message.getDuration()));
            cell.setContentDescription(getString(R.string.AttachRound) + ", " + cell.duration.getText());
            if (!end && position >= videos.size() - 8) post(SavedRoundVideos.this::load);
            return cell;
        }
    }

    private final class VideoCell extends FrameLayout {
        final BackupImageView image;
        final TextView duration;

        VideoCell() {
            super(SavedRoundVideos.this.getContext());
            image = new BackupImageView(getContext());
            image.setRoundRadius(dp(200));
            addView(image, LayoutHelper.createFrame(-1, -1, Gravity.CENTER, 4, 4, 4, 4));
            duration = new TextView(getContext());
            duration.setTextSize(11);
            duration.setTextColor(Color.WHITE);
            duration.setPadding(dp(5), 0, dp(5), 0);
            duration.setBackground(Theme.createRoundRectDrawable(dp(8), 0x99000000));
            addView(duration, LayoutHelper.createFrame(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 0, 0, 7));
        }

        @Override protected void onMeasure(int width, int height) {
            super.onMeasure(width, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(width), MeasureSpec.EXACTLY));
        }
    }
}
