package org.telegram.messenger.updater;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.Nullable;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BetaUpdate;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.DispatchQueue;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.Components.BulletinFactory;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import app.soneta.updater.R;

/**
 * Updates the standalone APKs from their GitHub releases.
 *
 * The stock standalone build asks Telegram's servers (help.getAppUpdate), which only know
 * Telegram's own APK. Instead this reads the releases of {@link #REPOSITORY}, takes the newest
 * apk-v* release (see {@link SonetaRelease}), downloads the APK of this app's edition and installs
 * it once the file's SHA-256 matches the release and the APK is a newer Soneta of the same edition
 * signed with the installed app's key. The edition comes from the app.soneta.edition meta-data the
 * build puts in the manifest, so an Extended APK never turns into a Lite one and back. The core
 * reaches it through ApplicationLoaderImpl's custom update hooks, which drive LaunchActivity's
 * update popup, the chat list's update bar and the Updates entry in Settings.
 *
 * Automatic checks happen at most every {@link #CHECK_INTERVAL} and can be turned off in
 * Settings → Updates; they send nothing but an anonymous request to api.github.com.
 */
public final class SonetaUpdater {

    public static final String REPOSITORY = "soneta-social/android";
    private static final String RELEASES_URL = "https://api.github.com/repos/" + REPOSITORY + "/releases?per_page=20";
    private static final long CHECK_INTERVAL = 6 * 60 * 60 * 1000L;
    private static final int TIMEOUT = 30_000;
    private static final String APK_MIME = "application/vnd.android.package-archive";
    /** The manifest meta-data naming the APK's edition, set by TMessagesProj_AppStandalone's flavors. */
    private static final String EDITION_META_DATA = "app.soneta.edition";
    /** The edition whose APK was stored before there were editions: 1.1.0 only had Soneta Extended. */
    private static final String LEGACY_APK_NAME = "Soneta.apk";

    public enum Result { UPDATE_AVAILABLE, UP_TO_DATE, FAILED }

    private static volatile SonetaUpdater instance;

    public static SonetaUpdater getInstance() {
        SonetaUpdater local = instance;
        if (local == null) {
            synchronized (SonetaUpdater.class) {
                local = instance;
                if (local == null) {
                    instance = local = new SonetaUpdater();
                }
            }
        }
        return local;
    }

    private final DispatchQueue queue = new DispatchQueue("SonetaUpdater");
    /** This edition's APK in a release, or null if the build names no edition this knows. */
    @Nullable
    private final String apkName = SonetaRelease.apkName(edition(installedPackage(PackageManager.GET_META_DATA)));

    // Touched on the UI thread only.
    @Nullable
    private SonetaRelease release;
    @Nullable
    private String downloadedPath;
    private long lastCheck;
    private boolean checking;
    private final ArrayList<Utilities.Callback<Result>> checkCallbacks = new ArrayList<>();
    private boolean downloading;
    private float progress;
    /** Raised by each download and cancel; a download whose number is behind has been dropped. */
    private volatile int downloadGeneration;

