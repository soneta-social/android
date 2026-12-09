package org.telegram.messenger.extended;

import static org.telegram.messenger.LocaleController.getString;

import org.telegram.ui.ActionBar.BaseFragment;

import app.soneta.extended.R;

/** The standalone APK's ExtendedFeatures. */
public class ExtendedFeaturesImpl implements ExtendedFeatures {

    public ExtendedFeaturesImpl() {
        GhostMode.goOfflineAfterSending();
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public CharSequence getSettingsTitle() {
        return getString(R.string.SonetaExtended);
    }

    @Override
    public CharSequence getSettingsSubtitle() {
        return getString(R.string.SonetaExtendedInfo);
    }

    @Override
    public BaseFragment createSettingsFragment() {
        return new ExtendedSettingsActivity();
    }

    @Override
    public boolean shouldSendReadReceipts(int account, long dialogId) {
        return !GhostMode.hidesReadReceipts();
    }

    @Override
    public boolean shouldSendStoryViews(int account) {
        return !GhostMode.hidesStoryViews();
    }

    @Override
    public boolean shouldSendOnlineStatus(int account) {
        return !GhostMode.hidesOnline();
    }

    @Override
    public boolean shouldSendTyping(int account, long dialogId) {
        return !GhostMode.hidesTyping();
    }
}
