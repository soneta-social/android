package org.telegram.messenger;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.SystemClock;

import androidx.annotation.NonNull;

import org.telegram.tgnet.ConnectionsManager;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.ProxyListActivity;
import org.telegram.utils.proxy.ProxySettings;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Connects through a public MTProto proxy when Telegram cannot be reached directly, for users in
 * countries that block it, and moves to the next proxy when the one in use stops working.
 *
 * <ul>
 * <li>Telegram counts as unreachable when the selected account stays "connecting" for
 * {@link #UNREACHABLE_DELAY} with the network up, the app in the foreground and no proxy on.
 * <li>The proxies come from {@link ProxyFallbackList}: downloaded from the proxy-list branch, which
 * a workflow refreshes hourly, cached, and bundled in the APK for a first launch.
 * <li>A logged-in account has an auth key, so tgnet can ping a batch of proxies at once and the fastest
 * wins. Without one (a fresh install) tgnet cannot ping through a proxy, so each one is switched on
 * in turn until the connection comes up.
 * <li>The proxy in use is added to the proxy list, marked as automatic; the next one replaces it.
 * A proxy the user picks or adds is never touched, and turning ours off stops the fallback until the
 * app restarts. The proxy sponsor's channel is not shown for ours (MessagesController).
 * <li>Now and then, and when the network changes, {@link TelegramDirectProbe} checks whether
 * Telegram answers directly; if it does, the proxy goes. If the direct connection fails all the same,
 * the proxy comes back and the checks back off.
 * </ul>
 *
 * Everything but the downloads and probes runs on the main thread.
 */
public final class ProxyFallbackController implements NotificationCenter.NotificationCenterDelegate {

    private static final String[] LIST_URLS = {
        "https://raw.githubusercontent.com/soneta-social/android/proxy-list/proxies.txt",
        "https://cdn.jsdelivr.net/gh/soneta-social/android@proxy-list/proxies.txt",
    };
    private static final String LIST_ASSET = "soneta_proxies.txt";
    private static final int MAX_LIST_BYTES = 256 * 1024;
    private static final int DOWNLOAD_TIMEOUT_MS = 10_000;

    /** How long "connecting" lasts before Telegram counts as unreachable. */
    private static final long UNREACHABLE_DELAY = 12_000;
    /** How long "connecting to proxy" lasts before our proxy counts as dead. */
    private static final long PROXY_DEAD_DELAY = 15_000;
    /** How long a proxy switched on without an auth key gets to connect. */
    private static final long TRY_TIMEOUT = 15_000;
    /** How long a batch of pings may take; and how long to wait for more once one has answered. */
    private static final long CHECK_TIMEOUT = 15_000;
    private static final long CHECK_SETTLE = 1_500;
    private static final int CHECK_BATCH = 8;
    /** How many proxies are connected to at once to weed out the dead ones, and for how long. */
    private static final int CONNECT_BATCH = 16;
    private static final int CONNECT_TIMEOUT_MS = 4_000;
    /** A proxy that failed is skipped this long, unless the network changes. */
    private static final long FAILED_COOLDOWN = 30 * 60_000L;
    /** When every proxy has failed, the search starts over after this. */
    private static final long EXHAUSTED_RETRY_DELAY = 60_000;
    private static final long LIST_MAX_AGE = 60 * 60_000L;
    private static final long LIST_RETRY_DELAY = 60_000;
    /** The direct connection is probed this often while a proxy is in use, doubling on each false hope. */
    private static final long PROBE_INTERVAL_MIN = 30 * 60_000L;
    private static final long PROBE_INTERVAL_MAX = 24 * 60 * 60_000L;
    private static final long PROBE_TICK = 5 * 60_000L;
    private static final long PROBE_MIN_GAP = 60_000;

    private static final String PREFS = "proxy_fallback";

    private static volatile ProxyFallbackController instance;

    private final SharedPreferences preferences;
    private final DispatchQueue queue = new DispatchQueue("proxyFallback");

    private boolean enabled;
    /** Our proxy, while it is (meant to be) in use; read by MessagesController off the main thread. */
    private volatile ProxyFallbackList.Entry active;
    /** Whether we added {@link #active} to the user's proxy list, so that we remove it after. */
    private boolean activeAdded;
    /** A proxy of ours left in the list once the user moved off it; removed at the next switch. */
    private ProxyFallbackList.Entry orphan;
    private ProxyFallbackList.Entry lastGood;
    private long probeInterval;

    private List<ProxyFallbackList.Entry> list;
    private long listTime;
    private boolean fetching;
    private long lastFetchAttempt;
    private final Map<ProxyFallbackList.Entry, Long> failedAt = new HashMap<>();

    /** The user switched our proxy off: leave the connection alone until the app restarts. */
    private boolean suppressed;
    private boolean searching;
    private int searchId;
    /** The proxy switched on to see if it connects, when there is no auth key to ping with. */
    private ProxyFallbackList.Entry trying;
    private boolean waitingForList;
    /** Proxies that accepted a connection, to be switched on in turn. */
    private final List<ProxyFallbackList.Entry> openProxies = new ArrayList<>();
    /** tgnet could not ping in this search, so proxies are switched on one by one. */
    private boolean pingsUnanswered;
    private boolean announceWhenConnected;
    private boolean announcePending;
    /** When the proxy was dropped because the direct probe answered; 0 otherwise. */
    private long directTrialAt;
    private long lastProbeAt;
    private boolean probing;
    private String networkId;

    private final Runnable stuckCheck = this::onStuck;
    private Runnable searchTimeout;
    private final Runnable probeTick = new Runnable() {
        @Override
        public void run() {
            onProbeTick();
            AndroidUtilities.runOnUIThread(this, PROBE_TICK);
        }
    };

    private ProxyFallbackController() {
        preferences = ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        enabled = preferences.getBoolean("enabled", true);
        active = ProxyFallbackList.parseLink(preferences.getString("active", null));
        activeAdded = preferences.getBoolean("active_added", false);
        orphan = ProxyFallbackList.parseLink(preferences.getString("orphan", null));
        lastGood = ProxyFallbackList.parseLink(preferences.getString("last_good", null));
        probeInterval = preferences.getLong("probe_interval", PROBE_INTERVAL_MIN);
    }

    /** Starts watching the connection; ApplicationLoader calls it once, on the main thread. */
    public static void init() {
        if (instance != null) {
            return;
        }
        ProxyFallbackController controller = new ProxyFallbackController();
        instance = controller;
        controller.start();
    }

    /** Whether the proxy in use is one the fallback picked. Any thread. */
    public static boolean isAutoProxyActive() {
        ProxyFallbackController controller = instance;
        ProxyFallbackList.Entry entry = controller != null ? controller.active : null;
        if (entry == null) {
            return false;
        }
        SharedPreferences main = MessagesController.getGlobalMainSettings();
        return main.getBoolean("proxy_enabled", false) && entry.equals(entryOf(ProxySettings.fromSharedPreferences(main)));
    }

    /** Whether this proxy of the list is the one the fallback picked. */
    public static boolean isAutoProxy(SharedConfig.ProxyInfo info) {
        ProxyFallbackController controller = instance;
        return controller != null && controller.active != null && info != null && controller.active.equals(entryOf(info.settings));
    }

    public static boolean isEnabled() {
        ProxyFallbackController controller = instance;
        return controller != null && controller.enabled;
    }

    public static void setEnabled(boolean enabled) {
        ProxyFallbackController controller = instance;
        if (controller != null) {
            controller.setEnabledInternal(enabled);
        }
    }

    private void start() {
        SharedConfig.loadProxyList();
        if (active != null && !isOursCurrent()) {
            releaseActive();
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            NotificationCenter.getInstance(a).addObserver(this, NotificationCenter.didUpdateConnectionState);
        }
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxySettingsChanged);
        watchNetwork();
        AndroidUtilities.runOnUIThread(probeTick, PROBE_TICK);
        // tgnet starts out connecting and reports only changes, so look once it is up; this runs
        // from Application.onCreate, before the accounts are.
        AndroidUtilities.runOnUIThread(() -> onConnectionState(connectionState()), 2000);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.didUpdateConnectionState) {
            if (account == UserConfig.selectedAccount) {
                onConnectionState(connectionState());
            }
        } else if (id == NotificationCenter.proxySettingsChanged) {
            syncActive();
        }
    }

    // region Detection

    private void onConnectionState(int state) {
        AndroidUtilities.cancelRunOnUIThread(stuckCheck);
        syncActive();
        if (!enabled) {
            return;
        }
        if (state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating) {
            if (searching && trying != null && isOursCurrent()) {
                finishSearch();
            } else if (searching && !SharedConfig.isProxyEnabled()) {
                // Telegram came back on its own while proxies were being pinged.
                abortSearch();
            }
            if (!SharedConfig.isProxyEnabled() && directTrialAt != 0) {
                directTrialAt = 0;
                probeInterval = PROBE_INTERVAL_MIN;
                save();
            }
            if (announcePending && isOursCurrent()) {
                announce();
            }
            return;
        }
        if (searching) {
            return;
        }
        if (state == ConnectionsManager.ConnectionStateConnecting && !SharedConfig.isProxyEnabled() && !suppressed) {
            AndroidUtilities.runOnUIThread(stuckCheck, UNREACHABLE_DELAY);
        } else if (state == ConnectionsManager.ConnectionStateConnectingToProxy && isOursCurrent()) {
            AndroidUtilities.runOnUIThread(stuckCheck, PROXY_DEAD_DELAY);
        }
    }

    private void onStuck() {
        syncActive();
        if (!enabled || searching || !ApplicationLoader.isNetworkOnline()) {
            return;
        }
        int state = connectionState();
        boolean blocked = state == ConnectionsManager.ConnectionStateConnecting && !SharedConfig.isProxyEnabled() && !suppressed;
        boolean dead = state == ConnectionsManager.ConnectionStateConnectingToProxy && isOursCurrent();
        if (!blocked && !dead) {
            return;
        }
        if (ApplicationLoader.mainInterfacePaused) {
            // tgnet holds back in the background; look again later rather than judge it now.
            AndroidUtilities.runOnUIThread(stuckCheck, UNREACHABLE_DELAY);
            return;
        }
        if (dead) {
            FileLog.d("proxy fallback: " + active.host + " stopped working");
            failedAt.put(active, System.currentTimeMillis());
            startSearch(false);
        } else {
            boolean afterTrial = directTrialAt != 0;
            if (afterTrial) {
                // The probe answered, but tgnet could not connect directly: probe less often.
                probeInterval = Math.min(probeInterval * 2, PROBE_INTERVAL_MAX);
                directTrialAt = 0;
                save();
            }
            FileLog.d("proxy fallback: Telegram is unreachable");
            startSearch(!afterTrial);
        }
    }

    // endregion

    // region Search

    private void startSearch(boolean announce) {
        searching = true;
        searchId++;
        trying = null;
        openProxies.clear();
        pingsUnanswered = false;
        announceWhenConnected = announce;
        loadList();
        refreshList(false);
        searchNext();
    }

    private void searchNext() {
        if (!searching) {
            return;
        }
        List<ProxyFallbackList.Entry> candidates = ProxyFallbackList.candidates(list, lastGood, recentlyFailed());
        if (candidates.isEmpty()) {
            if (fetching) {
                waitingForList = true;
                return;
            }
            // Every proxy has failed: start over in a while, with whatever list there is by then.
            FileLog.d("proxy fallback: no proxy works");
            failedAt.clear();
            endSearch();
            refreshList(true);
            AndroidUtilities.runOnUIThread(stuckCheck, EXHAUSTED_RETRY_DELAY);
            return;
        }
        if (!pingsUnanswered && UserConfig.getInstance(UserConfig.selectedAccount).isClientActivated()) {
            pingBatch(candidates.subList(0, Math.min(CHECK_BATCH, candidates.size())));
            return;
        }
        while (!openProxies.isEmpty()) {
            ProxyFallbackList.Entry entry = openProxies.remove(0);
            if (candidates.contains(entry)) {
                tryNext(entry);
                return;
            }
        }
        // Switching a proxy on costs up to TRY_TIMEOUT, so first drop those that refuse connections.
        final int id = searchId;
        final List<ProxyFallbackList.Entry> batch = new ArrayList<>(candidates.subList(0, Math.min(CONNECT_BATCH, candidates.size())));
        queue.postRunnable(() -> {
            List<ProxyFallbackList.Entry> open = connectable(batch);
            AndroidUtilities.runOnUIThread(() -> {
                if (id != searchId || !searching) {
                    return;
                }
                long now = System.currentTimeMillis();
                for (ProxyFallbackList.Entry entry : batch) {
                    if (!open.contains(entry)) {
                        failedAt.put(entry, now);
                    }
                }
                openProxies.addAll(open);
                searchNext();
            });
        });
    }

    /** The proxies of the batch that accept a TCP connection, quickest first. Blocking. */
    private static List<ProxyFallbackList.Entry> connectable(List<ProxyFallbackList.Entry> batch) {
        ExecutorService executor = Executors.newFixedThreadPool(batch.size());
        try {
            List<Future<Long>> times = new ArrayList<>();
            for (ProxyFallbackList.Entry entry : batch) {
                times.add(executor.submit(() -> {
                    long start = SystemClock.elapsedRealtime();
                    try (Socket socket = new Socket()) {
                        socket.connect(new InetSocketAddress(entry.host, entry.port), CONNECT_TIMEOUT_MS);
                        return SystemClock.elapsedRealtime() - start;
                    } catch (Exception e) {
                        return -1L;
                    }
                }));
            }
            Map<ProxyFallbackList.Entry, Long> open = new HashMap<>();
            for (int i = 0; i < batch.size(); i++) {
                try {
                    long time = times.get(i).get(CONNECT_TIMEOUT_MS * 2L, TimeUnit.MILLISECONDS);
                    if (time >= 0) {
                        open.put(batch.get(i), time);
                    }
                } catch (Exception ignore) {
                }
            }
            List<ProxyFallbackList.Entry> result = new ArrayList<>(open.keySet());
            Collections.sort(result, (a, b) -> Long.compare(open.get(a), open.get(b)));
            return result;
        } finally {
            executor.shutdownNow();
        }
    }

    /** Pings a batch through tgnet and switches to the fastest proxy that answers. */
    private void pingBatch(List<ProxyFallbackList.Entry> batch) {
        final int id = searchId;
        final Map<ProxyFallbackList.Entry, Long> pings = new HashMap<>();
        final boolean[] answered = {false};
        final Runnable[] finish = new Runnable[1];
        finish[0] = () -> {
            if (id != searchId || !searching) {
                return;
            }
            searchId++;
            cancelSearchTimeout();
            if (pings.isEmpty()) {
                // Not even a failure came back: tgnet cannot ping without a working temporary key,
                // which it would have to get over the blocked connection. Switch proxies on instead.
                FileLog.d("proxy fallback: pings get no answer, trying proxies one by one");
                pingsUnanswered = true;
                searchNext();
                return;
            }
            ProxyFallbackList.Entry best = null;
            long bestPing = Long.MAX_VALUE;
            long now = System.currentTimeMillis();
            for (ProxyFallbackList.Entry entry : batch) {
                Long ping = pings.get(entry);
                if (ping == null || ping < 0) {
                    failedAt.put(entry, now);
                } else if (ping < bestPing) {
                    best = entry;
                    bestPing = ping;
                }
            }
            if (best != null) {
                FileLog.d("proxy fallback: switching to " + best.host + ", ping " + bestPing);
                apply(best);
                finishSearch();
            } else {
                searchNext();
            }
        };
        setSearchTimeout(finish[0], CHECK_TIMEOUT);
        ConnectionsManager connectionsManager = ConnectionsManager.getInstance(UserConfig.selectedAccount);
        for (ProxyFallbackList.Entry entry : batch) {
            connectionsManager.checkProxy(settingsOf(entry), time -> AndroidUtilities.runOnUIThread(() -> {
                if (id != searchId || pings.containsKey(entry)) {
                    return;
                }
                pings.put(entry, time);
                if (pings.size() == batch.size()) {
                    finish[0].run();
                } else if (time >= 0 && !answered[0]) {
                    // The first answer: give the others a moment to beat it.
                    answered[0] = true;
                    setSearchTimeout(finish[0], CHECK_SETTLE);
                }
            }));
        }
    }

    /** Switches a proxy on and waits for the connection; onConnectionState ends the wait. */
    private void tryNext(ProxyFallbackList.Entry entry) {
        final int id = searchId;
        trying = entry;
        FileLog.d("proxy fallback: trying " + entry.host);
        apply(entry);
        setSearchTimeout(() -> {
            if (id != searchId || !searching || trying != entry) {
                return;
            }
            failedAt.put(entry, System.currentTimeMillis());
            trying = null;
            searchNext();
        }, TRY_TIMEOUT);
    }

    private void finishSearch() {
        lastGood = active;
        save();
        endSearch();
        if (announceWhenConnected) {
            announcePending = true;
            if (isConnected()) {
                announce();
            }
        }
    }

    private void abortSearch() {
        if (searching) {
            endSearch();
        }
    }

    private void endSearch() {
        searching = false;
        searchId++;
        trying = null;
        openProxies.clear();
        waitingForList = false;
        cancelSearchTimeout();
    }

    private void setSearchTimeout(Runnable runnable, long delay) {
        cancelSearchTimeout();
        searchTimeout = runnable;
        AndroidUtilities.runOnUIThread(runnable, delay);
    }

    private void cancelSearchTimeout() {
        if (searchTimeout != null) {
            AndroidUtilities.cancelRunOnUIThread(searchTimeout);
            searchTimeout = null;
        }
    }

    private Set<ProxyFallbackList.Entry> recentlyFailed() {
        Set<ProxyFallbackList.Entry> result = new HashSet<>();
        long now = System.currentTimeMillis();
        for (Map.Entry<ProxyFallbackList.Entry, Long> failure : failedAt.entrySet()) {
            if (now - failure.getValue() < FAILED_COOLDOWN) {
                result.add(failure.getKey());
            }
        }
        return result;
    }

    // endregion

    // region Switching

    /** Switches the connection to this proxy, putting it in the proxy list in place of our last one. */
    private void apply(ProxyFallbackList.Entry entry) {
        SharedConfig.loadProxyList();
        ProxySettings settings = settingsOf(entry);
        SharedConfig.ProxyInfo previous = active != null && activeAdded && !active.equals(entry) ? findInfo(active) : null;
        SharedConfig.ProxyInfo info = findInfo(entry);
        boolean added;
        if (info != null) {
            added = entry.equals(active) && activeAdded;
        } else {
            info = SharedConfig.addProxy(new SharedConfig.ProxyInfo(settings));
            added = true;
        }
        // Set before tgnet is told, so that the promo check it starts already sees the proxy as ours.
        active = entry;
        activeAdded = added;
        SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
        editor.putBoolean("proxy_enabled", true);
        settings.toSharedPreferences(editor);
        editor.apply();
        SharedConfig.currentProxy = info;
        ConnectionsManager.setProxySettings(true, settings);
        if (previous != null) {
            SharedConfig.deleteProxy(previous);
        }
        removeOrphan();
        save();
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
    }

    /** Drops our proxy and goes back to a direct connection. */
    private void dropActive() {
        if (!isOursCurrent()) {
            releaseActive();
            return;
        }
        ProxyFallbackList.Entry entry = active;
        boolean added = activeAdded;
        active = null;
        activeAdded = false;
        announcePending = false;
        SharedPreferences.Editor editor = MessagesController.getGlobalMainSettings().edit();
        editor.putBoolean("proxy_enabled", false);
        editor.apply();
        ConnectionsManager.setProxySettings(false, null);
        if (added) {
            SharedConfig.ProxyInfo info = findInfo(entry);
            if (info != null) {
                SharedConfig.deleteProxy(info);
            }
        }
        save();
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged);
    }

    /**
     * Notices that the proxy in use is no longer ours: the user switched it off or picked another
     * one, or the proxy rotation moved on.
     */
    private void syncActive() {
        if (active == null || isOursCurrent()) {
            return;
        }
        if (!MessagesController.getGlobalMainSettings().getBoolean("proxy_enabled", false)) {
            FileLog.d("proxy fallback: turned off by the user");
            suppressed = true;
        }
        abortSearch();
        releaseActive();
    }

    /** Forgets our proxy without touching the connection; the list keeps it until the next switch. */
    private void releaseActive() {
        if (activeAdded) {
            orphan = active;
        }
        active = null;
        activeAdded = false;
        announcePending = false;
        save();
    }

    private void removeOrphan() {
        if (orphan == null) {
            return;
        }
        SharedConfig.ProxyInfo info = findInfo(orphan);
        if (info != null && info != SharedConfig.currentProxy) {
            SharedConfig.deleteProxy(info);
        }
        orphan = null;
    }

    private void setEnabledInternal(boolean value) {
        if (enabled == value) {
            return;
        }
        enabled = value;
        save();
        if (value) {
            suppressed = false;
            onConnectionState(connectionState());
        } else {
            AndroidUtilities.cancelRunOnUIThread(stuckCheck);
            abortSearch();
            dropActive();
        }
    }

    private boolean isOursCurrent() {
        return active != null && SharedConfig.isProxyEnabled() && active.equals(entryOf(SharedConfig.currentProxy.settings));
    }

    // endregion

    // region Direct probe

    private void onProbeTick() {
        syncActive();
        if (active != null && !ApplicationLoader.mainInterfacePaused) {
            refreshList(false);
            if (System.currentTimeMillis() - lastProbeAt >= probeInterval) {
                probe();
            }
        }
    }

    private void watchNetwork() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return;
        }
        try {
            ConnectivityManager connectivityManager = (ConnectivityManager) ApplicationLoader.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            connectivityManager.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    String id = network.toString();
                    AndroidUtilities.runOnUIThread(() -> onNetwork(id));
                }
            });
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private void onNetwork(String id) {
        boolean changed = networkId != null && !networkId.equals(id);
        networkId = id;
        if (!changed) {
            return;
        }
        // Another network may block other proxies, or nothing at all.
        failedAt.clear();
        syncActive();
        if (active != null && enabled && System.currentTimeMillis() - lastProbeAt >= PROBE_MIN_GAP) {
            probe();
        }
    }

    private void probe() {
        if (probing || searching) {
            return;
        }
        probing = true;
        lastProbeAt = System.currentTimeMillis();
        queue.postRunnable(() -> {
            boolean reachable = TelegramDirectProbe.isReachable();
            AndroidUtilities.runOnUIThread(() -> {
                probing = false;
                syncActive();
                if (reachable && enabled && !searching && isOursCurrent()) {
                    FileLog.d("proxy fallback: Telegram answers directly, dropping the proxy");
                    directTrialAt = System.currentTimeMillis();
                    dropActive();
                }
            });
        });
    }

    // endregion

    // region List

    private void loadList() {
        if (list != null) {
            return;
        }
        list = ProxyFallbackList.parse(preferences.getString("list", null));
        listTime = preferences.getLong("list_time", 0);
        if (list.isEmpty()) {
            try (InputStream in = ApplicationLoader.applicationContext.getAssets().open(LIST_ASSET)) {
                list = ProxyFallbackList.parse(readText(in));
            } catch (Exception e) {
                FileLog.e(e);
            }
            listTime = 0;
        }
    }

    private void refreshList(boolean force) {
        long now = System.currentTimeMillis();
        if (fetching || now - lastFetchAttempt < LIST_RETRY_DELAY || !force && now - listTime < LIST_MAX_AGE) {
            return;
        }
        fetching = true;
        lastFetchAttempt = now;
        queue.postRunnable(() -> {
            String text = download();
            List<ProxyFallbackList.Entry> parsed = ProxyFallbackList.parse(text);
            AndroidUtilities.runOnUIThread(() -> {
                fetching = false;
                if (!parsed.isEmpty()) {
                    list = parsed;
                    listTime = System.currentTimeMillis();
                    preferences.edit().putString("list", text).putLong("list_time", listTime).apply();
                }
                if (waitingForList) {
                    waitingForList = false;
                    searchNext();
                }
            });
        });
    }

    private static String download() {
        for (String url : LIST_URLS) {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(DOWNLOAD_TIMEOUT_MS);
                connection.setReadTimeout(DOWNLOAD_TIMEOUT_MS);
                connection.setRequestProperty("User-Agent", "Soneta");
                if (connection.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    try (InputStream in = connection.getInputStream()) {
                        String text = readText(in);
                        if (text != null && text.contains("tg://proxy?")) {
                            return text;
                        }
                    }
                }
            } catch (Exception e) {
                FileLog.d("proxy fallback: cannot download " + url + ": " + e);
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
        return null;
    }

    private static String readText(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
            if (out.size() > MAX_LIST_BYTES) {
                return null;
            }
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    // endregion

    // region Helpers

    private void announce() {
        announcePending = false;
        BaseFragment fragment = LaunchActivity.getSafeLastFragment();
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.chats_infotip, getString(R.string.ProxyFallbackConnected),
                getString(R.string.Settings), () -> fragment.presentFragment(new ProxyListActivity())).show();
    }

    private void save() {
        preferences.edit()
                .putBoolean("enabled", enabled)
                .putString("active", active != null ? active.link() : null)
                .putBoolean("active_added", activeAdded)
                .putString("orphan", orphan != null ? orphan.link() : null)
                .putString("last_good", lastGood != null ? lastGood.link() : null)
                .putLong("probe_interval", probeInterval)
                .apply();
    }

    private static int connectionState() {
        return ConnectionsManager.getInstance(UserConfig.selectedAccount).getConnectionState();
    }

    private static boolean isConnected() {
        int state = connectionState();
        return state == ConnectionsManager.ConnectionStateConnected || state == ConnectionsManager.ConnectionStateUpdating;
    }

    private static SharedConfig.ProxyInfo findInfo(ProxyFallbackList.Entry entry) {
        for (SharedConfig.ProxyInfo info : SharedConfig.proxyList) {
            if (entry.equals(entryOf(info.settings))) {
                return info;
            }
        }
        return null;
    }

    static ProxyFallbackList.Entry entryOf(ProxySettings settings) {
        if (settings == null || settings.getType() != ProxySettings.Type.MTPROTO) {
            return null;
        }
        return new ProxyFallbackList.Entry(settings.getAddress().toLowerCase(Locale.ROOT), settings.getPort(), settings.getSecret().toLowerCase(Locale.ROOT));
    }

    static ProxySettings settingsOf(ProxyFallbackList.Entry entry) {
        return ProxySettings.builder()
                .setType(ProxySettings.Type.MTPROTO)
                .setAddress(entry.host)
                .setPort(entry.port)
                .setSecret(entry.secret)
                .build();
    }

    // endregion
}
