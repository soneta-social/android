package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.SharedPreferences;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.ProfileWallLink;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.HashSet;
import java.util.Locale;

/** Creates a dedicated group. Only publish its link after the group settings have succeeded. */
public final class ProfileWallSetup {
    private static final HashSet<Long> running = new HashSet<>();
    private static final int EVERYONE = 0, MEMBERS = 1, ADMINS = 2;
    private final BaseFragment fragment;
    private final MessagesController controller;
    private final long self;
    private final SharedPreferences prefs;
    private final String key;
    private final Utilities.Callback<String> done;
    private final String original;
    private AlertDialog progress;
    private String title, address, about;
    private int mode;
    private TLRPC.Chat group;
    private boolean stopped;
    // Attaching or disabling a wall only edits the bio: a pending group creation is kept.
    private boolean creating = true;
    private int doneMessage = R.string.WallSetupDone;

    public static boolean hasPending(BaseFragment fragment) {
        return fragment.getMessagesController().getMainSettings().contains("wallSetup_" + fragment.getUserConfig().getClientUserId());
    }

    public ProfileWallSetup(BaseFragment fragment, String original, Utilities.Callback<String> done) {
        this.fragment = fragment;
        this.original = original == null ? "" : original;
        this.done = done;
        controller = fragment.getMessagesController();
        self = fragment.getUserConfig().getClientUserId();
        prefs = controller.getMainSettings();
        key = "wallSetup_" + self;
    }

    private int color(int key) {
        return Theme.getColor(key, fragment.getResourceProvider());
    }

    private EditTextBoldCursor field(LinearLayout layout, String label, String value, int limit) {
        TextView header = new TextView(fragment.getContext());
        header.setTextColor(color(Theme.key_dialogTextGray2));
        header.setTextSize(13);
        header.setText(label);
        layout.addView(header);
        EditTextBoldCursor input = new EditTextBoldCursor(fragment.getContext());
        input.setSingleLine(true);
        input.setMinHeight(dp(44));
        input.setTextColor(color(Theme.key_dialogTextBlack));
        input.setTextSize(16);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        input.setText(value);
        input.setSelection(input.length());
        input.setId(View.generateViewId());
        header.setLabelFor(input.getId());
        layout.addView(input);
        return input;
    }

