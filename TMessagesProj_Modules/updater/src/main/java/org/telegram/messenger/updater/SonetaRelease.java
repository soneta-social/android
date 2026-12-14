package org.telegram.messenger.updater;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A release of the standalone APKs on GitHub, as SonetaUpdater reads it from the releases API.
 *
 * Only releases tagged apk-vMAJOR.MINOR.PATCH count (see RELEASING.md): Google Play builds and
 * anything else on the same repository are skipped, and so are drafts and pre-releases. Each
 * release carries one APK per edition, and an edition only ever takes its own (see apkName); its
 * SHA-256 comes from the digest GitHub computes for the asset, or else from the asset of the same
 * name with ".sha256" appended that the release workflow publishes next to it.
 */
public final class SonetaRelease {

    public static final String TAG_PREFIX = "apk-v";
    /** The standard edition, without Soneta Extended, as the APK's app.soneta.edition meta-data names it. */
    public static final String EDITION_STANDARD = "standard";
    /** The edition with Soneta Extended. */
    public static final String EDITION_EXTENDED = "extended";

    private static final Pattern VERSION = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");
    /** The tail GitHub's generated notes give each pull request: " by @user in https://...". */
    private static final Pattern PULL_REQUEST_TAIL = Pattern.compile("\\s+by\\s+@[\\w-]+\\s+in\\s+https?://\\S+\\s*$");
    private static final int MAX_CHANGELOG_LENGTH = 4000;

    public final String version;
    /** The version code without the ABI digit: MAJOR * 1,000,000 + MINOR * 1,000 + PATCH. */
    public final int versionCode;
    @Nullable
    public final String changelog;
    public final String apkUrl;
    public final long apkSize;
    /** The APK's SHA-256 in lower-case hex, or null when the release only links to it. */
    @Nullable
    public final String sha256;
    /** Where to read the SHA-256 when the asset has no digest. */
    @Nullable
    public final String sha256Url;
    public final String pageUrl;

    public SonetaRelease(String version, int versionCode, @Nullable String changelog, String apkUrl, long apkSize,
                         @Nullable String sha256, @Nullable String sha256Url, String pageUrl) {
        this.version = version;
        this.versionCode = versionCode;
        this.changelog = changelog;
        this.apkUrl = apkUrl;
        this.apkSize = apkSize;
        this.sha256 = sha256;
        this.sha256Url = sha256Url;
        this.pageUrl = pageUrl;
    }

    /**
     * The name of the edition's APK in a release, or null for an edition this updater does not
     * know. The standard APK has the name the APK had before there were editions, the only one
     * Soneta 1.1.0's updater knows: 1.1.0 had Soneta Extended, but updates to the standard edition.
     */
    @Nullable
    public static String apkName(@Nullable String edition) {
        if (EDITION_STANDARD.equals(edition)) {
            return "Soneta.apk";
        } else if (EDITION_EXTENDED.equals(edition)) {
            return "Soneta-Extended.apk";
        }
        return null;
    }

    /**
     * The version code of a MAJOR.MINOR.PATCH version, as the root build.gradle computes it, or 0
     * for anything else.
     */
    public static int versionCode(@Nullable String version) {
        if (version == null) {
            return 0;
        }
        final Matcher m = VERSION.matcher(version);
        if (!m.matches()) {
            return 0;
        }
        final int major = Integer.parseInt(m.group(1));
        if (major < 1 || major > 200) {
            return 0;
        }
        return major * 1_000_000 + Integer.parseInt(m.group(2)) * 1_000 + Integer.parseInt(m.group(3));
    }

    /**
     * The newest release with the APK named apkName in the JSON array of
     * GET /repos/{owner}/{repo}/releases, or null.
     */
    @Nullable
    public static SonetaRelease newest(String releasesJson, String apkName) throws Exception {
        final JSONArray releases = new JSONArray(releasesJson);
        SonetaRelease newest = null;
        for (int i = 0; i < releases.length(); i++) {
            final SonetaRelease release = parse(releases.optJSONObject(i), apkName);
            if (release != null && (newest == null || release.versionCode > newest.versionCode)) {
                newest = release;
            }
        }
        return newest;
    }

