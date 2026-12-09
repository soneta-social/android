package org.telegram.messenger.extended;

/**
 * The standalone APK's ExtendedFeatures. Every hook still behaves as stock Telegram does: the
 * features themselves, with their settings, come next.
 */
public class ExtendedFeaturesImpl implements ExtendedFeatures {

    @Override
    public boolean isAvailable() {
        return true;
    }
}
