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

/** The list of the user's message filters. */
public class MessageFiltersActivity extends UniversalFragment {

    private static final int ID_ADD = 1;
    /** A filter's item id is this plus its index. */
    private static final int ID_FILTER = 100;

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
        return getString(R.string.SonetaFilters);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        final ArrayList<String> filters = MessageFilters.getAll();
        if (!filters.isEmpty()) {
            items.add(UItem.asHeader(getString(R.string.SonetaFilters)));
            for (int i = 0; i < filters.size(); i++) {
                items.add(UItem.asButton(ID_FILTER + i, filters.get(i)));
            }
        }
        items.add(UItem.asButton(ID_ADD, org.telegram.messenger.R.drawable.msg_add, getString(R.string.SonetaFilterAdd)).accent());
        items.add(UItem.asShadow(getString(R.string.SonetaFiltersInfo)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.id == ID_ADD) {
            edit(-1);
        } else if (item.id >= ID_FILTER) {
            edit(item.id - ID_FILTER);
        }
    }

    /** Adds a filter, or edits the one at the index. */
    private void edit(int index) {
        final ArrayList<String> filters = MessageFilters.getAll();
        final boolean adding = index < 0 || index >= filters.size();
        TextInputDialog.show(
            this,
            getString(adding ? R.string.SonetaFilterAdd : R.string.SonetaFilterEdit),
            getString(R.string.SonetaFilterHint),
            adding ? "" : filters.get(index),
            false,
            text -> MessageFilters.compile(text) != null,
            text -> {
                if (adding) {
                    filters.add(text);
                } else {
                    filters.set(index, text);
                }
                save(filters);
            },
            adding ? null : () -> {
                filters.remove(index);
                save(filters);
            }
        );
    }

    private void save(ArrayList<String> filters) {
        MessageFilters.setAll(filters);
        listView.adapter.update(true);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
