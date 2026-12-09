package org.telegram.messenger.extended;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Message history: messages the server deleted stay in the chat, marked deleted, and edited
 * messages keep their earlier versions. Both are kept in this module's own database too, so they
 * outlive Telegram's cache.
 *
 * Work on Telegram's database runs on its storage queue, so it sees the messages before Telegram
 * applies the update that changes them.
 */
final class MessageHistory {

    /** A version of an edited message: its text and when it was current from. */
    static final class Version {
        final int date;
        final String text;

        Version(int date, String text) {
            this.date = date;
            this.text = text;
        }
    }

    private static final MessageHistory INSTANCE = new MessageHistory();

    private final Database database = new Database();
    // Keys of account, dialog and message, loaded at start; the chat reads them while drawing.
    private final Set<String> deleted = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Set<String> edited = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private volatile boolean loaded;

    static MessageHistory getInstance() {
        return INSTANCE;
    }

    private MessageHistory() {
        Utilities.globalQueue.postRunnable(this::load);
    }

    private static String key(int account, long dialogId, int messageId) {
        return account + ":" + dialogId + ":" + messageId;
    }

    private void load() {
        try (Cursor cursor = database.getReadableDatabase().rawQuery("SELECT account, dialog_id, mid FROM deleted", null)) {
            while (cursor.moveToNext()) {
                deleted.add(key(cursor.getInt(0), cursor.getLong(1), cursor.getInt(2)));
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        try (Cursor cursor = database.getReadableDatabase().rawQuery("SELECT DISTINCT account, dialog_id, mid FROM edits", null)) {
            while (cursor.moveToNext()) {
                edited.add(key(cursor.getInt(0), cursor.getLong(1), cursor.getInt(2)));
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        loaded = true;
    }

    boolean isDeleted(MessageObject message) {
        return loaded && !deleted.isEmpty() && deleted.contains(key(message.currentAccount, message.getDialogId(), message.getId()));
    }

    boolean hasEdits(MessageObject message) {
        return loaded && !edited.isEmpty() && edited.contains(key(message.currentAccount, message.getDialogId(), message.getId()));
    }

    /**
     * Keeps the messages the server deleted that this device has. A dialog of 0 means messages
     * outside channels, whose ids are unique per account.
     *
     * Messages that disappeared on a timer (a chat's auto-delete, self-destructing media) are
     * deleted as usual: keeping them would undo what the sender chose. So are those this device
     * does not have.
     */
    void keepDeleted(int account, long dialogId, ArrayList<Integer> ids) {
        final ArrayList<Integer> messageIds = new ArrayList<>(ids);
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> {
            final ArrayList<TLRPC.Message> messages = new ArrayList<>();
            SQLiteCursor cursor = null;
            try {
                final String idList = TextUtils.join(",", messageIds);
                if (dialogId == 0) {
                    cursor = storage.getDatabase().queryFinalized(String.format(Locale.US, "SELECT uid, data FROM messages_v2 WHERE mid IN(%s) AND is_channel = 0", idList));
                } else {
                    cursor = storage.getDatabase().queryFinalized(String.format(Locale.US, "SELECT uid, data FROM messages_v2 WHERE mid IN(%s) AND uid = %d", idList, dialogId));
                }
                final long selfId = UserConfig.getInstance(account).getClientUserId();
                while (cursor.next()) {
                    final NativeByteBuffer data = cursor.byteBufferValue(1);
                    if (data == null) {
                        continue;
                    }
                    final TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                    if (message != null && !disappears(message)) {
                        message.readAttachPath(data, selfId);
                        message.dialog_id = cursor.longValue(0);
                        messages.add(message);
                    }
                    data.reuse();
                }
            } catch (Exception e) {
                FileLog.e(e);
            } finally {
                if (cursor != null) {
                    cursor.dispose();
                }
            }
            final ArrayList<Integer> toDelete = new ArrayList<>(messageIds);
            for (TLRPC.Message message : messages) {
                toDelete.remove((Integer) message.id);
            }
            if (!toDelete.isEmpty()) {
                deleteAsUsual(account, dialogId, toDelete);
            }
            if (messages.isEmpty()) {
                return;
            }

            final int now = (int) (System.currentTimeMillis() / 1000);
            final SQLiteDatabase db = database.getWritableDatabase();
            db.beginTransaction();
            try {
                for (TLRPC.Message message : messages) {
                    final ContentValues values = new ContentValues();
                    values.put("account", account);
                    values.put("dialog_id", message.dialog_id);
                    values.put("mid", message.id);
                    values.put("deleted_date", now);
                    values.put("data", serialize(message));
                    db.insertWithOnConflict("deleted", null, values, SQLiteDatabase.CONFLICT_REPLACE);
                    deleted.add(key(account, message.dialog_id, message.id));
                }
                db.setTransactionSuccessful();
            } catch (Exception e) {
                FileLog.e(e);
            } finally {
                db.endTransaction();
            }

            AndroidUtilities.runOnUIThread(() -> {
                for (TLRPC.Message message : messages) {
                    final ArrayList<MessageObject> objects = new ArrayList<>();
                    objects.add(new MessageObject(account, message, true, true));
                    NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.replaceMessagesObjects, message.dialog_id, objects);
                }
            });
        });
    }

    private static boolean disappears(TLRPC.Message message) {
        return message.ttl_period != 0 || message.ttl != 0
                || message.media != null && message.media.ttl_seconds != 0;
    }

    /** Deletes messages as Telegram does for a deletion update. Runs on the storage queue. */
    private static void deleteAsUsual(int account, long dialogId, ArrayList<Integer> ids) {
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        final ArrayList<Long> dialogIds = storage.markMessagesAsDeleted(dialogId, ids, false, true, 0, 0);
        storage.updateDialogsWithDeletedMessages(dialogId, -dialogId, ids, dialogIds);
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.messagesDeleted, ids, -dialogId, false));
    }

