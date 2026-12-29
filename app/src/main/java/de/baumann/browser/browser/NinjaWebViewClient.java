package de.baumann.browser.browser;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Message;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.HttpAuthHandler;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.io.ByteArrayInputStream;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import tech.xvanturing.freeproxy.R;
import de.baumann.browser.activity.BrowserActivity;
import de.baumann.browser.database.Record;
import de.baumann.browser.database.RecordAction;
import de.baumann.browser.database.RecordUnit;
import de.baumann.browser.unit.HelperUtils;
import de.baumann.browser.unit.ReaderUtils;
import de.baumann.browser.unit.TrackingUtils;
import de.baumann.browser.view.CatToast;
import de.baumann.browser.view.NinjaWebView;

public class NinjaWebViewClient extends WebViewClient {

    private static final java.util.concurrent.ExecutorService BG_EXECUTOR =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private final NinjaWebView ninjaWebView;
    private final Context context;
    private final SharedPreferences sp;
    private final AdBlock adBlock;
    private final ProfileList profileList;

    private View errorLayout;
    private ImageView errorIcon;
    private TextView errorTitle;
    private TextView errorMessage;
    private TextView errorCode;
    private boolean hasError;
    private boolean hasRequestedNotificationPermission;

    public boolean hasError() {
        return hasError;
    }

    public View getErrorLayout() {
        return errorLayout;
    }

    public NinjaWebViewClient(@NonNull NinjaWebView ninjaWebView) {
        this.ninjaWebView = ninjaWebView;
        this.context = ninjaWebView.getContext();
        this.sp = PreferenceManager.getDefaultSharedPreferences(context);
        this.adBlock = new AdBlock(context);
        this.profileList = new ProfileList(context);
    }

