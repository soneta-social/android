package org.telegram.messenger.extended;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.FlickerLoadingView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;
import java.util.HashSet;

import app.soneta.extended.R;

/** All the deleted messages kept for the account, deleted last first, with a search by text. */
public class DeletedMessagesActivity extends UniversalFragment {

    // The list shows this many messages at most; the search finds older ones.
    private static final int LIMIT = 500;
    private static final long SEARCH_DELAY_MS = 300;

    private final ArrayList<MessageObject> messages = new ArrayList<>();
    private boolean loading = true;
    private String query;
    // Only the last load's result is shown.
    private int loadId;

    private final Runnable search = () -> load(query);

    @Override
    protected boolean useSimpleActionBar() {
        return false;
    }

    @Override
    public View createView(Context context) {
        super.createView(context);
        final ActionBarMenuItem searchItem = actionBar.createMenu().addItem(0, org.telegram.messenger.R.drawable.outline_header_search, getResourceProvider());
        searchItem.setIsSearchField(true).setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
            @Override
            public void onSearchCollapse() {
                setQuery(null);
            }

            @Override
            public void onTextChanged(EditText editText) {
                setQuery(editText.getText().toString());
            }
        });
        searchItem.setSearchFieldHint(getString(org.telegram.messenger.R.string.Search));
        load(null);
        return fragmentView;
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        AndroidUtilities.cancelRunOnUIThread(search);
    }

    private void setQuery(String text) {
        final String newQuery = TextUtils.isEmpty(text) ? null : text.trim();
        if (TextUtils.equals(query, newQuery)) {
            return;
        }
        query = newQuery;
        AndroidUtilities.cancelRunOnUIThread(search);
        AndroidUtilities.runOnUIThread(search, SEARCH_DELAY_MS);
    }

    private void load(String query) {
        final int id = ++loadId;
        loading = true;
        if (listView != null) {
            listView.adapter.update(true);
        }
        final MessagesStorage storage = getMessagesStorage();
        // The storage queue, because it also loads the users and chats the messages need.
        storage.getStorageQueue().postRunnable(() -> {
            final ArrayList<TLRPC.Message> found = MessageHistory.getInstance().getDeleted(currentAccount, query, LIMIT);
            final HashSet<Long> userIds = new HashSet<>();
            final HashSet<Long> chatIds = new HashSet<>();
            for (TLRPC.Message message : found) {
                addPeer(message.dialog_id, userIds, chatIds);
                addPeer(MessageObject.getFromChatId(message), userIds, chatIds);
            }
            final ArrayList<TLRPC.User> users = userIds.isEmpty() ? new ArrayList<>() : storage.getUsers(new ArrayList<>(userIds));
            final ArrayList<TLRPC.Chat> chats = chatIds.isEmpty() ? new ArrayList<>() : storage.getChats(new ArrayList<>(chatIds));
            AndroidUtilities.runOnUIThread(() -> {
                if (id != loadId || isFinishing()) {
                    return;
                }
                getMessagesController().putUsers(users, true);
                getMessagesController().putChats(chats, true);
                messages.clear();
                for (TLRPC.Message message : found) {
                    final MessageObject object = new MessageObject(currentAccount, message, false, true);
                    if (query != null) {
                        object.setQuery(query);
                    }
                    messages.add(object);
                }
                loading = false;
                if (listView != null) {
                    listView.adapter.update(true);
                }
            });
        });
    }

    private static void addPeer(long peerId, HashSet<Long> userIds, HashSet<Long> chatIds) {
        if (DialogObject.isUserDialog(peerId)) {
            userIds.add(peerId);
        } else if (DialogObject.isChatDialog(peerId)) {
            chatIds.add(-peerId);
        }
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.SonetaDeletedMessages);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (loading && messages.isEmpty()) {
            items.add(UItem.asFlicker(FlickerLoadingView.DIALOG_CELL_TYPE));
            items.add(UItem.asFlicker(FlickerLoadingView.DIALOG_CELL_TYPE));
            items.add(UItem.asFlicker(FlickerLoadingView.DIALOG_CELL_TYPE));
            return;
        }
        for (MessageObject message : messages) {
            items.add(UItem.asSearchMessage(message));
        }
        if (messages.isEmpty()) {
            items.add(UItem.asShadow(getString(query == null ? R.string.SonetaDeletedMessagesEmpty : R.string.SonetaDeletedMessagesNotFound)));
        } else if (messages.size() >= LIMIT) {
            items.add(UItem.asShadow(getString(R.string.SonetaDeletedMessagesLimit)));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (!(item.object instanceof MessageObject)) {
            return;
        }
        final MessageObject message = (MessageObject) item.object;
        final long dialogId = message.getDialogId();
        final Bundle args = new Bundle();
        if (DialogObject.isEncryptedDialog(dialogId)) {
            args.putInt("enc_id", DialogObject.getEncryptedChatId(dialogId));
        } else if (DialogObject.isUserDialog(dialogId)) {
            args.putLong("user_id", dialogId);
        } else {
            args.putLong("chat_id", -dialogId);
        }
        args.putInt("message_id", message.getId());
        presentFragment(new ChatActivity(args));
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
