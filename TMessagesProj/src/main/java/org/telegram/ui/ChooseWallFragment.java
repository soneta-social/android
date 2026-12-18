package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

/** Picks the public group the wall shows: one the user already owns, or a new one. */
class ChooseWallFragment extends UniversalFragment {
    private static final int BUTTON_CREATE = 1;

    private final UserInfoActivity.AdminedChannelsFetcher groups;
    private final Utilities.Callback<TLRPC.Chat> onPick;
    private final Runnable onCreate;

    ChooseWallFragment(UserInfoActivity.AdminedChannelsFetcher groups, Utilities.Callback<TLRPC.Chat> onPick, Runnable onCreate) {
        this.groups = groups;
        this.onPick = onPick;
        this.onCreate = onCreate;
        groups.subscribe(() -> {
            if (listView != null) listView.adapter.update(true);
        });
        groups.fetch();
    }

    /** The profile verifies that its owner created the group: only such groups can be a wall. */
    static boolean canBeWall(TLRPC.Chat chat) {
        return chat != null && chat.megagroup && chat.creator && ChatObject.isPublic(chat) && !chat.forum &&
                !ChatObject.isMonoForum(chat) && !ChatObject.isKickedFromChat(chat) && chat.restriction_reason.isEmpty();
    }

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        return fragmentView;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.WallSetupAdd);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(getString(R.string.WallSetupChoose)));
        int count = 0;
        for (TLRPC.Chat chat : groups.chats) {
            if (!canBeWall(chat)) continue;
            items.add(UItem.asFilterChat(true, -chat.id));
            count++;
        }
        if (groups.loaded && count == 0) {
            items.add(UItem.asShadow(getString(R.string.WallSetupNoGroups)));
        } else if (!groups.loaded) {
            items.add(UItem.asShadow(getString(R.string.Loading)));
        } else {
            items.add(UItem.asShadow(getString(R.string.WallSetupChooseInfo)));
        }
        items.add(UItem.asButton(BUTTON_CREATE, R.drawable.msg_groups_create, getString(R.string.WallSetupCreateNew)).accent());
        items.add(UItem.asShadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == BUTTON_CREATE) {
            finishFragment();
            onCreate.run();
        } else if ((item.viewType == UniversalAdapter.VIEW_TYPE_FILTER_CHAT ||
                item.viewType == UniversalAdapter.VIEW_TYPE_FILTER_CHAT_CHECK) && item.dialogId != 0) {
            TLRPC.Chat chat = getMessagesController().getChat(-item.dialogId);
            if (!canBeWall(chat)) return;
            finishFragment();
            onPick.run(chat);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Nullable
    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }
}
