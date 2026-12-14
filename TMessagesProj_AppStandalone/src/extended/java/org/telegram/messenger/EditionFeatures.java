package org.telegram.messenger;

import org.telegram.messenger.extended.ExtendedFeatures;
import org.telegram.messenger.extended.ExtendedFeaturesImpl;

/** The Extended APK's features: Soneta Extended. The standard APK has its own EditionFeatures. */
final class EditionFeatures {

    private EditionFeatures() {
    }

    static ExtendedFeatures create() {
        return new ExtendedFeaturesImpl();
    }
}
