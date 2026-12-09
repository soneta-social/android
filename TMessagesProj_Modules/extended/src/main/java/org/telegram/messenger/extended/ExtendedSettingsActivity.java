package org.telegram.messenger.extended;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

import app.soneta.extended.R;

/** Settings of the standalone APK's extended features. */
public class ExtendedSettingsActivity extends UniversalFragment {

    private static final int ID_GHOST_MODE = 1;
    private static final int ID_GHOST_READ_RECEIPTS = 2;
    private static final int ID_GHOST_STORY_VIEWS = 3;
    private static final int ID_GHOST_ONLINE = 4;
    private static final int ID_GHOST_TYPING = 5;
    private static final int ID_KEEP_DELETED = 6;
    private static final int ID_KEEP_EDITS = 7;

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
        return getString(R.string.SonetaExtended);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(UItem.asHeader(getString(R.string.SonetaGhostMode)));
        items.add(UItem.asCheck(ID_GHOST_MODE, getString(R.string.SonetaGhostModeEnable)).setChecked(ExtendedSettings.ghostMode.get()));
        items.add(UItem.asShadow(getString(R.string.SonetaGhostModeInfo)));

        final boolean enabled = ExtendedSettings.ghostMode.get();
        items.add(UItem.asHeader(getString(R.string.SonetaGhostModeHide)));
        items.add(UItem.asCheck(ID_GHOST_READ_RECEIPTS, getString(R.string.SonetaGhostReadReceipts)).setChecked(ExtendedSettings.ghostHideReadReceipts.get()).setEnabled(enabled));
        items.add(UItem.asCheck(ID_GHOST_STORY_VIEWS, getString(R.string.SonetaGhostStoryViews)).setChecked(ExtendedSettings.ghostHideStoryViews.get()).setEnabled(enabled));
        items.add(UItem.asCheck(ID_GHOST_ONLINE, getString(R.string.SonetaGhostOnline)).setChecked(ExtendedSettings.ghostHideOnline.get()).setEnabled(enabled));
        items.add(UItem.asCheck(ID_GHOST_TYPING, getString(R.string.SonetaGhostTyping)).setChecked(ExtendedSettings.ghostHideTyping.get()).setEnabled(enabled));
        items.add(UItem.asShadow(getString(R.string.SonetaGhostModeHideInfo)));

        items.add(UItem.asHeader(getString(R.string.SonetaMessageHistory)));
        items.add(UItem.asCheck(ID_KEEP_DELETED, getString(R.string.SonetaKeepDeleted)).setChecked(ExtendedSettings.keepDeletedMessages.get()));
        items.add(UItem.asCheck(ID_KEEP_EDITS, getString(R.string.SonetaKeepEdits)).setChecked(ExtendedSettings.keepEditHistory.get()));
        items.add(UItem.asShadow(getString(R.string.SonetaMessageHistoryInfo)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        switch (item.id) {
            case ID_GHOST_MODE:
                ExtendedSettings.ghostMode.toggle();
                break;
            case ID_GHOST_READ_RECEIPTS:
                ExtendedSettings.ghostHideReadReceipts.toggle();
                break;
            case ID_GHOST_STORY_VIEWS:
                ExtendedSettings.ghostHideStoryViews.toggle();
                break;
            case ID_GHOST_ONLINE:
                ExtendedSettings.ghostHideOnline.toggle();
                break;
            case ID_GHOST_TYPING:
                ExtendedSettings.ghostHideTyping.toggle();
                break;
            case ID_KEEP_DELETED:
                ExtendedSettings.keepDeletedMessages.toggle();
                break;
            case ID_KEEP_EDITS:
                ExtendedSettings.keepEditHistory.toggle();
                break;
            default:
                return;
        }
        listView.adapter.update(true);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