    private SonetaUpdater() {
        load();
        // A Soneta APK only ever offers Soneta's own updates; drop one help.getAppUpdate may have
        // stored before this updater existed, so that it never shows Telegram's APK.
        if (SharedConfig.pendingAppUpdate != null) {
            SharedConfig.pendingAppUpdate = null;
            SharedConfig.saveConfig();
        }
    }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("soneta_updater", Context.MODE_PRIVATE);
    }

    private static volatile Boolean autoCheck;

    /** Whether to look for a newer APK by itself; the user's choice, on by default. */
    public static boolean isAutoCheckEnabled() {
        Boolean value = autoCheck;
        if (value == null) {
            // Before the editions the switch was in Soneta Extended's settings; keep what the user chose there.
            final boolean legacy = ApplicationLoader.applicationContext.getSharedPreferences("soneta_extended", Context.MODE_PRIVATE)
                .getBoolean("auto_update_check", true);
            value = autoCheck = preferences().getBoolean("auto_check", legacy);
        }
        return value;
    }

    public static void setAutoCheckEnabled(boolean enabled) {
        autoCheck = enabled;
        preferences().edit().putBoolean("auto_check", enabled).apply();
    }

    /** The edition the package's meta-data names, or null. */
    @Nullable
    private static String edition(@Nullable PackageInfo info) {
        final ApplicationInfo app = info == null ? null : info.applicationInfo;
        final Bundle metaData = app == null ? null : app.metaData;
        return metaData == null ? null : metaData.getString(EDITION_META_DATA);
    }

    private void load() {
        final SharedPreferences prefs = preferences();
        lastCheck = prefs.getLong("last_check", 0);
        downloadedPath = prefs.getString("path", null);
        release = null;
        final String json = prefs.getString("release", null);
        // A release found by the other edition, before the user installed this one over it, is
        // not this edition's update: forget it, and the APK it may have downloaded.
        if (json != null && apkName != null && apkName.equals(prefs.getString("apk_name", LEGACY_APK_NAME))) {
            try {
                final JSONObject o = new JSONObject(json);
                release = new SonetaRelease(o.getString("version"), o.getInt("version_code"), o.optString("changelog", null),
                    o.getString("apk_url"), o.optLong("apk_size"), o.optString("sha256", null), o.optString("sha256_url", null),
                    o.optString("page_url", ""));
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        if (release == null || release.versionCode <= currentVersionCode()) {
            // Installed, or never there: forget it and its file.
            release = null;
            downloadedPath = null;
            deleteDownloads(null);
            save();
        } else if (downloadedPath != null && !new File(downloadedPath).exists()) {
            downloadedPath = null;
            save();
        }
    }

    private void save() {
        final SharedPreferences.Editor e = preferences().edit();
        e.putLong("last_check", lastCheck);
        if (downloadedPath == null) {
            e.remove("path");
        } else {
            e.putString("path", downloadedPath);
        }
        if (release == null) {
            e.remove("release");
            e.remove("apk_name");
        } else {
            e.putString("apk_name", apkName);
            try {
                final JSONObject o = new JSONObject();
                o.put("version", release.version);
                o.put("version_code", release.versionCode);
                o.put("changelog", release.changelog);
                o.put("apk_url", release.apkUrl);
                o.put("apk_size", release.apkSize);
                o.put("sha256", release.sha256);
                o.put("sha256_url", release.sha256Url);
                o.put("page_url", release.pageUrl);
                e.putString("release", o.toString());
            } catch (Exception ex) {
                FileLog.e(ex);
            }
        }
        e.apply();
    }

    /** Whether to check by itself; debug builds, signed with another key, never do. */
    public static boolean checksAutomatically() {
        return isAutoCheckEnabled() && !BuildVars.DEBUG_VERSION;
    }

    /** The installed version code without the ABI digit. */
    public static int currentVersionCode() {
        final PackageInfo info = installedPackage(0);
        return info == null ? 0 : info.versionCode / 10;
    }

    public static String currentVersionName() {
        final PackageInfo info = installedPackage(0);
        return info == null || info.versionName == null ? "" : info.versionName;
    }

    @Nullable
    private static PackageInfo installedPackage(int flags) {
        try {
            final Context context = ApplicationLoader.applicationContext;
            return context.getPackageManager().getPackageInfo(context.getPackageName(), flags);
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
    }

    /**
     * Checks GitHub for a newer release: always when forced, otherwise only when automatic checks
     * are on and the last one is old enough. {@code done} runs on the UI thread.
     */
    public void checkForUpdate(boolean force, @Nullable Utilities.Callback<Result> done) {
        if (checking) {
            // Answer with the check under way.
            if (done != null) {
                checkCallbacks.add(done);
            }
            return;
        }
        if (!force && (!checksAutomatically() || System.currentTimeMillis() - lastCheck < CHECK_INTERVAL)) {
            if (done != null) {
                done.run(release != null ? Result.UPDATE_AVAILABLE : Result.UP_TO_DATE);
            }
            return;
        }
        final String apkName = this.apkName;
        if (apkName == null) {
            FileLog.e("Soneta: this build names no edition to update");
            if (done != null) {
                done.run(Result.FAILED);
            }
            return;
        }
        checking = true;
        if (done != null) {
            checkCallbacks.add(done);
        }
        final String userAgent = "Soneta-Android/" + currentVersionName();
        queue.postRunnable(() -> {
            SonetaRelease newest = null;
            Exception error = null;
            try {
                newest = SonetaRelease.newest(new String(get(RELEASES_URL, userAgent), StandardCharsets.UTF_8), apkName);
            } catch (Exception e) {
                error = e;
            }
            final SonetaRelease result = newest;
            final Exception failure = error;
            AndroidUtilities.runOnUIThread(() -> {
                checking = false;
                final Result outcome;
                if (failure != null) {
                    FileLog.e("Soneta: could not check for updates", failure);
                    outcome = Result.FAILED;
                } else {
                    lastCheck = System.currentTimeMillis();
                    onReleaseChecked(result);
                    outcome = release != null ? Result.UPDATE_AVAILABLE : Result.UP_TO_DATE;
                }
                final ArrayList<Utilities.Callback<Result>> callbacks = new ArrayList<>(checkCallbacks);
                checkCallbacks.clear();
                for (Utilities.Callback<Result> callback : callbacks) {
                    callback.run(outcome);
                }
            });
        });
    }

    private void onReleaseChecked(@Nullable SonetaRelease newest) {
        final SonetaRelease previous = release;
        if (newest == null || newest.versionCode <= currentVersionCode()) {
            // Nothing newer, or the newer release was withdrawn.
            if (downloading) {
                cancelDownload();
            }
            release = null;
            downloadedPath = null;
            queue.postRunnable(() -> deleteDownloads(null));
        } else if (previous == null || previous.versionCode != newest.versionCode || !newest.apkUrl.equals(previous.apkUrl)) {
            if (downloading) {
                cancelDownload();
            }
            release = newest;
            downloadedPath = null;
            queue.postRunnable(() -> deleteDownloads(null));
        } else {
            // The same release: keep the downloaded file, take the latest notes.
            release = newest;
        }
        save();
        if (previous != release && (previous == null || release == null || previous.versionCode != release.versionCode)) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
        }
    }

    @Nullable
    public SonetaRelease getRelease() {
        return release;
    }

    @Nullable
    public BetaUpdate getUpdate() {
        return release == null ? null : new BetaUpdate(release.version, release.versionCode, release.changelog);
    }

    public boolean isDownloading() {
        return downloading;
    }

    public float getProgress() {
        return progress;
    }

    @Nullable
    public File getDownloadedFile() {
        if (downloadedPath == null) {
            return null;
        }
        final File file = new File(downloadedPath);
        if (!file.exists()) {
            downloadedPath = null;
            save();
            return null;
        }
        return file;
    }

    public void download() {
        final SonetaRelease target = release;
        if (target == null || downloading || getDownloadedFile() != null) {
            return;
        }
        downloading = true;
        final int generation = ++downloadGeneration;
        progress = 0;
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading);
        final String userAgent = "Soneta-Android/" + currentVersionName();
        queue.postRunnable(() -> {
            File file = null;
            int errorRes = R.string.SonetaUpdateDownloadFailed;
            try {
                file = fetchApk(target, userAgent, generation);
            } catch (VerificationException e) {
                FileLog.e("Soneta: the downloaded update failed verification", e);
                errorRes = e.messageRes;
            } catch (Exception e) {
                if (generation == downloadGeneration) {
                    FileLog.e("Soneta: could not download the update", e);
                }
            }
            final File downloaded = file;
            final int failureRes = errorRes;
            AndroidUtilities.runOnUIThread(() -> {
                final boolean wasCancelled = generation != downloadGeneration || release != target;
                downloading = false;
                if (downloaded != null && !wasCancelled) {
                    downloadedPath = downloaded.getAbsolutePath();
                    progress = 1;
                    save();
                } else if (downloaded != null) {
                    downloaded.delete();
                } else if (!wasCancelled) {
                    BulletinFactory.global().createErrorBulletin(getString(failureRes)).show();
                }
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
            });
        });
    }

    public void cancelDownload() {
        if (!downloading) {
            return;
        }
        downloadGeneration++;
        downloading = false;
        progress = 0;
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
    }

    /** Opens the system installer for the downloaded APK. */
    public void install(Activity activity) {
        final File file = getDownloadedFile();
        if (file != null && activity != null) {
            AndroidUtilities.openForView(file, apkName, APK_MIME, activity, null, false);
        }
    }

    // On the queue.

    private static File updatesDir() {
        // Under files/cache/, which provider_paths.xml shares with the installer.
        final File dir = new File(ApplicationLoader.getFilesDirFixed(), "cache/updates");
        dir.mkdirs();
        return dir;
    }

    private static void deleteDownloads(@Nullable File keep) {
        final File[] files = new File(ApplicationLoader.getFilesDirFixed(), "cache/updates").listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (!f.equals(keep)) {
                f.delete();
            }
        }
    }

    private File fetchApk(SonetaRelease target, String userAgent, int generation) throws Exception {
        String expected = target.sha256;
        if (expected == null && target.sha256Url != null) {
            expected = SonetaRelease.parseSha256(new String(get(target.sha256Url, userAgent), StandardCharsets.UTF_8));
        }
        if (expected == null) {
            throw new VerificationException("no SHA-256 for " + target.version, R.string.SonetaUpdateNotVerified);
        }

        deleteDownloads(null);
        final File dir = updatesDir();
        final File part = new File(dir, "Soneta-" + target.version + ".apk.part");
        final File apk = new File(dir, "Soneta-" + target.version + ".apk");

        final MessageDigest digest = MessageDigest.getInstance("SHA-256");
        final HttpURLConnection connection = open(target.apkUrl, userAgent);
        try {
            final int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code + " for " + target.apkUrl);
            }
            long total = connection.getContentLength();
            if (total <= 0) {
                total = target.apkSize;
            }
            long loaded = 0;
            int lastPercent = -1;
            try (InputStream in = connection.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                final byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (generation != downloadGeneration) {
                        throw new IOException("cancelled");
                    }
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    loaded += read;
                    if (total > 0) {
                        final float p = Math.min(1f, loaded / (float) total);
                        final int percent = (int) (p * 100);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            AndroidUtilities.runOnUIThread(() -> {
                                if (downloading && generation == downloadGeneration) {
                                    progress = p;
                                    NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading);
                                }
                            });
                        }
                    }
                }
            }
        } catch (Exception e) {
            part.delete();
            throw e;
        } finally {
            connection.disconnect();
        }

        final String actual = Utilities.bytesToHex(digest.digest()).toLowerCase(java.util.Locale.US);
        if (!actual.equals(expected)) {
            part.delete();
            throw new VerificationException("SHA-256 " + actual + " instead of " + expected, R.string.SonetaUpdateNotVerified);
        }
        try {
            verifyPackage(part, target);
        } catch (VerificationException e) {
            part.delete();
            throw e;
        }
        if (!part.renameTo(apk)) {
            part.delete();
            throw new IOException("could not rename " + part);
        }
        return apk;
    }

    /**
     * Checks that the APK is a newer build of this app and edition, signed with the installed app's
     * key.
     */
    private void verifyPackage(File file, SonetaRelease target) throws VerificationException {
        final Context context = ApplicationLoader.applicationContext;
        final PackageManager pm = context.getPackageManager();
        final int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        final PackageInfo archive = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags | PackageManager.GET_META_DATA);
        if (archive == null) {
            throw new VerificationException("not an APK", R.string.SonetaUpdateNotVerified);
        }
        if (!context.getPackageName().equals(archive.packageName)) {
            throw new VerificationException("package " + archive.packageName, R.string.SonetaUpdateNotVerified);
        }
        final String archiveEdition = edition(archive);
        if (apkName == null || !apkName.equals(SonetaRelease.apkName(archiveEdition))) {
            throw new VerificationException("edition " + archiveEdition, R.string.SonetaUpdateNotVerified);
        }
        if (archive.versionCode / 10 != target.versionCode || archive.versionCode / 10 <= currentVersionCode()) {
            throw new VerificationException("version code " + archive.versionCode, R.string.SonetaUpdateNotVerified);
        }
        final PackageInfo installed = installedPackage(flags);
        final Set<String> archiveSigners = signers(archive);
        final Set<String> installedSigners = installed == null ? null : signers(installed);
        // The installer refuses another key anyway; checking first explains why instead of
        // failing with "App not installed". Some old Android versions cannot read an archive's
        // certificates; then the installer's own check is the one that counts.
        if (archiveSigners != null && installedSigners != null) {
            archiveSigners.retainAll(installedSigners);
            if (archiveSigners.isEmpty()) {
                throw new VerificationException("signed with another key", R.string.SonetaUpdateOtherKey);
            }
        }
    }

    @Nullable
    @SuppressWarnings("deprecation")
    private static Set<String> signers(PackageInfo info) {
        final Signature[] signatures;
        if (Build.VERSION.SDK_INT >= 28) {
            if (info.signingInfo == null) {
                return null;
            }
            signatures = info.signingInfo.hasMultipleSigners()
                ? info.signingInfo.getApkContentsSigners()
                : info.signingInfo.getSigningCertificateHistory();
        } else {
            signatures = info.signatures;
        }
        if (signatures == null || signatures.length == 0) {
            return null;
        }
        final Set<String> result = new HashSet<>();
        try {
            final MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (Signature s : signatures) {
                result.add(Utilities.bytesToHex(sha.digest(s.toByteArray())));
            }
        } catch (Exception e) {
            FileLog.e(e);
            return null;
        }
        return result;
    }

    private static HttpURLConnection open(String url, String userAgent) throws IOException {
        final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(TIMEOUT);
        connection.setReadTimeout(TIMEOUT);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", userAgent);
        return connection;
    }

    private static byte[] get(String url, String userAgent) throws IOException {
        final HttpURLConnection connection = open(url, userAgent);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        try {
            final int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code + " for " + url);
            }
            try (InputStream in = connection.getInputStream()) {
                final ByteArrayOutputStream out = new ByteArrayOutputStream();
                final byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                    if (out.size() > 4 * 1024 * 1024) {
                        throw new IOException("response too large: " + url);
                    }
                }
                return out.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static final class VerificationException extends Exception {
        final int messageRes;

        VerificationException(String message, int messageRes) {
            super(message);
            this.messageRes = messageRes;
        }
    }
}
