package org.telegram.messenger.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class SonetaReleaseTest {

    private static final String HASH = "8e5e7169c73edab7e51e9f82fc0177f8e4508d478ead8e43a1d9c11a49b60013";

    private static final String EXTENDED_HASH = "1f4dcd5c1b0ef2a1f7c3ab0a3f8d0fbbb0f1cf3c25f1be6c3c4b7b1d57b6c0de";
    private static final String APK = SonetaRelease.apkName(SonetaRelease.EDITION_STANDARD);

    private static JSONObject asset(String tag, String name, long size, String hash) throws Exception {
        final JSONObject apk = new JSONObject()
            .put("name", name)
            .put("size", size)
            .put("browser_download_url", "https://github.com/soneta-social/android/releases/download/" + tag + "/" + name);
        if (hash != null) {
            apk.put("digest", "sha256:" + hash);
        }
        return apk;
    }

    private static JSONObject release(String tag, boolean withDigest, boolean withShaFile) throws Exception {
        final JSONArray assets = new JSONArray();
        assets.put(asset(tag, "Soneta.apk", 97241437L, withDigest ? HASH : null));
        if (withShaFile) {
            assets.put(new JSONObject()
                .put("name", "Soneta.apk.sha256")
                .put("browser_download_url", "https://github.com/soneta-social/android/releases/download/" + tag + "/Soneta.apk.sha256"));
        }
        return new JSONObject()
            .put("tag_name", tag)
            .put("draft", false)
            .put("prerelease", false)
            .put("html_url", "https://github.com/soneta-social/android/releases/tag/" + tag)
            .put("body", "## What's Changed\n* Add ghost mode by @someone in https://github.com/soneta-social/android/pull/3\n")
            .put("assets", assets);
    }

    @Test
    public void versionCodeMatchesTheBuild() {
        assertEquals(1_000_000, SonetaRelease.versionCode("1.0.0"));
        assertEquals(1_002_003, SonetaRelease.versionCode("1.2.3"));
        assertEquals(200_999_999, SonetaRelease.versionCode("200.999.999"));
        assertEquals(0, SonetaRelease.versionCode("0.1.0"));
        assertEquals(0, SonetaRelease.versionCode("201.0.0"));
        assertEquals(0, SonetaRelease.versionCode("1.2"));
        assertEquals(0, SonetaRelease.versionCode("1.2.3-beta"));
        assertEquals(0, SonetaRelease.versionCode(null));
    }

    @Test
    public void picksTheNewestApkRelease() throws Exception {
        final JSONArray releases = new JSONArray()
            .put(release("apk-v1.1.0", true, true))
            .put(release("play-v1.5.0", true, true))
            .put(release("apk-v1.10.0", true, true))
            .put(release("apk-v1.2.0", true, true).put("draft", true))
            .put(release("apk-v1.3.0", true, true).put("prerelease", true))
            .put(release("apk-v1.0.0", true, true));
        final SonetaRelease newest = SonetaRelease.newest(releases.toString(), APK);
        assertNotNull(newest);
        assertEquals("1.10.0", newest.version);
        assertEquals(1_010_000, newest.versionCode);
        assertEquals(HASH, newest.sha256);
        assertEquals(97241437L, newest.apkSize);
        assertEquals("https://github.com/soneta-social/android/releases/download/apk-v1.10.0/Soneta.apk", newest.apkUrl);
    }

    @Test
    public void noApkReleaseMeansNoUpdate() throws Exception {
        assertNull(SonetaRelease.newest("[]", APK));
        assertNull(SonetaRelease.newest(new JSONArray().put(release("play-v1.1.0", true, true)).toString(), APK));
        final JSONObject noApk = release("apk-v1.1.0", true, true).put("assets", new JSONArray());
        assertNull(SonetaRelease.newest(new JSONArray().put(noApk).toString(), APK));
    }

    @Test
    public void eachEditionTakesItsOwnApk() throws Exception {
        assertEquals("Soneta.apk", SonetaRelease.apkName(SonetaRelease.EDITION_STANDARD));
        assertEquals("Soneta-Extended.apk", SonetaRelease.apkName(SonetaRelease.EDITION_EXTENDED));
        assertNull(SonetaRelease.apkName(null));
        assertNull(SonetaRelease.apkName("Extended"));

        final String extended = SonetaRelease.apkName(SonetaRelease.EDITION_EXTENDED);
        final JSONObject both = release("apk-v1.2.0", true, true);
        both.getJSONArray("assets")
            .put(asset("apk-v1.2.0", extended, 98000000L, EXTENDED_HASH))
            .put(new JSONObject()
                .put("name", extended + ".sha256")
                .put("browser_download_url", "https://github.com/soneta-social/android/releases/download/apk-v1.2.0/" + extended + ".sha256"));

        final SonetaRelease standardRelease = SonetaRelease.parse(both, APK);
        assertNotNull(standardRelease);
        assertEquals("https://github.com/soneta-social/android/releases/download/apk-v1.2.0/Soneta.apk", standardRelease.apkUrl);
        assertEquals(HASH, standardRelease.sha256);
        assertEquals("https://github.com/soneta-social/android/releases/download/apk-v1.2.0/Soneta.apk.sha256", standardRelease.sha256Url);

        final SonetaRelease extendedRelease = SonetaRelease.parse(both, extended);
        assertNotNull(extendedRelease);
        assertEquals("https://github.com/soneta-social/android/releases/download/apk-v1.2.0/Soneta-Extended.apk", extendedRelease.apkUrl);
        assertEquals(EXTENDED_HASH, extendedRelease.sha256);
        assertEquals(98000000L, extendedRelease.apkSize);
        assertEquals("https://github.com/soneta-social/android/releases/download/apk-v1.2.0/Soneta-Extended.apk.sha256", extendedRelease.sha256Url);

        // A release with Soneta.apk only, as 1.1.0 and older are: the Extended APK skips it.
        final JSONArray releases = new JSONArray().put(release("apk-v1.3.0", true, true)).put(both);
        assertEquals("1.2.0", SonetaRelease.newest(releases.toString(), extended).version);
        assertEquals("1.3.0", SonetaRelease.newest(releases.toString(), APK).version);
    }

    @Test
    public void needsAWayToVerifyTheApk() throws Exception {
        assertNull(SonetaRelease.parse(release("apk-v1.1.0", false, false), APK));

        final SonetaRelease fromFile = SonetaRelease.parse(release("apk-v1.1.0", false, true), APK);
        assertNotNull(fromFile);
        assertNull(fromFile.sha256);
        assertEquals("https://github.com/soneta-social/android/releases/download/apk-v1.1.0/Soneta.apk.sha256", fromFile.sha256Url);
    }

    @Test
    public void refusesPlainHttp() throws Exception {
        final JSONObject json = release("apk-v1.1.0", true, false);
        json.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "http://example.com/Soneta.apk");
        assertNull(SonetaRelease.parse(json, APK));
    }

    @Test
    public void parsesHashes() {
        assertEquals(HASH, SonetaRelease.parseSha256(HASH + "  Soneta.apk\n"));
        assertEquals(HASH, SonetaRelease.parseSha256(HASH.toUpperCase()));
        assertNull(SonetaRelease.parseSha256("not a hash  Soneta.apk"));
        assertNull(SonetaRelease.parseSha256(HASH.substring(1)));
        assertEquals(HASH, SonetaRelease.parseDigest("sha256:" + HASH));
        assertNull(SonetaRelease.parseDigest("sha1:" + HASH));
        assertNull(SonetaRelease.parseDigest(null));
    }

    @Test
    public void cleansGeneratedNotes() {
        final String body = "## What's Changed\r\n"
            + "* Rebrand the app as Soneta by @mobneo in https://github.com/soneta-social/android/pull/1\r\n"
            + "* Add **ghost mode** by @mobneo in https://github.com/soneta-social/android/pull/3\r\n"
            + "\r\n"
            + "## New Contributors\r\n"
            + "* @mobneo made their first contribution in https://github.com/soneta-social/android/pull/1\r\n"
            + "\r\n"
            + "**Full Changelog**: https://github.com/soneta-social/android/commits/apk-v1.0.0";
        assertEquals("What's Changed\n• Rebrand the app as Soneta\n• Add ghost mode", SonetaRelease.cleanChangelog(body));
    }

    @Test
    public void keepsHandWrittenNotes() {
        assertEquals("Faster chat list.\n\n• Fixed ghost mode in groups",
            SonetaRelease.cleanChangelog("Faster chat list.\n\n\n- Fixed ghost mode in groups\n"));
        assertNull(SonetaRelease.cleanChangelog(""));
        assertNull(SonetaRelease.cleanChangelog(null));
    }
}