    @Nullable
    static SonetaRelease parse(@Nullable JSONObject json, String apkName) {
        if (json == null || json.optBoolean("draft") || json.optBoolean("prerelease")) {
            return null;
        }
        final String tag = json.optString("tag_name", "");
        if (!tag.startsWith(TAG_PREFIX)) {
            return null;
        }
        final String version = tag.substring(TAG_PREFIX.length());
        final int versionCode = versionCode(version);
        if (versionCode == 0) {
            return null;
        }
        final JSONArray assets = json.optJSONArray("assets");
        if (assets == null) {
            return null;
        }
        final String sha256Name = apkName + ".sha256";
        String apkUrl = null;
        long apkSize = 0;
        String sha256 = null;
        String sha256Url = null;
        for (int i = 0; i < assets.length(); i++) {
            final JSONObject asset = assets.optJSONObject(i);
            if (asset == null) {
                continue;
            }
            final String name = asset.optString("name");
            final String url = asset.optString("browser_download_url", null);
            if (apkName.equals(name)) {
                apkUrl = url;
                apkSize = asset.optLong("size");
                sha256 = parseDigest(asset.optString("digest", null));
            } else if (sha256Name.equals(name)) {
                sha256Url = url;
            }
        }
        if (!isHttps(apkUrl) || sha256 == null && !isHttps(sha256Url)) {
            return null;
        }
        if (!isHttps(sha256Url)) {
            sha256Url = null;
        }
        return new SonetaRelease(version, versionCode, cleanChangelog(json.optString("body", null)), apkUrl, apkSize,
            sha256, sha256Url, json.optString("html_url", ""));
    }

    private static boolean isHttps(@Nullable String url) {
        return url != null && url.startsWith("https://");
    }

    /** The hex of a GitHub asset digest such as "sha256:8e5e…", or null. */
    @Nullable
    static String parseDigest(@Nullable String digest) {
        if (digest == null || !digest.startsWith("sha256:")) {
            return null;
        }
        return parseSha256(digest.substring("sha256:".length()));
    }

    /** The hash in the output of sha256sum ("8e5e…  Soneta.apk"), or null. */
    @Nullable
    public static String parseSha256(@Nullable String text) {
        if (text == null) {
            return null;
        }
        final String trimmed = text.trim();
        final int space = indexOfWhitespace(trimmed);
        final String hash = (space < 0 ? trimmed : trimmed.substring(0, space)).toLowerCase(Locale.US);
        return SHA256.matcher(hash).matches() ? hash : null;
    }

    private static int indexOfWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The release notes as plain text for the update sheet. GitHub's generated notes are Markdown
     * meant for developers: headings lose their #, list items become bullets, pull request links and
     * authors go, and so do the "New Contributors" section and the "Full Changelog" link.
     */
    @Nullable
    static String cleanChangelog(@Nullable String body) {
        if (body == null) {
            return null;
        }
        final StringBuilder out = new StringBuilder();
        boolean skippingSection = false;
        for (String raw : body.replace("\r", "").split("\n")) {
            String line = raw.trim();
            if (line.startsWith("#")) {
                final String heading = line.replaceFirst("^#+\\s*", "");
                skippingSection = heading.equalsIgnoreCase("New Contributors");
                if (skippingSection || heading.isEmpty()) {
                    continue;
                }
                line = heading;
            } else if (skippingSection) {
                continue;
            } else if (line.startsWith("**Full Changelog**")) {
                continue;
            } else if (line.startsWith("* ") || line.startsWith("- ")) {
                line = "• " + PULL_REQUEST_TAIL.matcher(line.substring(2).trim()).replaceFirst("");
            }
            line = line.replace("**", "");
            if (line.isEmpty() && (out.length() == 0 || out.toString().endsWith("\n\n"))) {
                continue;
            }
            out.append(line).append('\n');
        }
        String text = out.toString().trim();
        if (text.length() > MAX_CHANGELOG_LENGTH) {
            text = text.substring(0, MAX_CHANGELOG_LENGTH).trim() + "…";
        }
        return text.isEmpty() ? null : text;
    }
}
