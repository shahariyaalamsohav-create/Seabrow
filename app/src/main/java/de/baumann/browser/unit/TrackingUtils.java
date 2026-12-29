package de.baumann.browser.unit;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;
import android.view.View;
import android.webkit.WebView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.util.Consumer;
import androidx.preference.PreferenceManager;
import androidx.webkit.ScriptHandler;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

import tech.xvanturing.freeproxy.R;
import de.baumann.browser.browser.ProfileList;
import de.baumann.browser.view.NinjaWebView;

public class TrackingUtils {

    private static final String[] REDIRECT_KEYS = {
            "url", "u", "q", "target", "dest", "destination", "redir", "redirect", "redirect_uri", "to", "link"
    };

    private static final String[] TRACKER_PREFIXES = {
            "utm_", "at_", "wtmc", "xtor", "mtm_", "pk_", "hsa_", "mc_", "vero_", "oly_", "wt_", "itm_", "ns_", "cmp_", "pf_rd_", "pd_rd_", "_trk"
    };

    private static final Set<String> TRACKER_KEYS = Set.of(
            "campaign", "source", "medium", "wt_mc", "icid", "ocid", "fbclid", "gclid", "gclsrc", "dclid",
            "wbraid", "gbraid", "msclkid", "twclid", "ttclid", "li_fat_id", "igshid", "igsh", "si", "feature",
            "yclid", "_openstat", "wickedid", "zanpid", "ref_src", "ref_url",
            "rdt", "share_id", "_hsenc", "_hsmi", "mkt_tok",
            "qid", "sr", "crid", "sprefix", "dib", "dib_tag", "keywords",
            "mkcid", "mkevt", "mkrid", "campid", "toolid", "customid"
    );

    private static boolean isTrackingFilterDisabled(@NonNull Context context, @NonNull String url) {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
        ProfileList listStandard = new ProfileList(context);
        String profile = sp.getString("profile", "profileStandard");
        if (listStandard.isWhite(url)) {
            profile = HelperUtils.domain(url);
        }
        return !sp.getBoolean(profile + "_tracking", true);
    }

    @NonNull
    public static String cleanIfEnabled(@NonNull NinjaWebView webView, @NonNull String urlToLoad) {
        if (webView.consumeSkipTrackingOnce() || isTrackingFilterDisabled(webView.getContext(), urlToLoad)) {
            return urlToLoad;
        }

        List<String> removed = new ArrayList<>();
        String cleanUrl = clean(urlToLoad, removed, 0);
        if (removed.isEmpty() || cleanUrl.equals(urlToLoad)) {
            return urlToLoad;
        }

        showUndoSnackbar(webView, () -> webView.loadUrlWithoutTrackingFilter(urlToLoad));
        return cleanUrl;
    }

    public static void shareWithTrackingCheck(@NonNull View anchorView,
                                              @NonNull String url,
                                              @NonNull Consumer<String> shareAction) {
        if (isTrackingFilterDisabled(anchorView.getContext(), url)) {
            shareAction.accept(url);
            return;
        }

        List<String> removed = new ArrayList<>();
        String cleanUrl = clean(url, removed, 0);
        if (removed.isEmpty() || cleanUrl.equals(url)) {
            shareAction.accept(url);
            return;
        }

        View parent = findValidParent(anchorView);
        if (parent == null) {
            shareAction.accept(cleanUrl);
            return;
        }

        final boolean[] undone = {false};

        Snackbar snackbar = Snackbar.make(parent, R.string.tracking, 1800)
                .setAction(android.R.string.cancel, v -> {
                    undone[0] = true;
                    shareAction.accept(url);
                })
                .addCallback(new Snackbar.Callback() {
                    @Override
                    public void onDismissed(Snackbar transientBottomBar, int event) {
                        if (!undone[0]) {
                            shareAction.accept(cleanUrl);
                        }
                    }
                });

        HelperUtils.makeSnackbarRound(snackbar);
        snackbar.show();
    }

