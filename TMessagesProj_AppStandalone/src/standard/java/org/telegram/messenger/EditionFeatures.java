package org.telegram.messenger;

import org.telegram.messenger.extended.ExtendedFeatures;

/**
 * The standard APK's features: none of Soneta Extended, whose module this edition does not depend on.
 * The Extended APK has its own EditionFeatures.
 */
final class EditionFeatures {

    private EditionFeatures() {
    }

    static ExtendedFeatures create() {
        return ExtendedFeatures.NONE;
    }
}
