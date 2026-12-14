package org.telegram.messenger.updater;

import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

import app.soneta.updater.R;

/** Settings → Updates in both standalone APKs: automatic checks, and a check on demand. */
public class UpdateSettingsActivity extends UniversalFragment {

    private static final int ID_AUTO_CHECK = 1;
    private static final int ID_CHECK = 2;

    private boolean checking;

    /** Settings' entry: the version on offer if there is one, else the installed version. */
    public static CharSequence getSubtitle() {
        final SonetaRelease release = SonetaUpdater.getInstance().getRelease();
        return release != null
            ? formatString(R.string.SonetaUpdateAvailable, release.version)
            : formatString(R.string.SonetaCurrentVersion, SonetaUpdater.currentVersionName());
    }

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
        return getString(R.string.SonetaUpdates);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        final SonetaRelease release = SonetaUpdater.getInstance().getRelease();
        items.add(UItem.asCheck(ID_AUTO_CHECK, getString(R.string.SonetaAutoUpdateCheck)).setChecked(SonetaUpdater.isAutoCheckEnabled()));
        if (release != null) {
            items.add(UItem.asButton(ID_CHECK, formatString(R.string.SonetaUpdateTo, release.version), SonetaUpdater.currentVersionName()));
        } else {
            items.add(UItem.asButton(ID_CHECK, getString(checking ? R.string.SonetaCheckingForUpdates : R.string.SonetaCheckForUpdates), SonetaUpdater.currentVersionName()));
        }
        items.add(UItem.asShadow(getString(R.string.SonetaUpdatesInfo)));
    }

    private void check() {
        final SonetaUpdater updater = SonetaUpdater.getInstance();
        if (updater.getRelease() != null) {
            UpdateSheet.show(getParentActivity());
            return;
        }
        if (checking) {
            return;
        }
        checking = true;
        listView.adapter.update(true);
        updater.checkForUpdate(true, result -> {
            checking = false;
            if (listView != null) {
                listView.adapter.update(true);
            }
            if (result == SonetaUpdater.Result.UPDATE_AVAILABLE) {
                UpdateSheet.show(getParentActivity());
            } else if (result == SonetaUpdater.Result.UP_TO_DATE) {
                BulletinFactory.of(this).createSimpleBulletin(org.telegram.messenger.R.raw.chats_infotip, getString(org.telegram.messenger.R.string.YourVersionIsLatest)).show();
            } else {
                BulletinFactory.of(this).createErrorBulletin(getString(R.string.SonetaUpdateCheckFailed)).show();
            }
        });
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_AUTO_CHECK) {
            SonetaUpdater.setAutoCheckEnabled(!SonetaUpdater.isAutoCheckEnabled());
            listView.adapter.update(true);
        } else if (item.id == ID_CHECK) {
            check();
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