    /** Keeps the version this device has of a message the server just edited. */
    void keepEarlierVersion(int account, TLRPC.Message newVersion) {
        final long dialogId = newVersion.dialog_id;
        final int messageId = newVersion.id;
        final String newText = newVersion.message;
        final MessagesStorage storage = MessagesStorage.getInstance(account);
        storage.getStorageQueue().postRunnable(() -> {
            TLRPC.Message old = null;
            SQLiteCursor cursor = null;
            try {
                cursor = storage.getDatabase().queryFinalized(String.format(Locale.US, "SELECT data FROM messages_v2 WHERE mid = %d AND uid = %d", messageId, dialogId));
                if (cursor.next()) {
                    final NativeByteBuffer data = cursor.byteBufferValue(0);
                    if (data != null) {
                        old = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                        data.reuse();
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            } finally {
                if (cursor != null) {
                    cursor.dispose();
                }
            }
            // Only text changes make a version: reactions and views come as edits too.
            if (old == null || TextUtils.equals(old.message, newText)) {
                return;
            }
            try {
                final ContentValues values = new ContentValues();
                values.put("account", account);
                values.put("dialog_id", dialogId);
                values.put("mid", messageId);
                values.put("version_date", old.edit_date != 0 ? old.edit_date : old.date);
                values.put("text", old.message == null ? "" : old.message);
                database.getWritableDatabase().insert("edits", null, values);
                edited.add(key(account, dialogId, messageId));
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    /** The message's earlier versions, oldest first. Reads the database: not on the UI thread. */
    ArrayList<Version> getVersions(int account, long dialogId, int messageId) {
        final ArrayList<Version> versions = new ArrayList<>();
        try (Cursor cursor = database.getReadableDatabase().rawQuery(
                "SELECT version_date, text FROM edits WHERE account = ? AND dialog_id = ? AND mid = ? ORDER BY version_date, rowid",
                new String[]{String.valueOf(account), String.valueOf(dialogId), String.valueOf(messageId)})) {
            while (cursor.moveToNext()) {
                versions.add(new Version(cursor.getInt(0), cursor.getString(1)));
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return versions;
    }

    /**
     * The account's kept deleted messages, those deleted last first, whose text contains the query
     * if there is one. Reads the database: not on the UI thread.
     */
    ArrayList<TLRPC.Message> getDeleted(int account, String query, int limit) {
        final ArrayList<TLRPC.Message> messages = new ArrayList<>();
        final String lowerQuery = TextUtils.isEmpty(query) ? null : query.toLowerCase(Locale.ROOT);
        final long selfId = UserConfig.getInstance(account).getClientUserId();
        try (Cursor cursor = database.getReadableDatabase().rawQuery(
                "SELECT dialog_id, data FROM deleted WHERE account = ? ORDER BY deleted_date DESC, rowid DESC",
                new String[]{String.valueOf(account)})) {
            while (cursor.moveToNext() && messages.size() < limit) {
                final byte[] bytes = cursor.getBlob(1);
                if (bytes == null) {
                    continue;
                }
                final SerializedData data = new SerializedData(bytes);
                final TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                data.cleanup();
                if (message == null) {
                    continue;
                }
                if (lowerQuery != null && (message.message == null || !message.message.toLowerCase(Locale.ROOT).contains(lowerQuery))) {
                    continue;
                }
                message.dialog_id = cursor.getLong(0);
                if (message.out && message.from_id == null) {
                    message.from_id = new TLRPC.TL_peerUser();
                    message.from_id.user_id = selfId;
                }
                messages.add(message);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return messages;
    }

    private static byte[] serialize(TLRPC.Message message) {
        final SerializedData data = new SerializedData(message.getObjectSize());
        message.serializeToStream(data);
        final byte[] bytes = data.toByteArray();
        data.cleanup();
        return bytes;
    }

    private static final class Database extends SQLiteOpenHelper {
        Database() {
            super(ApplicationLoader.applicationContext, "soneta_extended.db", null, 1);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE deleted(account INTEGER, dialog_id INTEGER, mid INTEGER, deleted_date INTEGER, data BLOB, PRIMARY KEY(account, dialog_id, mid))");
            db.execSQL("CREATE TABLE edits(account INTEGER, dialog_id INTEGER, mid INTEGER, version_date INTEGER, text TEXT)");
            db.execSQL("CREATE INDEX edits_message ON edits(account, dialog_id, mid)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        }
    }
}
