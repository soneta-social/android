package org.telegram.messenger.extended;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class SonetaReleaseTest {

    private static final String HASH = "8e5e7169c73edab7e51e9f82fc0177f8e4508d478ead8e43a1d9c11a49b60013";

    private static JSONObject release(String tag, boolean withDigest, boolean withShaFile) throws Exception {
        final JSONArray assets = new JSONArray();
        final JSONObject apk = new JSONObject()
            .put("name", "Soneta.apk")
            .put("size", 97241437L)
            .put("browser_download_url", "https://github.com/soneta-social/android/releases/download/" + tag + "/Soneta.apk");
        if (withDigest) {
            apk.put("digest", "sha256:" + HASH);
        }
        assets.put(apk);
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
        final SonetaRelease newest = SonetaRelease.newest(releases.toString());
        assertNotNull(newest);
        assertEquals("1.10.0", newest.version);
        assertEquals(1_010_000, newest.versionCode);
        assertEquals(HASH, newest.sha256);
        assertEquals(97241437L, newest.apkSize);
        assertEquals("https://github.com/soneta-social/android/releases/download/apk-v1.10.0/Soneta.apk", newest.apkUrl);
    }

    @Test
    public void noApkReleaseMeansNoUpdate() throws Exception {
        assertNull(SonetaRelease.newest("[]"));
        assertNull(SonetaRelease.newest(new JSONArray().put(release("play-v1.1.0", true, true)).toString()));
        final JSONObject noApk = release("apk-v1.1.0", true, true).put("assets", new JSONArray());
        assertNull(SonetaRelease.newest(new JSONArray().put(noApk).toString()));
    }

    @Test
    public void needsAWayToVerifyTheApk() throws Exception {
        assertNull(SonetaRelease.parse(release("apk-v1.1.0", false, false)));

        final SonetaRelease fromFile = SonetaRelease.parse(release("apk-v1.1.0", false, true));
        assertNotNull(fromFile);
        assertNull(fromFile.sha256);
        assertEquals("https://github.com/soneta-social/android/releases/download/apk-v1.1.0/Soneta.apk.sha256", fromFile.sha256Url);
    }

    @Test
    public void refusesPlainHttp() throws Exception {
        final JSONObject json = release("apk-v1.1.0", true, false);
        json.getJSONArray("assets").getJSONObject(0).put("browser_download_url", "http://example.com/Soneta.apk");
        assertNull(SonetaRelease.parse(json));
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