    private static void showUndoSnackbar(@NonNull View view, @NonNull Runnable onUndo) {
        View parent = findValidParent(view);
        if (parent == null) return;

        Snackbar snackbar = Snackbar.make(parent, R.string.tracking, Snackbar.LENGTH_LONG)
                .setAction(android.R.string.cancel, v -> onUndo.run());
        HelperUtils.makeSnackbarRound(snackbar);
        snackbar.show();
    }

    @Nullable
    private static View findValidParent(@NonNull View view) {
        if (view.isAttachedToWindow() && view.getParent() != null) {
            return view;
        }
        Context ctx = view.getContext();
        while (ctx instanceof ContextWrapper) {
            if (ctx instanceof Activity) {
                return ((Activity) ctx).findViewById(android.R.id.content);
            }
            ctx = ((ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }

    @NonNull
    private static String clean(@Nullable String url, @NonNull List<String> removed, int depth) {
        if (url == null || depth > 3) {
            return url == null ? "" : url;
        }
        try {
            Uri uri = Uri.parse(url);
            if (uri.isOpaque()) return url;

            String scheme = uri.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return url;
            }

            String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
            String rawPath = uri.getEncodedPath();
            if (rawPath != null && host.contains("amazon.")) {
                int refIdx = rawPath.indexOf("/ref=");
                if (refIdx != -1) {
                    String cleanPath = rawPath.substring(0, refIdx);
                    uri = uri.buildUpon().encodedPath(cleanPath.isEmpty() ? "/" : cleanPath).build();
                    url = uri.toString();
                    removed.add("ref");
                }
            }

            String rawQuery = uri.getEncodedQuery();
            String rawFragment = uri.getEncodedFragment();
            if ((rawQuery == null || rawQuery.isEmpty()) && (rawFragment == null || rawFragment.isEmpty())) {
                return url;
            }

            String path = uri.getPath() != null ? uri.getPath().toLowerCase(Locale.ROOT) : "";

            boolean looksLikeRedirect = path.isEmpty() || path.equals("/")
                    || path.contains("url") || path.contains("redirect") || path.contains("redir")
                    || path.contains("out") || path.contains("away") || path.contains("exit")
                    || path.contains("click") || path.contains("track") || path.endsWith(".php")
                    || host.startsWith("l.") || host.startsWith("lm.") || host.startsWith("out.")
                    || host.startsWith("go.") || host.startsWith("click.") || host.startsWith("track.");

            if (looksLikeRedirect && rawQuery != null) {
                for (String key : REDIRECT_KEYS) {
                    String target = uri.getQueryParameter(key);
                    if (target != null && (target.startsWith("http://") || target.startsWith("https://"))) {
                        removed.add("redirect");
                        return clean(target, removed, depth + 1);
                    }
                }
            }

            int beforeCount = removed.size();

            StringBuilder cleanQuery = new StringBuilder();
            if (rawQuery != null && !rawQuery.isEmpty()) {
                for (String param : rawQuery.split("&")) {
                    if (param.isEmpty()) continue;
                    int eqIdx = param.indexOf('=');
                    String decodedKey = Uri.decode(eqIdx >= 0 ? param.substring(0, eqIdx) : param);

                    if (isTracker(decodedKey)) {
                        removed.add(decodedKey);
                    } else {
                        if (!TextUtils.isEmpty(cleanQuery)) cleanQuery.append('&');
                        cleanQuery.append(param);
                    }
                }
            }

            String cleanFragment = "";
            if (rawFragment != null && !rawFragment.isEmpty()) {
                if (rawFragment.contains("=")) {
                    StringBuilder fb = new StringBuilder();
                    for (String param : rawFragment.split("&")) {
                        if (param.isEmpty()) continue;
                        int eqIdx = param.indexOf('=');
                        String decodedKey = Uri.decode(eqIdx >= 0 ? param.substring(0, eqIdx) : param);

                        if (isTracker(decodedKey)) {
                            removed.add(decodedKey);
                        } else {
                            if (!TextUtils.isEmpty(fb)) fb.append('&');
                            fb.append(param);
                        }
                    }
                    if (!TextUtils.isEmpty(fb)) {
                        cleanFragment = "#" + fb;
                    }
                } else {
                    cleanFragment = "#" + rawFragment;
                }
            }

            if (removed.size() == beforeCount) return url;

            int queryStart = url.indexOf('?');
            int fragmentStart = url.indexOf('#');
            int endOfBase = (queryStart >= 0) ? queryStart : (fragmentStart >= 0 ? fragmentStart : url.length());
            String baseUrl = url.substring(0, endOfBase);

            return !TextUtils.isEmpty(cleanQuery)
                    ? baseUrl + "?" + cleanQuery + cleanFragment
                    : baseUrl + cleanFragment;
        } catch (Exception e) {
            return url;
        }
    }

    private static boolean isTracker(@NonNull String key) {
        String k = key.toLowerCase(Locale.ROOT);
        for (String prefix : TRACKER_PREFIXES) {
            if (k.startsWith(prefix)) return true;
        }
        return TRACKER_KEYS.contains(k);
    }

    public static class FingerprintProtector {

        private static final WeakHashMap<WebView, ScriptHandler> ACTIVE_HANDLERS = new WeakHashMap<>();

        private static final String FP_PROTECTION_JS = """
            (function() {
                if (window.__fossFpProtected) return;
                window.__fossFpProtected = true;
                try { Object.defineProperty(navigator, 'globalPrivacyControl', { get: () => true, configurable: true }); } catch (e) {}
                try { Object.defineProperty(navigator, 'doNotTrack', { get: () => "1", configurable: true }); } catch (e) {}
                try { Object.defineProperty(window, 'doNotTrack', { get: () => "1", configurable: true }); } catch (e) {}
            })();
        """;

        public static void updateWebViewProtection(@NonNull WebView view, boolean enabled) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                return;
            }

            ScriptHandler existingHandler = ACTIVE_HANDLERS.get(view);
            if (enabled) {
                if (existingHandler == null) {
                    ScriptHandler handler = WebViewCompat.addDocumentStartJavaScript(view, FP_PROTECTION_JS, Set.of("*"));
                    ACTIVE_HANDLERS.put(view, handler);
                }
            } else if (existingHandler != null) {
                existingHandler.remove();
                ACTIVE_HANDLERS.remove(view);
            }
        }

        public static void injectFallback(@NonNull WebView view, boolean enabled) {
            if (enabled && !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                view.evaluateJavascript(FP_PROTECTION_JS, null);
            }
        }
    }

