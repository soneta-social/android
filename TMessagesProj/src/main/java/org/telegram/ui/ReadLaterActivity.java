package org.telegram.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.view.View;

import org.json.JSONException;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;
import java.util.Collections;

public class ReadLaterActivity extends UniversalFragment {
    private static String key(MessageObject message) {
        return ReadLaterEntry.key(message.getDialogId(), message.getId());
    }

    static boolean canSave(MessageObject message) {
        return message.getId() > 0 && !DialogObject.isEncryptedDialog(message.getDialogId())
                && !message.isSponsored() && !message.isSecretMedia() && !message.isEphemeralAndNotWelcome()
                && !message.messageOwner.noforwards && message.messageOwner.ttl_period == 0
                && !message.needDrawBluredPreview() && !message.hasExtendedMedia()
                && message.type != MessageObject.TYPE_PAID_MEDIA && !TextUtils.isEmpty(message.messageOwner.message);
    }

    static int label(MessageObject message) {
        return UserConfig.getInstance(message.currentAccount).getReadLaterPreferences().contains(key(message))
                ? R.string.ReadLaterRemove : R.string.ReadLater;
    }

    private static String style(TLRPC.MessageEntity entity) {
        if (entity instanceof TLRPC.TL_messageEntityBold) return "bold";
        if (entity instanceof TLRPC.TL_messageEntityItalic) return "italic";
        if (entity instanceof TLRPC.TL_messageEntityUnderline) return "underline";
        if (entity instanceof TLRPC.TL_messageEntityStrike) return "strike";
        if (entity instanceof TLRPC.TL_messageEntityBlockquote) return "quote";
        if (entity instanceof TLRPC.TL_messageEntitySpoiler) return "spoiler";
        if (entity instanceof TLRPC.TL_messageEntityCode || entity instanceof TLRPC.TL_messageEntityPre) return "code";
        return null;
    }

    static void toggle(BaseFragment parent, MessageObject message) {
        SharedPreferences prefs = parent.getUserConfig().getReadLaterPreferences();
        String key = key(message);
        boolean remove = prefs.contains(key);
        if (remove) {
            prefs.edit().remove(key).apply();
        } else {
            String title = parent.getMessagesController().getPeerName(message.getDialogId());
            ArrayList<ReadLaterEntry.Range> ranges = new ArrayList<>();
            if (message.messageOwner.entities != null) {
                for (TLRPC.MessageEntity entity : message.messageOwner.entities) {
                    String style = style(entity);
                    if (style != null) ranges.add(new ReadLaterEntry.Range(style, entity.offset, entity.length));
                }
            }
            ReadLaterEntry entry = new ReadLaterEntry(message.getDialogId(), message.getId(),
                    System.currentTimeMillis(), title, message.messageOwner.message, false, 0, ranges);
            if (!store(prefs, entry)) return;
        }
        BulletinFactory.of(parent).createSuccessBulletin(getString(remove ? R.string.ReadLaterRemoved : R.string.ReadLaterSaved)).show();
    }

    static boolean store(SharedPreferences prefs, ReadLaterEntry entry) {
        try {
            prefs.edit().putString(entry.key(), entry.encode()).apply();
            return true;
        } catch (JSONException e) {
            FileLog.e(e);
            return false;
        }
    }

    @Override
    public View createView(Context context) {
        View view = super.createView(context);
        listView.adapter.setApplyBackground(false);
        return view;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.ReadLater);
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        ArrayList<ReadLaterEntry> entries = new ArrayList<>();
        for (Object value : getUserConfig().getReadLaterPreferences().getAll().values()) {
            if (!(value instanceof String)) continue;
            try {
                entries.add(ReadLaterEntry.decode((String) value));
            } catch (JSONException e) {
                FileLog.e(e);
            }
        }
        Collections.sort(entries);
        if (entries.isEmpty()) {
            items.add(UItem.asCenterShadow(getString(R.string.ReadLaterEmpty)));
        }
        ReadLaterEntry previous = null;
        for (ReadLaterEntry entry : entries) {
            if (previous == null || previous.read != entry.read) {
                items.add(UItem.asGraySection(getString(entry.read ? R.string.ReadLaterRead : R.string.ReadLaterUnread)));
            }
            items.add(ReadLaterCell.Factory.of(entry));
            previous = entry;
        }
    }

    private void mark(ReadLaterEntry entry, boolean read) {
        if (store(getUserConfig().getReadLaterPreferences(), entry.withRead(read))) {
            listView.adapter.update(false);
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (!(item.object instanceof ReadLaterEntry)) return;
        ReadLaterEntry entry = (ReadLaterEntry) item.object;
        ReadLaterReaderActivity reader = new ReadLaterReaderActivity(entry.withRead(true));
        reader.setCurrentAccount(currentAccount);
        if (presentFragment(reader) && !entry.read) mark(entry, true);
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (!(item.object instanceof ReadLaterEntry)) return false;
        ReadLaterEntry entry = (ReadLaterEntry) item.object;
        AlertDialog.Builder dialog = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        dialog.setItems(new CharSequence[]{
                getString(entry.read ? R.string.MarkAsUnread : R.string.MarkAsRead),
                getString(R.string.ReadLaterRemove)
        }, (d, which) -> {
            if (which == 0) {
                mark(entry, !entry.read);
            } else {
                getUserConfig().getReadLaterPreferences().edit().remove(entry.key()).apply();
                listView.adapter.update(false);
            }
        });
        showDialog(dialog.create());
        return true;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (listView != null) listView.adapter.update(false);
    }
}
