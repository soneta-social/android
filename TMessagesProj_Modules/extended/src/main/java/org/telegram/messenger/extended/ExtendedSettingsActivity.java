package org.telegram.messenger.extended;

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
    private static final int ID_FILTERS_ENABLED = 8;
    private static final int ID_FILTERS = 9;
    private static final int ID_DELETED_MARK = 10;
    private static final int ID_EDITED_MARK = 11;
    private static final int ID_KEEP_REMOVED_CHATS = 12;
    private static final int ID_GHOST_SCHEDULED_SEND = 13;
    private static final int ID_GHOST_READ_ON_REPLY = 14;
    private static final int ID_GHOST_EXCEPTIONS = 15;
    private static final int ID_HIDE_BLOCKED = 16;
    private static final int ID_SHOW_IDS = 17;
    private static final int ID_DELETED_MESSAGES = 18;
    private static final int ID_STREAMER_MODE = 19;
    private static final int ID_HIDE_STORIES = 20;
    private static final int ID_MESSAGE_SECONDS = 21;
    private static final int ID_HIDE_PREMIUM = 22;
    private static final int ID_AUTO_UPDATE_CHECK = 23;
    private static final int ID_CHECK_FOR_UPDATES = 24;

    private boolean checkingForUpdates;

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
        items.add(UItem.asCheck(ID_STREAMER_MODE, getString(R.string.SonetaStreamerMode)).setChecked(ExtendedSettings.streamerMode.get()));
        items.add(UItem.asShadow(getString(R.string.SonetaStreamerModeInfo)));

        items.add(UItem.asHeader(getString(R.string.SonetaGhostMode)));
        items.add(UItem.asCheck(ID_GHOST_MODE, getString(R.string.SonetaGhostModeEnable)).setChecked(ExtendedSettings.ghostMode.get()));
        items.add(UItem.asButton(ID_GHOST_EXCEPTIONS, getString(R.string.SonetaGhostExceptions), String.valueOf(GhostMode.getExceptions(currentAccount).size())).setEnabled(ExtendedSettings.ghostMode.get()));
        items.add(UItem.asShadow(getString(R.string.SonetaGhostModeInfo)));

        final boolean enabled = ExtendedSettings.ghostMode.get();
        items.add(UItem.asHeader(getString(R.string.SonetaGhostModeHide)));
        items.add(UItem.asCheck(ID_GHOST_READ_RECEIPTS, getString(R.string.SonetaGhostReadReceipts)).setChecked(ExtendedSettings.ghostHideReadReceipts.get()).setEnabled(enabled));
        items.add(UItem.asCheck(ID_GHOST_STORY_VIEWS, getString(R.string.SonetaGhostStoryViews)).setChecked(ExtendedSettings.ghostHideStoryViews.get()).setEnabled(enabled));
        items.add(UItem.asCheck(ID_GHOST_ONLINE, getString(R.string.SonetaGhostOnline)).setChecked(ExtendedSettings.ghostHideOnline.get()).setEnabled(enabled));
        items.add(UItem.asCheck(ID_GHOST_READ_ON_REPLY, getString(R.string.SonetaGhostReadOnReply)).setChecked(ExtendedSettings.ghostReadOnReply.get()).setEnabled(enabled && ExtendedSettings.ghostHideReadReceipts.get()));
        items.add(UItem.asCheck(ID_GHOST_TYPING, getString(R.string.SonetaGhostTyping)).setChecked(ExtendedSettings.ghostHideTyping.get()).setEnabled(enabled));
        items.add(UItem.asShadow(getString(R.string.SonetaGhostModeHideInfo)));
        items.add(UItem.asCheck(ID_GHOST_SCHEDULED_SEND, getString(R.string.SonetaGhostScheduledSend)).setChecked(ExtendedSettings.ghostScheduledSend.get()).setEnabled(enabled));
        items.add(UItem.asShadow(getString(R.string.SonetaGhostScheduledSendInfo)));

        items.add(UItem.asHeader(getString(R.string.SonetaMessageHistory)));
        items.add(UItem.asCheck(ID_KEEP_DELETED, getString(R.string.SonetaKeepDeleted)).setChecked(ExtendedSettings.keepDeletedMessages.get()));
        items.add(UItem.asCheck(ID_KEEP_EDITS, getString(R.string.SonetaKeepEdits)).setChecked(ExtendedSettings.keepEditHistory.get()));
        items.add(UItem.asCheck(ID_KEEP_REMOVED_CHATS, getString(R.string.SonetaKeepRemovedChats)).setChecked(ExtendedSettings.keepRemovedChats.get()));
        items.add(UItem.asButton(ID_DELETED_MESSAGES, getString(R.string.SonetaDeletedMessages)));
        items.add(UItem.asShadow(getString(R.string.SonetaMessageHistoryInfo)));

        items.add(UItem.asHeader(getString(R.string.SonetaMarks)));
        items.add(UItem.asButton(ID_DELETED_MARK, getString(R.string.SonetaDeletedMarkTitle), ExtendedFeaturesImpl.deletedMark()));
        items.add(UItem.asButton(ID_EDITED_MARK, getString(R.string.SonetaEditedMarkTitle), ExtendedFeaturesImpl.editedMark()));
        items.add(UItem.asShadow(getString(R.string.SonetaMarksInfo)));

        items.add(UItem.asHeader(getString(R.string.SonetaFilters)));
        items.add(UItem.asCheck(ID_FILTERS_ENABLED, getString(R.string.SonetaFiltersEnable)).setChecked(ExtendedSettings.filtersEnabled.get()));
        items.add(UItem.asButton(ID_FILTERS, getString(R.string.SonetaFilters), String.valueOf(MessageFilters.getAll().size())).setEnabled(ExtendedSettings.filtersEnabled.get()));
        items.add(UItem.asShadow(getString(R.string.SonetaFiltersInfo)));

        items.add(UItem.asCheck(ID_HIDE_BLOCKED, getString(R.string.SonetaHideBlocked)).setChecked(ExtendedSettings.hideBlocked.get()));
        items.add(UItem.asShadow(getString(R.string.SonetaHideBlockedInfo)));

        items.add(UItem.asHeader(getString(R.string.SonetaAppearance)));
        items.add(UItem.asCheck(ID_HIDE_STORIES, getString(R.string.SonetaHideStories)).setChecked(ExtendedSettings.hideStories.get()));
        items.add(UItem.asCheck(ID_MESSAGE_SECONDS, getString(R.string.SonetaMessageSeconds)).setChecked(ExtendedSettings.messageSeconds.get()));
        items.add(UItem.asCheck(ID_HIDE_PREMIUM, getString(R.string.SonetaHidePremium)).setChecked(ExtendedSettings.hidePremium.get()));
        items.add(UItem.asCheck(ID_SHOW_IDS, getString(R.string.SonetaShowIds)).setChecked(ExtendedSettings.showIds.get()));
        items.add(UItem.asShadow(getString(R.string.SonetaShowIdsInfo)));

        final SonetaRelease release = SonetaUpdater.getInstance().getRelease();
        items.add(UItem.asHeader(getString(R.string.SonetaUpdates)));
        items.add(UItem.asCheck(ID_AUTO_UPDATE_CHECK, getString(R.string.SonetaAutoUpdateCheck)).setChecked(ExtendedSettings.autoUpdateCheck.get()));
        if (release != null) {
            items.add(UItem.asButton(ID_CHECK_FOR_UPDATES, formatString(R.string.SonetaUpdateTo, release.version), SonetaUpdater.currentVersionName()));
        } else {
            items.add(UItem.asButton(ID_CHECK_FOR_UPDATES, getString(checkingForUpdates ? R.string.SonetaCheckingForUpdates : R.string.SonetaCheckForUpdates), SonetaUpdater.currentVersionName()));
        }
        items.add(UItem.asShadow(getString(R.string.SonetaUpdatesInfo)));
    }

    private void checkForUpdates() {
        final SonetaUpdater updater = SonetaUpdater.getInstance();
        if (updater.getRelease() != null) {
            UpdateSheet.show(getParentActivity());
            return;
        }
        if (checkingForUpdates) {
            return;
        }
        checkingForUpdates = true;
        listView.adapter.update(true);
        updater.checkForUpdate(true, result -> {
            checkingForUpdates = false;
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
    public void onResume() {
        super.onResume();
        if (listView != null) {
            // The filters' count may have changed on their screen.
            listView.adapter.update(false);
        }
    }

    private void editMark(ExtendedSettings.TextSetting setting, int titleRes) {
        TextInputDialog.show(this, getString(titleRes), getString(R.string.SonetaMarkHint), setting.get(), true, null, text -> {
            setting.set(text);
            listView.adapter.update(true);
        }, null);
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
            case ID_GHOST_READ_ON_REPLY:
                ExtendedSettings.ghostReadOnReply.toggle();
                break;
            case ID_GHOST_SCHEDULED_SEND:
                ExtendedSettings.ghostScheduledSend.toggle();
                break;
            case ID_KEEP_DELETED:
                ExtendedSettings.keepDeletedMessages.toggle();
                break;
            case ID_KEEP_EDITS:
                ExtendedSettings.keepEditHistory.toggle();
                break;
            case ID_KEEP_REMOVED_CHATS:
                ExtendedSettings.keepRemovedChats.toggle();
                break;
            case ID_SHOW_IDS:
                ExtendedSettings.showIds.toggle();
                break;
            case ID_HIDE_BLOCKED:
                ExtendedSettings.hideBlocked.toggle();
                break;
            case ID_FILTERS_ENABLED:
                ExtendedSettings.filtersEnabled.toggle();
                break;
            case ID_GHOST_EXCEPTIONS:
                if (ExtendedSettings.ghostMode.get()) {
                    presentFragment(new GhostExceptionsActivity());
                }
                return;
            case ID_HIDE_STORIES:
                ExtendedSettings.hideStories.toggle();
                break;
            case ID_MESSAGE_SECONDS:
                ExtendedSettings.messageSeconds.toggle();
                break;
            case ID_HIDE_PREMIUM:
                ExtendedSettings.hidePremium.toggle();
                break;
            case ID_STREAMER_MODE:
                ExtendedSettings.streamerMode.toggle();
                break;
            case ID_AUTO_UPDATE_CHECK:
                ExtendedSettings.autoUpdateCheck.toggle();
                break;
            case ID_CHECK_FOR_UPDATES:
                checkForUpdates();
                return;
            case ID_DELETED_MESSAGES:
                presentFragment(new DeletedMessagesActivity());
                return;
            case ID_FILTERS:
                if (ExtendedSettings.filtersEnabled.get()) {
                    presentFragment(new MessageFiltersActivity());
                }
                return;
            case ID_DELETED_MARK:
                editMark(ExtendedSettings.deletedMark, R.string.SonetaDeletedMarkTitle);
                return;
            case ID_EDITED_MARK:
                editMark(ExtendedSettings.editedMark, R.string.SonetaEditedMarkTitle);
                return;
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