    @Override
    public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
        boolean didCrash = detail != null && detail.didCrash();
        String msg = didCrash
                ? "Browser tab crashed — reopening tab…"
                : "Browser tab stopped for low memory — reopening…";
        CatToast.show(context, msg, 2);
        String lastUrl = view.getUrl();
        if (lastUrl == null || lastUrl.isBlank() || "about:blank".equals(lastUrl)) {
            lastUrl = tech.xvanturing.freeproxy.browser.BrowserRuntimeBridge.getActiveUrl(context);
        }
        Activity activity = HelperUtils.getActivity(context);
        if (activity instanceof BrowserActivity browserActivity && view instanceof NinjaWebView crashed) {
            final String recoverUrl = lastUrl;
            activity.runOnUiThread(() -> browserActivity.recoverCrashedTab(crashed, recoverUrl));
        }
        return true;
    }

    public boolean isReaderUiEnabledForUrl(android.content.Context context, String url) {
        if (url == null) return false;
        String activeProfile = sp.getString("profile", "profileStandard");
        if (profileList.isWhite(url)) {
            activeProfile = HelperUtils.domain(url);
        }
        return sp.getBoolean(activeProfile + "_readerUI", false);
    }

    @Override
    public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
        super.doUpdateVisitedHistory(view, url, isReload);
        if (view instanceof NinjaWebView webView && isReaderUiEnabledForUrl(view.getContext(), url)) {
            ReaderUtils.hideWebViewForReader(webView, url);
        } else if (view instanceof NinjaWebView webView && webView.getAlpha() < 1f) {
            webView.setAlpha(1f);
        }
        tech.xvanturing.freeproxy.browser.UserscriptManager.injectMatchingScripts(view, url, "document-end");
    }

    @Override
    public void onPageStarted(WebView view, String url, Bitmap favicon) {

        if (view instanceof NinjaWebView webView && isReaderUiEnabledForUrl(view.getContext(), url)) {
            ReaderUtils.hideWebViewForReader(webView, url);
        } else if (view instanceof NinjaWebView webView && webView.getAlpha() < 1f) {
            webView.setAlpha(1f);
        }


        hideNativeErrorOverlay(view);
        TrackingUtils.FingerprintProtector.injectFallback(view, ninjaWebView.isFingerPrintProtection());
        TrackingUtils.WebRtcBlocker.injectFallback(view);
        TrackingUtils.ChromeObjectCompat.injectFallback(view);
        TrackingUtils.DrmWorkaround.injectFallback(view, url);

        super.onPageStarted(view, url, favicon);

        ninjaWebView.resetFavicon();
        String profile = NinjaWebView.getProfile();
        if (sp.getBoolean(profile + "_deny_cookie_banners", false)) {
            String script = BannerBlock.getBannerBlockScriptPageStarted();
            view.evaluateJavascript(script, null);
        }

        tech.xvanturing.freeproxy.browser.BrowserRuntimeBridge.registerActiveWebView(view);
        tech.xvanturing.freeproxy.browser.BrowserRuntimeBridge.updateActiveUrl(url);
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
            String langScript = tech.xvanturing.freeproxy.browser.WebsiteLanguageManager.buildNavigatorOverrideScript(context);
            if (langScript != null) {
                view.evaluateJavascript(langScript, null);
            }
            tech.xvanturing.freeproxy.browser.UserscriptManager.injectMatchingScripts(view, url, "document-start");
        }
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);

        BG_EXECUTOR.execute(() -> {
            try {
                CookieManager.getInstance().flush();
            } catch (Exception ignored) {
            }
        });
        if (!"about:blank".equals(url)) {
            sp.edit().putString("mCurrentUrl", url).apply();
        }

        if (ninjaWebView.isSaveData()) {
            view.evaluateJavascript("document.querySelectorAll('video').forEach(v => v.pause());", null);
        }

        if (ninjaWebView.isHistory() && !"about:blank".equals(url)) {
            final String title = ninjaWebView.getTitle();
            final String cleanUrl = ReaderUtils.stripReaderTag(url);
            BG_EXECUTOR.execute(() -> {
                try {
                    RecordAction action = new RecordAction(context);
                    action.open(true);
                    if (action.checkUrl(cleanUrl, RecordUnit.TABLE_HISTORY)) {
                        action.deleteURL(cleanUrl, RecordUnit.TABLE_HISTORY);
                    }
                    action.addHistory(new Record(title, cleanUrl, System.currentTimeMillis(), 0));
                    action.close();
                } catch (Exception ignored) {
                }
            });
        }

        String profile = NinjaWebView.getProfile();
        if (sp.getBoolean(profile + "_deny_cookie_banners", false)) {
            String script = BannerBlock.getBannerBlockScriptPageFinished();
            view.evaluateJavascript(script, null);
        }

        // Sicherheitsnetz: Auch auslösen, wenn ein langer Artikel den frühen Reader-Mode beim Nachladen überschrieben hat
        if (view instanceof NinjaWebView webView) {
            if ("about:blank".equals(url)) {
                if (webView.getVisibility() != View.VISIBLE) webView.setVisibility(View.VISIBLE);
                if (webView.getAlpha() < 1f) webView.setAlpha(1f);
                return;
            }
            if (isReaderUiEnabledForUrl(view.getContext(), url)) {
                ReaderUtils.enableReaderMode(webView, url);
            } else {
                if (webView.getVisibility() != View.VISIBLE) webView.setVisibility(View.VISIBLE);
                if (webView.getAlpha() < 1f) webView.setAlpha(1f);
            }
        }

        tech.xvanturing.freeproxy.browser.BrowserRuntimeBridge.registerActiveWebView(view);
        tech.xvanturing.freeproxy.browser.BrowserRuntimeBridge.updateActiveUrl(url);
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
            String langScriptEnd = tech.xvanturing.freeproxy.browser.WebsiteLanguageManager.buildNavigatorOverrideScript(context);
            if (langScriptEnd != null) {
                view.evaluateJavascript(langScriptEnd, null);
            }
        }
        tech.xvanturing.freeproxy.browser.UserscriptManager.injectMatchingScripts(view, url, "document-end");
    }

    @Override
    public void onPageCommitVisible(WebView view, String url) {
        super.onPageCommitVisible(view, url);
        if (view instanceof NinjaWebView webView) {
            webView.applyCustomSelectionStyle();
            // Falls der Reader für diese URL nicht aktiv ist, sicherstellen, dass die WebView sichtbar ist:
            if (!isReaderUiEnabledForUrl(view.getContext(), url) && webView.getAlpha() < 1f) {
                webView.setAlpha(1f);
            }
        }
    }

    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        final Uri uri = request.getUrl();
        final String url = uri.toString();

        if (ReaderUtils.handleReaderCopyUrl(context, url)) {
            return true;
        }

        if (url.startsWith("http:") || url.startsWith("https:")) {
            // 1. Profil bei Domainwechsel zurücksetzen
            if (!Objects.equals(HelperUtils.domain(view.getUrl()), HelperUtils.domain(url))
                    && sp.getBoolean("sp_standard_always", true)) {
                sp.edit().putString("profile", "profileStandard").apply();
            }
            // 2. Tracking-Parameter & Redirects beim Link-Klick bereinigen
            String cleanUrl = TrackingUtils.cleanIfEnabled(ninjaWebView, url);
            if (!cleanUrl.equals(url)) {
                ninjaWebView.loadUrl(cleanUrl);
                return true;
            }
            // Let Chromium handle normal GET/POST navigation natively for speed, Referer, and bfcache.
            return false;
        }

        // Lokale file:// Navigation nur erlauben, wenn man sich bereits in einer lokalen Datei befindet
        if (url.startsWith("file://")) {
            String current = view.getUrl();
            return current == null || !current.startsWith("file://");
        }

        // Externe App-Links (mailto:, tel:, intent://) sicher an Android übergeben
        try {
            Intent intent;
            if (url.startsWith("intent://")) {
                intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                intent.setComponent(null);
                intent.setSelector(null);
            } else {
                intent = new Intent(Intent.ACTION_VIEW, uri);
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(Intent.createChooser(intent, url));
        } catch (Exception ignored) {
        }
        return true;
    }

    private long lastMediaStartTime;

    private boolean isAudioStreamUrl(String lowerUrl) {
        if (lowerUrl.contains(".mp3") || lowerUrl.contains(".m3u8") ||
                lowerUrl.contains(".aac") || lowerUrl.contains(".ogg") ||
                lowerUrl.contains(".opus") || lowerUrl.contains(".m4a") ||
                lowerUrl.contains(".mp4")) {
            return true;
        }
        return lowerUrl.contains("streamabc.net") || lowerUrl.contains("addradio.de") ||
                lowerUrl.contains("laut.fm") || lowerUrl.contains("icecast") ||
                lowerUrl.contains("shoutcast") || lowerUrl.contains("/mp3-") ||
                lowerUrl.contains("/aac-") || lowerUrl.contains("/livestream");
    }

    @Override
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        String url = request.getUrl().toString();

        if (ninjaWebView.isAdBlock()
                && (url.startsWith("http://") || url.startsWith("https://"))
                && !url.contains("firebaseio.com")
                && !url.contains("firebasedatabase.app")
                && adBlock.isAd(url)) {
            return new WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    new ByteArrayInputStream(new byte[0])
            );
        }

        if (sp.getBoolean("sp_audio", false) && isAudioStreamUrl(url.toLowerCase())) {

            // 1. Signal vom Video empfangen: STARTEN oder PAUSIEREN
            if (url.contains("?play_now=1") || url.contains("?pause_now=1")) {
                boolean isPlay = url.contains("?play_now=1");
                String cleanUrl = url.replace("?play_now=1", "").replace("?pause_now=1", "");

                view.post(() -> {
                    Intent intent = new Intent(context, de.baumann.browser.unit.MediaPlaybackService.class);
                    if (isPlay) {
                        long now = System.currentTimeMillis();
                        if (now - lastMediaStartTime > 1500) {
                            lastMediaStartTime = now;
                            String pageTitle = view.getTitle();
                            if (pageTitle == null || pageTitle.trim().isEmpty()) {
                                pageTitle = context.getString(R.string.app_name);
                            }
                            intent.setAction(de.baumann.browser.unit.MediaPlaybackService.ACTION_PLAY);
                            intent.putExtra(de.baumann.browser.unit.MediaPlaybackService.EXTRA_URL, cleanUrl);
                            intent.putExtra(de.baumann.browser.unit.MediaPlaybackService.EXTRA_TITLE, pageTitle);
                            ContextCompat.startForegroundService(context, intent);
                        }
                    } else {
                        intent.setAction(de.baumann.browser.unit.MediaPlaybackService.ACTION_PAUSE);
                        context.startService(intent);
                    }
                });
                return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
            }

            // 2. Benachrichtigungs-Erlaubnis
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasRequestedNotificationPermission) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    Activity activity = HelperUtils.getActivity(context);
                    if (activity != null && !activity.isFinishing()) {
                        hasRequestedNotificationPermission = true;
                        view.post(() -> ActivityCompat.requestPermissions(
                                activity,
                                new String[]{Manifest.permission.POST_NOTIFICATIONS},
                                1043
                        ));
                    }
                }
            }

            // 3. Video-Status überwachen (kein Auto-Start, Neustart nach Service-Ende möglich)
            final String detectedUrl = url;
            view.post(() -> view.evaluateJavascript(
                    "(function() {" +
                            "  if (window._lastAudioUrl !== '" + detectedUrl + "') {" +
                            "    window._lastAudioUrl = '" + detectedUrl + "';" +
                            "    window._isServicePlaying = false;" +
                            "  }" +
                            "  if (!window._audioCheckInterval) {" +
                            "    window._isServicePlaying = false;" +
                            "    document.addEventListener('play', function(e) {" +
                            "      if ((e.target.tagName === 'VIDEO' || e.target.tagName === 'AUDIO') && window._lastAudioUrl) {" +
                            "        e.target.muted = true;" +
                            "        window._isServicePlaying = true;" +
                            "        fetch(window._lastAudioUrl + '?play_now=1').catch(function(){});" +
                            "      }" +
                            "    }, true);" +
                            "    window._audioCheckInterval = setInterval(function() {" +
                            "      var medias = document.querySelectorAll('audio,video');" +
                            "      var anyPlaying = false;" +
                            "      medias.forEach(function(m) {" +
                            "        m.muted = true;" +
                            "        if (!m.paused && !m.ended && m.readyState > 2) {" +
                            "          anyPlaying = true;" +
                            "        }" +
                            "      });" +
                            "      if (anyPlaying && !window._isServicePlaying && window._lastAudioUrl) {" +
                            "        window._isServicePlaying = true;" +
                            "        fetch(window._lastAudioUrl + '?play_now=1').catch(function(){});" +
                            "      } else if (!anyPlaying && window._isServicePlaying && !document.hidden) {" +
                            "        window._isServicePlaying = false;" +
                            "        fetch(window._lastAudioUrl + '?pause_now=1').catch(function(){});" +
                            "      }" +
                            "    }, 500);" +
                            "  }" +
                            "})();",
                    null
            ));
        }


        return super.shouldInterceptRequest(view, request);
    }


    @Override
    public void onFormResubmission(WebView view, @NonNull final Message doNotResend, @NonNull final Message resend) {
        Activity activity = HelperUtils.getActivity(context);
        // 1. Schutz vor BadTokenException, falls die Activity bereits beendet wird
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            doNotResend.sendToTarget();
            return;
        }

        // 2. LayoutInflater der Activity nutzen (saubereres Theming als View.inflate)
        View dialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_menu, null);
        AtomicBoolean isHandled = new AtomicBoolean(false);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(dialogView)
                .setPositiveButton(R.string.app_ok, (d, which) -> {
                    if (isHandled.compareAndSet(false, true)) {
                        resend.sendToTarget();
                    }
                })
                .setNegativeButton(R.string.app_cancel, (d, which) -> d.cancel())
                // 3. OnDismissListener fängt ALLE Schließ-Szenarien ab (auch programmatisches dismiss())
                .setOnDismissListener(d -> {
                    if (isHandled.compareAndSet(false, true)) {
                        doNotResend.sendToTarget();
                    }
                })
                .create();

        String message = activity.getString(R.string.dialog_content_resubmission);
        HelperUtils.setupCardView(activity, dialogView, view.getTitle(), view.getUrl(), view, message, dialog, true);
        dialog.show();
        Objects.requireNonNull(dialog.getWindow()).setGravity(Gravity.BOTTOM);
    }

    @SuppressLint("WebViewClientOnReceivedSslError")
    @Override
    public void onReceivedSslError(WebView view, final SslErrorHandler handler, SslError error) {
        // 1. Nur bei der Haupt-URL nachfragen, Sub-Ressourcen (Bilder/Tracker) still blockieren
        String failingUrl = error.getUrl();
        String mainUrl = view.getUrl();
        if (failingUrl != null && mainUrl != null && !failingUrl.equals(mainUrl)) {
            handler.cancel();
            return;
        }

        // 2. Activity sicher ermitteln & Lifecycle prüfen (wie bei onFormResubmission)
        Activity activity = HelperUtils.getActivity(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            handler.cancel();
            return;
        }

        // Kein view.stopLoading() hier! Sonst greift handler.proceed() bei Klick auf OK nicht mehr.

        String reason = switch (error.getPrimaryError()) {
            case SslError.SSL_UNTRUSTED -> "Certificate authority is not trusted.";
            case SslError.SSL_EXPIRED -> "Certificate has expired.";
            case SslError.SSL_IDMISMATCH -> "Certificate hostname mismatch.";
            case SslError.SSL_NOTYETVALID -> "Certificate is not yet valid.";
            case SslError.SSL_DATE_INVALID -> "Certificate date is invalid.";
            default -> "Certificate is invalid.";
        };

        View dialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_menu, null);
        AtomicBoolean isHandled = new AtomicBoolean(false);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(dialogView)
                .setCancelable(false) // Verhindert versehentliches Wegklicken bei Sicherheitswarnung
                .setPositiveButton(R.string.app_ok, (d, which) -> {
                    if (isHandled.compareAndSet(false, true)) {
                        handler.proceed();
                    }
                })
                .setNegativeButton(R.string.app_cancel, (d, which) -> d.cancel())
                .setOnDismissListener(d -> {
                    if (isHandled.compareAndSet(false, true)) {
                        handler.cancel();
                    }
                })
                .create();

        String displayUrl = failingUrl != null ? failingUrl : mainUrl;
        String message = reason + "\n\n" + activity.getString(R.string.dialog_content_ssl_error);

        HelperUtils.setupCardView(activity, dialogView, HelperUtils.domain(displayUrl), displayUrl, view, message, dialog, true);
        dialog.show();
        Objects.requireNonNull(dialog.getWindow()).setGravity(Gravity.BOTTOM);
    }

    @Override
    public void onReceivedHttpAuthRequest(WebView view, @NonNull final HttpAuthHandler handler, String host, String realm) {
        // 1. Activity sicher ermitteln & Lifecycle prüfen
        Activity activity = HelperUtils.getActivity(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            handler.cancel();
            return;
        }

        // Kein view.stopLoading()! WebView pausiert die Anfrage automatisch bis handler.proceed()

        View dialogView = LayoutInflater.from(activity).inflate(R.layout.dialog_edit, null);
        AtomicBoolean isHandled = new AtomicBoolean(false);

        // 2. TextInputLayouts & EditTexts aus deinem XML holen und für Login konfigurieren
        TextInputLayout userLayout = dialogView.findViewById(R.id.editTopLayout);
        TextInputEditText userInput = dialogView.findViewById(R.id.editTop);
        userLayout.setHint(activity.getString(R.string.dialog_sign_in_username));
        userInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        userInput.setAutofillHints(View.AUTOFILL_HINT_USERNAME);

        TextInputLayout passLayout = dialogView.findViewById(R.id.editBottomLayout);
        TextInputEditText passInput = dialogView.findViewById(R.id.editBottom);
        passLayout.setHint(activity.getString(R.string.dialog_sign_in_password));
        passLayout.setEndIconMode(TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        passInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passInput.setAutofillHints(View.AUTOFILL_HINT_PASSWORD);

        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(dialogView)
                .setCancelable(false)
                .setPositiveButton(R.string.app_ok, (d, which) -> {
                    if (isHandled.compareAndSet(false, true)) {
                        String user = userInput.getText() != null ? userInput.getText().toString() : "";
                        String pass = passInput.getText() != null ? passInput.getText().toString() : "";
                        handler.proceed(user, pass);
                    }
                })
                .setNegativeButton(R.string.app_cancel, (d, which) -> d.cancel())
                .setOnDismissListener(d -> {
                    if (isHandled.compareAndSet(false, true)) {
                        handler.cancel();
                    }
                })
                .create();

        // 3. Message & CardView konfigurieren
        String message = (realm != null && !realm.trim().isEmpty()) ? realm : "";
        String displayUrl = view.getUrl() != null ? view.getUrl() : host;

        HelperUtils.setupCardView(activity, dialogView, host, displayUrl, view, message, dialog, true);
        dialog.show();
        Objects.requireNonNull(dialog.getWindow()).setGravity(Gravity.BOTTOM);
    }


    // =========================================================================
    // Natives XML-Fehler-Overlay
    // =========================================================================

    @Override
    public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
        if (request == null || !request.isForMainFrame()) {
            super.onReceivedError(view, request, error);
            return;
        }

        String url = request.getUrl().toString();
        String desc = (error != null && error.getDescription() != null)
                ? error.getDescription().toString()
                : "ERR_UNKNOWN";

        if (desc.contains("ERR_LOCAL_NETWORK_PERMISSION_MISSING") && context instanceof BrowserActivity) {
            ((BrowserActivity) context).requestLocalNetworkPermission(isGranted -> {
                if (isGranted) {
                    view.loadUrl(url);
                } else {
                    showNativeErrorOverlay(view, url, desc);
                }
            });
            return;
        }

        showNativeErrorOverlay(view, url, desc);
    }

    private void showNativeErrorOverlay(WebView view, String url, String rawDescription) {
        hasError = true;

        if (!(view.getParent() instanceof ViewGroup parent)) return;

        if (errorLayout == null) {
            errorLayout = LayoutInflater.from(context).inflate(R.layout.layout_error, parent, false);
            errorIcon = errorLayout.findViewById(R.id.error_icon);
            errorMessage = errorLayout.findViewById(R.id.error_message);
            errorTitle = errorLayout.findViewById(R.id.error_title);
            errorCode = errorLayout.findViewById(R.id.error_code);
        }

        // Sicherstellen, dass errorLayout sauber im aktuellen Parent hängt (wichtig nach Tab-Wechseln)
        if (errorLayout.getParent() != parent) {
            if (errorLayout.getParent() instanceof ViewGroup oldParent) {
                oldParent.removeView(errorLayout);
            }
            parent.addView(errorLayout);
        }

        int[] catIcons = {
                R.drawable.icon_cat_happy,
                R.drawable.icon_cat_grumpy,
                R.drawable.icon_cat_surprised
        };

        boolean catMode = sp.getBoolean("cat_mode_enabled", false);
        int iconRes = catMode
                ? catIcons[java.util.concurrent.ThreadLocalRandom.current().nextInt(catIcons.length)]
                : R.drawable.icon_alert;

        errorIcon.setImageResource(iconRes);

        errorMessage.setText(url);

        String title = view.getTitle();
        String m = context.getString(R.string.app_error) + ": " + rawDescription;
        errorTitle.setText((title != null && !title.isEmpty()) ? title : context.getString(R.string.app_error));
        errorCode.setText(m);

        errorLayout.findViewById(R.id.error_retry_button).setOnClickListener(v -> {
            hideNativeErrorOverlay(view);
            view.loadUrl(url);
        });

        view.setVisibility(View.INVISIBLE);
        errorLayout.setVisibility(View.VISIBLE);
        errorLayout.bringToFront();
    }

    private void hideNativeErrorOverlay(WebView view) {
        hasError = false;

        if (errorLayout != null) {
            errorLayout.setVisibility(View.GONE);
            if (errorLayout.getParent() instanceof ViewGroup parent) {
                parent.removeView(errorLayout);
            }
        }
        // WebView IMMER wieder sichtbar schalten, damit sie nie unsichtbar hängen bleibt
        if (view.getVisibility() != View.VISIBLE) {
            view.setVisibility(View.VISIBLE);
        }
    }
}