    public void show() {
        if (running.contains(self)) return;
        boolean resume = hasPending(fragment);
        TLRPC.User user = fragment.getUserConfig().getCurrentUser();
        String base = UserObject.getPublicUsername(user);
        if (TextUtils.isEmpty(base)) base = "wall" + (100000 + Utilities.random.nextInt(900000));
        else base = base.substring(0, Math.min(27, base.length())) + "_wall";
        LinearLayout form = new LinearLayout(fragment.getContext());
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), 0, dp(24), 0);
        EditTextBoldCursor name = field(form, getString(R.string.GroupName),
                prefs.getString(key + "_title", UserObject.getFirstName(user) + " · " + getString(R.string.ProfileWall)), 128);
        name.setEnabled(!resume);
        EditTextBoldCursor link = field(form, "t.me/", prefs.getString(key + "_address", base), 32);
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        link.setEnabled(!prefs.getBoolean(key + "_public", false));
        TextView validation = new TextView(fragment.getContext());
        validation.setTextColor(color(Theme.key_text_RedRegular));
        validation.setTextSize(14);
        validation.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        validation.setVisibility(View.GONE);
        form.addView(validation);
        RadioGroup options = new RadioGroup(fragment.getContext());
        int[] labels = {R.string.WallSetupEveryone, R.string.WallSetupMembers, R.string.WallSetupAdmins};
        for (int label : labels) {
            RadioButton button = new RadioButton(fragment.getContext());
            button.setText(getString(label));
            button.setTextColor(color(Theme.key_dialogTextBlack));
            button.setId(View.generateViewId());
            button.setEnabled(!resume);
            options.addView(button);
        }
        options.check(options.getChildAt(prefs.getInt(key + "_mode", EVERYONE)).getId());
        form.addView(options);
        AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getContext(), fragment.getResourceProvider());
        builder.setTitle(getString(resume ? R.string.WallSetupResume : R.string.WallSetupCreate));
        builder.setMessage(getString(resume ? R.string.WallSetupRetryInfo : R.string.WallSetupInfo));
        builder.setView(form);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(resume ? R.string.Continue : R.string.Create), null);
        AlertDialog dialog = builder.create();
        if (fragment.showDialog(dialog) == null) return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            title = name.getText().toString().trim();
            address = link.getText().toString().trim().toLowerCase(Locale.ROOT);
            mode = options.indexOfChild(options.findViewById(options.getCheckedRadioButtonId()));
            if (title.isEmpty()) {
                validation.setVisibility(View.VISIBLE);
                validation.setText(getString(R.string.GroupName));
                return;
            }
            if (!ProfileWallLink.validAddress(address)) {
                validation.setVisibility(View.VISIBLE);
                validation.setText(getString(R.string.LinkInvalid));
                return;
            }
            about = ProfileWallLink.append(original, address, controller.getAboutLimit());
            if (about == null) {
                validation.setVisibility(View.VISIBLE);
                validation.setText(getString(R.string.WallSetupTooLong));
                return;
            }
            if (running.contains(self)) return;
            AndroidUtilities.hideKeyboard(link);
            dialog.dismiss();
            if (begin()) readBio(resume ? () -> loadGroup(false) : this::checkAddress);
        });
    }

    /** Uses a public group the user created: its settings stay, only its link goes into the bio. */
    public void attach(TLRPC.Chat chat) {
        address = ChatObject.getPublicUsername(chat);
        if (chat == null || !chat.megagroup || !chat.creator || !ProfileWallLink.validAddress(address)) {
            BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.WallSetupMismatch)).show();
            return;
        }
        address = address.toLowerCase(Locale.ROOT);
        about = ProfileWallLink.append(original, address, controller.getAboutLimit());
        if (about == null) {
            BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.WallSetupTooLong)).show();
            return;
        }
        creating = false;
        if (begin()) readBio(this::saveBio);
    }

    /** Takes the wall link out of the bio. The group and its posts stay in Telegram. */
    public void disable() {
        about = ProfileWallLink.remove(original);
        if (about == null) return;
        creating = false;
        doneMessage = R.string.WallSetupDisabled;
        if (begin()) readBio(this::saveBio);
    }

    private boolean begin() {
        if (!running.add(self)) return false;
        progress = new AlertDialog(fragment.getContext(), AlertDialog.ALERT_TYPE_SPINNER);
        progress.setOnCancelListener(ignored -> stopped = true);
        if (fragment.showDialog(progress) == null) {
            running.remove(self);
            return false;
        }
        progress.setCanceledOnTouchOutside(false);
        return true;
    }

    // Do not cancel a group creation on screen rotation. Record its ID before any subsequent RPC.
    private void send(TLObject request, Utilities.Callback<TLObject> next) {
        // Let an in-flight write complete, but do not start another step after Stop.
        if (stopped) {
            running.remove(self);
            if (fragment.getParentActivity() != null) done.run(null);
            return;
        }
        fragment.getConnectionsManager().sendRequest(request, (response, error) -> {
            if (response instanceof TLRPC.Updates && self == fragment.getUserConfig().getClientUserId()) {
                controller.processUpdates((TLRPC.Updates) response, false);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (self != fragment.getUserConfig().getClientUserId()) {
                    running.remove(self);
                    progress.dismiss();
                    return;
                }
                if (error != null) {
                    String code = error.text;
                    if (request instanceof TLRPC.TL_channels_getChannels &&
                            ("CHANNEL_INVALID".equals(code) || "CHANNEL_PRIVATE".equals(code))) {
                        forget();
                        fail(R.string.WallSetupMismatch);
                    } else if ("CHAT_NOT_MODIFIED".equals(code) && (request instanceof TLRPC.TL_channels_toggleJoinToSend ||
                            request instanceof TLRPC.TL_messages_editChatDefaultBannedRights)) {
                        next.run(null);
                    } else if ("USERNAME_OCCUPIED".equals(code) || "USERNAME_PURCHASE_AVAILABLE".equals(code)) {
                        fail(R.string.LinkInUse);
                    } else if ("USERNAME_INVALID".equals(code)) {
                        fail(R.string.LinkInvalid);
                    } else if ("CHANNELS_ADMIN_PUBLIC_TOO_MUCH".equals(code)) {
                        fail(R.string.WallSetupLimit);
                    } else if ("CHANNELS_TOO_MUCH".equals(code)) {
                        fail(R.string.ChannelTooMuch);
                    } else if ("ABOUT_TOO_LONG".equals(code)) {
                        fail(R.string.WallSetupTooLong);
                    } else if (code != null && code.startsWith("FLOOD_WAIT")) {
                        fail(R.string.FloodWait);
                    } else {
                        fail(R.string.ErrorOccurred);
                    }
                } else if (response == null || response instanceof TLRPC.TL_boolFalse) {
                    fail(request instanceof TLRPC.TL_channels_checkUsername ? R.string.LinkInUse : R.string.ErrorOccurred);
                } else {
                    next.run(response);
                }
            });
        });
    }

    private void readBio(Runnable next) {
        TLRPC.TL_users_getFullUser request = new TLRPC.TL_users_getFullUser();
        request.id = new TLRPC.TL_inputUserSelf();
        send(request, response -> {
            TLRPC.UserFull info = ((TLRPC.TL_users_userFull) response).full_user;
            String remote = info.about == null ? "" : info.about;
            if (!original.equals(remote)) {
                if (creating && hasPending(fragment) && remote.equals(about) && prefs.getBoolean(key + "_public", false)) {
                    forget();
                    updateLocal(remote);
                    finish(0, remote);
                    return;
                }
                updateLocal(remote);
                finish(R.string.WallSetupChanged, remote);
                return;
            }
            next.run();
        });
    }

    private void loadGroup(boolean verifying) {
        TLRPC.TL_channels_getChannels request = new TLRPC.TL_channels_getChannels();
        TLRPC.InputChannel channel = new TLRPC.TL_inputChannel();
        channel.channel_id = prefs.getLong(key, 0);
        channel.access_hash = prefs.getLong(key + "_hash", 0);
        request.id.add(channel);
        send(request, response -> {
            TLRPC.messages_Chats chats = (TLRPC.messages_Chats) response;
            for (TLRPC.Chat chat : chats.chats) {
                if (chat.id != channel.channel_id || !chat.megagroup || !chat.creator || ChatObject.isKickedFromChat(chat)) continue;
                group = chat;
                controller.putChat(chat, false);
                if (!ChatObject.isPublic(chat) && !verifying) {
                    prefs.edit().remove(key + "_public").apply();
                    checkAddress();
                } else if (!address.equalsIgnoreCase(ChatObject.getPublicUsername(chat))) {
                    if (!verifying) forget();
                    fail(R.string.WallSetupMismatch);
                } else if (mode == ADMINS && (chat.default_banned_rights == null ||
                        !chat.default_banned_rights.send_plain || !chat.default_banned_rights.send_photos)) {
                    fail(R.string.WallSetupMismatch);
                } else {
                    prefs.edit().putBoolean(key + "_public", true).apply();
                    configurePosting();
                }
                return;
            }
            forget();
            fail(R.string.WallSetupMismatch);
        });
    }

    private void checkAddress() {
        TLRPC.TL_channels_checkUsername request = new TLRPC.TL_channels_checkUsername();
        request.username = address;
        request.channel = group == null ? new TLRPC.TL_inputChannelEmpty() : MessagesController.getInputChannel(group);
        send(request, result -> {
            if (group != null) publish();
            else createGroup();
        });
    }

    private void createGroup() {
        TLRPC.TL_channels_createChannel request = new TLRPC.TL_channels_createChannel();
        request.megagroup = true;
        request.title = title;
        request.about = "";
        send(request, result -> {
            TLRPC.Updates updates = (TLRPC.Updates) result;
            controller.putUsers(updates.users, false);
            controller.putChats(updates.chats, false);
            for (TLRPC.Chat chat : updates.chats) {
                if (chat.megagroup && chat.creator) {
                    group = chat;
                    prefs.edit().putLong(key, chat.id).putLong(key + "_hash", chat.access_hash)
                            .putString(key + "_title", title).putInt(key + "_mode", mode)
                            .putString(key + "_address", address).apply();
                    publish();
                    return;
                }
            }
            fail(R.string.ErrorOccurred);
        });
    }

    private void publish() {
        prefs.edit().putString(key + "_address", address).apply();
        if (mode != ADMINS) {
            assignAddress();
            return;
        }
        // Restrict posting before making an admin-only group discoverable.
        TLRPC.TL_messages_editChatDefaultBannedRights request = new TLRPC.TL_messages_editChatDefaultBannedRights();
        request.peer = MessagesController.getInputPeer(group);
        TLRPC.TL_chatBannedRights rights = TLRPC.TL_chatBannedRights.clone(group.default_banned_rights);
        if (rights == null) rights = new TLRPC.TL_chatBannedRights();
        rights.change_info = rights.pin_messages = rights.manage_topics = true;
        rights.send_plain = rights.send_photos = rights.send_videos = rights.send_docs = true;
        rights.send_roundvideos = rights.send_audios = rights.send_voices = rights.send_stickers = true;
        rights.send_games = rights.send_inline = rights.send_gifs = rights.send_polls = rights.embed_links = true;
        request.banned_rights = rights;
        send(request, response -> assignAddress());
    }

    private void assignAddress() {
        TLRPC.TL_channels_updateUsername request = new TLRPC.TL_channels_updateUsername();
        request.channel = MessagesController.getInputChannel(group);
        request.username = address;
        send(request, result -> loadGroup(true));
    }

    private void configurePosting() {
        if (mode == ADMINS || group.join_to_send == (mode == MEMBERS)) {
            readBio(this::saveBio);
            return;
        }
        TLRPC.TL_channels_toggleJoinToSend request = new TLRPC.TL_channels_toggleJoinToSend();
        request.channel = MessagesController.getInputChannel(group);
        request.enabled = mode == MEMBERS;
        send(request, result -> readBio(this::saveBio));
    }

    private void saveBio() {
        TL_account.updateProfile request = new TL_account.updateProfile();
        request.flags = 4;
        request.about = about;
        send(request, result -> {
            updateLocal(about);
            if (creating) forget();
            finish(0, about);
        });
    }

    private void updateLocal(String text) {
        TLRPC.UserFull info = controller.getUserFull(self);
        if (info == null) {
            controller.loadUserInfo(fragment.getUserConfig().getCurrentUser(), true, 0);
            return;
        }
        info.about = text;
        info.flags = text.isEmpty() ? info.flags & ~2 : info.flags | 2;
        fragment.getMessagesStorage().updateUserInfo(info, false);
        fragment.getNotificationCenter().postNotificationName(NotificationCenter.userInfoDidLoad, self, info);
    }

    private void forget() {
        prefs.edit().remove(key).remove(key + "_hash").remove(key + "_title").remove(key + "_address")
                .remove(key + "_mode").remove(key + "_public").apply();
    }

    private void fail(int reason) {
        finish(reason, null);
    }

    private void finish(int error, String text) {
        running.remove(self);
        progress.dismiss();
        if (fragment.getParentActivity() == null) return;
        done.run(text);
        if (error == 0) {
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, getString(doneMessage)).show();
        } else {
            String message = getString(error);
            if (creating && hasPending(fragment)) message += "\n" + getString(R.string.WallSetupPartial);
            BulletinFactory.of(fragment).createErrorBulletin(message).show();
        }
    }
}
