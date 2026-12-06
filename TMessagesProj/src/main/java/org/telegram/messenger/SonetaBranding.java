package org.telegram.messenger;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Soneta: rebrands cloud-langpack strings that talk about the app itself (permissions, updates,
 * storage) rather than about the Telegram network. Strings about the network and its services
 * (Telegram Premium, Passport, Stars, "anyone on Telegram") are left untouched.
 * Local resources carry the same replacements; this covers languages served only by the cloud.
 */
public final class SonetaBranding {

    private SonetaBranding() {
    }

    private static final Set<Integer> IDS = new HashSet<>(Arrays.asList(
            R.string.ContactsPermissionAlert,
            R.string.NotificationsPermissionAlertSubtitle,
            R.string.ImportImportingInfo,
            R.string.ClearingCacheDescription,
            R.string.QRCodePermissionNoCameraWithHint,
            R.string.AppUpdate,
            R.string.AppUpdateBeta,
            R.string.LocalDatabaseInfo,
            R.string.ChangePasscodeInfo,
            R.string.LiveLocationPausedText,
            R.string.StorageUsageTelegram,
            R.string.StorageUsageTelegramLess,
            R.string.UpdateTelegram,
            R.string.UpdateAppAlert,
            R.string.AllowReadCall,
            R.string.AllowReadCallAndLog,
            R.string.AllowReadCallLog,
            R.string.AllowFillNumber,
            R.string.PermissionStorageWithHint,
            R.string.PermissionNoAudioWithHint,
            R.string.PermissionNoBluetoothWithHint,
            R.string.PermissionNoAudioVideoWithHint,
            R.string.PermissionNoCameraWithHint,
            R.string.PermissionNoCameraMicVideo,
            R.string.PermissionNoLocation,
            R.string.PermissionNoLocationStory,
            R.string.PermissionNoLocationFriends,
            R.string.PermissionNoLocationNavigation,
            R.string.PermissionNoContactsSharing,
            R.string.PermissionNoContactsSaving,
            R.string.PermissionNoStorageAvatar,
            R.string.PermissionNoAudioStorageStory,
            R.string.PermissionDrawAboveOtherApps,
            R.string.PermissionDrawAboveOtherAppsGroupCall,
            R.string.PermissionXiaomiLockscreen,
            R.string.PermissionFSILockscreen,
            R.string.PermissionBackgroundLocation,
            R.string.VoipNeedMicPermissionWithHint,
            R.string.VoipNeedMicCameraPermissionWithHint,
            R.string.VoipNeedCameraPermission,
            R.string.SdCardErrorDescription,
            R.string.BrowserExternalRestricted,
            R.string.BotLocationPermissionRequestDeniedApp,
            R.string.AgeVerificationNeedCameraPermission,
            R.string.UnsupportedBlockMessage,
            R.string.UnsupportedMessageMessage,
            R.string.Gift2ExportTONUpdateRequiredText
    ));

    private static final Set<String> KEYS = new HashSet<>(Arrays.asList(
            "ContactsPermissionAlert",
            "NotificationsPermissionAlertSubtitle",
            "ImportImportingInfo",
            "ClearingCacheDescription",
            "QRCodePermissionNoCameraWithHint",
            "AppUpdate",
            "AppUpdateBeta",
            "LocalDatabaseInfo",
            "ChangePasscodeInfo",
            "LiveLocationPausedText",
            "StorageUsageTelegram",
            "StorageUsageTelegramLess",
            "UpdateTelegram",
            "UpdateAppAlert",
            "AllowReadCall",
            "AllowReadCallAndLog",
            "AllowReadCallLog",
            "AllowFillNumber",
            "PermissionStorageWithHint",
            "PermissionNoAudioWithHint",
            "PermissionNoBluetoothWithHint",
            "PermissionNoAudioVideoWithHint",
            "PermissionNoCameraWithHint",
            "PermissionNoCameraMicVideo",
            "PermissionNoLocation",
            "PermissionNoLocationStory",
            "PermissionNoLocationFriends",
            "PermissionNoLocationNavigation",
            "PermissionNoContactsSharing",
            "PermissionNoContactsSaving",
            "PermissionNoStorageAvatar",
            "PermissionNoAudioStorageStory",
            "PermissionDrawAboveOtherApps",
            "PermissionDrawAboveOtherAppsGroupCall",
            "PermissionXiaomiLockscreen",
            "PermissionFSILockscreen",
            "PermissionBackgroundLocation",
            "VoipNeedMicPermissionWithHint",
            "VoipNeedMicCameraPermissionWithHint",
            "VoipNeedCameraPermission",
            "SdCardErrorDescription",
            "BrowserExternalRestricted",
            "BotLocationPermissionRequestDeniedApp",
            "AgeVerificationNeedCameraPermission",
            "UnsupportedBlockMessage",
            "UnsupportedMessageMessage",
            "Gift2ExportTONUpdateRequiredText"
    ));

    // "Telegram" and its common transliterations, except as part of a service name.
    private static final Pattern NAME = Pattern.compile(
            "(Telegram|Телеграмм?|تيليجرام|تلگرام|טלגרם|텔레그램|テレグラム|电报)(?!\\s*(Premium|Passport|Stars|Gateway))");

    private static final String BRAND = "Soneta";

    public static String apply(String key, int res, String value) {
        if (value == null || !(res != 0 && IDS.contains(res) || key != null && KEYS.contains(key))) {
            return value;
        }
        return NAME.matcher(value).replaceAll(BRAND);
    }
}