    public static class WebRtcBlocker {

        private static final WeakHashMap<WebView, ScriptHandler> ACTIVE_HANDLERS = new WeakHashMap<>();

        private static final String WEBRTC_BLOCK_JS = """
            (function() {
                if (window.__sraWebRtcDisabled) return;
                window.__sraWebRtcDisabled = true;

                const disabledCtor = function() {
                    throw new DOMException("WebRTC is disabled.", "NotSupportedError");
                };

                ['RTCPeerConnection', 'webkitRTCPeerConnection', 'mozRTCPeerConnection', 'RTCDataChannel'].forEach(api => {
                    if (window[api]) {
                        try {
                            Object.defineProperty(window, api, {
                                value: disabledCtor,
                                writable: false,
                                configurable: false
                            });
                        } catch (e) {
                            try { window[api] = undefined; } catch (ignored) {}
                        }
                    }
                });

                if (navigator.mediaDevices && navigator.mediaDevices.enumerateDevices) {
                    try {
                        Object.defineProperty(navigator.mediaDevices, 'enumerateDevices', {
                            value: () => Promise.resolve([]),
                            writable: false,
                            configurable: false
                        });
                    } catch (e) {}
                }
            })();
        """;

        public static void setup(@NonNull WebView view) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                return;
            }
            if (!ACTIVE_HANDLERS.containsKey(view)) {
                ScriptHandler handler = WebViewCompat.addDocumentStartJavaScript(view, WEBRTC_BLOCK_JS, Set.of("*"));
                ACTIVE_HANDLERS.put(view, handler);
            }
        }

        public static void injectFallback(@NonNull WebView view) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                view.evaluateJavascript(WEBRTC_BLOCK_JS, null);
            }
        }
    }

    public static class ChromeObjectCompat {

        private static final WeakHashMap<WebView, ScriptHandler> ACTIVE_HANDLERS = new WeakHashMap<>();

        private static final String CHROME_COMPAT_JS = """
            (function() {
                try {
                    if (window.__sraChromeCompatApplied) return;
                    window.__sraChromeCompatApplied = true;
                    if (!/Chrome\\//.test(navigator.userAgent || '')) return;
                    if (typeof window.chrome === 'undefined') {
                        var nowSec = function() { return Date.now() / 1000; };
                        var nowMs = function() { return Date.now(); };
                        var chromeObj = {
                            app: {
                                isInstalled: false,
                                InstallState: { DISABLED: 'disabled', INSTALLED: 'installed', NOT_INSTALLED: 'not_installed' },
                                RunningState: { CANNOT_RUN: 'cannot_run', READY_TO_RUN: 'ready_to_run', RUNNING: 'running' },
                                getDetails: function() { return null; },
                                getIsInstalled: function() { return false; },
                                installState: function() { return 'not_installed'; },
                                runningState: function() { return 'cannot_run'; }
                            },
                            csi: function() {
                                var start = (window.performance && performance.timeOrigin) ? performance.timeOrigin : nowMs();
                                return {
                                    onloadT: Math.round(nowMs()),
                                    pageT: Math.max(0, nowMs() - start),
                                    startE: Math.round(start),
                                    tran: 15
                                };
                            },
                            loadTimes: function() {
                                var t = (window.performance && performance.timeOrigin) ? performance.timeOrigin / 1000 : nowSec();
                                return {
                                    commitLoadTime: t,
                                    connectionInfo: 'h2',
                                    finishDocumentLoadTime: t,
                                    finishLoadTime: t,
                                    firstPaintAfterLoadTime: 0,
                                    firstPaintTime: t,
                                    navigationType: 'Other',
                                    npnNegotiatedProtocol: 'h2',
                                    requestTime: t,
                                    startLoadTime: t,
                                    wasAlternateProtocolAvailable: false,
                                    wasFetchedViaSpdy: true,
                                    wasNpnNegotiated: true
                                };
                            }
                        };
                        Object.defineProperty(window, 'chrome', {
                            value: chromeObj,
                            writable: true,
                            enumerable: true,
                            configurable: true
                        });
                    }
                    if (navigator.webdriver === true) {
                        Object.defineProperty(navigator, 'webdriver', {
                            get: function() { return false; },
                            configurable: true
                        });
                    }
                } catch (e) {}
            })();
        """;

        public static void setup(@NonNull WebView view) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                return;
            }
            if (!ACTIVE_HANDLERS.containsKey(view)) {
                ScriptHandler handler = WebViewCompat.addDocumentStartJavaScript(view, CHROME_COMPAT_JS, Set.of("*"));
                ACTIVE_HANDLERS.put(view, handler);
            }
        }

        public static void injectFallback(@NonNull WebView view) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                view.evaluateJavascript(CHROME_COMPAT_JS, null);
            }
        }
    }

    public static class DrmWorkaround {

        private static final String DRM_BLOCK_JS = """
            (function() {
                if (window.__drmWorkaroundApplied) return;
                window.__drmWorkaroundApplied = true;
                try { delete window.MediaKeys; delete window.WebKitMediaKeys; } catch (e) {}
                if (navigator.requestMediaKeySystemAccess) {
                    try {
                        Object.defineProperty(navigator, 'requestMediaKeySystemAccess', {
                            value: function() {
                                return Promise.reject(new DOMException('DRM disabled', 'NotSupportedError'));
                            }
                        });
                    } catch (e) {}
                }
            })();
        """;

        private static final Set<String> TARGET_ORIGINS = Set.of(
                "https://*.ntv.de",
                "https://*.n-tv.de",
                "https://*.rtl.de"
        );

        public static void setup(@NonNull WebView view) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(view, DRM_BLOCK_JS, TARGET_ORIGINS);
            }
        }

        public static void injectFallback(@NonNull WebView view, @Nullable String url) {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
                    && url != null && (url.contains("ntv.de") || url.contains("n-tv.de") || url.contains("rtl.de"))) {
                view.evaluateJavascript(DRM_BLOCK_JS, null);
            }
        }
    }
}
