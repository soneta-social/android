package org.telegram.messenger.extended;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.DialogObject;
import org.telegram.tgnet.TLObject;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

import app.soneta.extended.R;

/** The chats where the user turned ghost mode off; tapping one turns it back on there. */
public class GhostExceptionsActivity extends UniversalFragment {

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);
        fragmentView = super.createView(context);
        listView.setSections();
        listView.setSectionsDrawBackground(true);
        return fragmentView;
    }

    @Override
    protected RecyclerListView getListViewForSimpleGlass() {
        return listView;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.SonetaGhostExceptions);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        boolean any = false;
        for (long dialogId : GhostMode.getExceptions(currentAccount)) {
            final TLObject peer = DialogObject.isUserDialog(dialogId)
                ? getMessagesController().getUser(dialogId)
                : getMessagesController().getChat(-dialogId);
            if (peer != null) {
                final UItem item = UItem.asProfileCell(peer);
                item.dialogId = dialogId;
                items.add(item);
                any = true;
            }
        }
        items.add(UItem.asShadow(getString(any ? R.string.SonetaGhostExceptionsInfo : R.string.SonetaGhostExceptionsEmpty)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.object == null) {
            return;
        }
        GhostMode.toggleException(currentAccount, item.dialogId);
        listView.adapter.update(true);
        BulletinFactory.of(this).createSimpleBulletin(org.telegram.messenger.R.raw.chats_infotip, getString(R.string.SonetaGhostExceptionRemoved)).show();
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
