package de.baumann.browser.unit;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.text.Html;
import android.view.View;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import tech.xvanturing.freeproxy.R;
import de.baumann.browser.view.NinjaWebView;

public class ReaderUtils {

    private static String cachedReadabilityJs;
    private static String cachedExtractorJs;
    private static String cachedOverviewJs;
    private static String cachedSharedJs;
    private static final int READER_HIDE_TAG_KEY = 0x7F0A9911;
    private static final int READER_RELOADED_URL_TAG_KEY = 0x7F0A9912;

    private static String buildFooterIconHtml(android.graphics.Bitmap favicon) {
        if (favicon != null && !favicon.isRecycled()) {
            try (java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
                favicon.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, baos);
                String base64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP);
                return "<img class=\"reader-favicon\" alt=\"\" src=\"data:image/png;base64," + base64 + "\">";
            } catch (Exception ignored) {}
        }
        return "<svg aria-hidden=\"true\" width=\"16\" height=\"16\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\" style=\"flex-shrink: 0;\">" +
                "<rect x=\"3\" y=\"3\" width=\"7\" height=\"7\"></rect><rect x=\"14\" y=\"3\" width=\"7\" height=\"7\"></rect>" +
                "<rect x=\"14\" y=\"14\" width=\"7\" height=\"7\"></rect><rect x=\"3\" y=\"14\" width=\"7\" height=\"7\"></rect></svg>";
    }

    private static String getCleanDomain(String currentUrl) {
        try {
            String domain = Uri.parse(currentUrl).getHost();
            if (domain != null) {
                return domain.startsWith("www.") ? domain.substring(4) : domain;
            }
        } catch (Exception ignored) {}
        return "";
    }
    @NonNull
    public static String stripReaderTag(@Nullable String url) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        return url.replaceFirst("[#?&](?:reader|no_).*", "");
    }

    public static boolean handleReaderCopyUrl(@NonNull Context context, @Nullable String url) {
        if (url == null || !url.startsWith("https://reader-copy.invalid")) return false;
        try {
            String text = Uri.parse(url).getQueryParameter("text");
            if (text != null) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("code", text));
                }
            }
        } catch (Exception ignored) {}
        return true;
    }

    private static String stripLeadingSeparators(String text) {
        if (text == null) return "";
        return text.replaceFirst("^[\\s:|\\-–—•»›.,;/]+", "").trim();
    }

    private static String deduplicateTitle(String rawTitle, String line2Text) {
        if (rawTitle == null) return "";
        String title = stripLeadingSeparators(rawTitle.replaceAll("\\s+", " "));
        if (title.isEmpty()) return "";

        String[] dupSplit = title.split("\\s+[|\\-–—:•»›]\\s+", 2);
        if (dupSplit.length == 2) {
            String first = dupSplit[0].trim();
            String rest = stripLeadingSeparators(dupSplit[1]);
            if (!first.isEmpty() && rest.toLowerCase(Locale.ROOT).startsWith(first.toLowerCase(Locale.ROOT))) {
                String afterRepeat = stripLeadingSeparators(rest.substring(first.length()));
                if (afterRepeat.length() >= 6) {
                    title = first + ": " + afterRepeat;
                }
            }
        }

        if (line2Text != null && !line2Text.trim().isEmpty()) {
            List<String> segments = new ArrayList<>();
            segments.add(line2Text.trim());
            for (String part : line2Text.split("\\s*•\\s*")) {
                String p = part.trim();
                if (p.length() >= 3) segments.add(p);
            }

            for (String seg : segments) {
                String lowerTitle = title.toLowerCase(Locale.ROOT);
                String lowerSeg = seg.toLowerCase(Locale.ROOT);
                if (lowerTitle.startsWith(lowerSeg)) {
                    String rest = stripLeadingSeparators(title.substring(seg.length()));
                    if (rest.length() >= 6) {
                        title = rest;
                    }
                } else if (lowerTitle.endsWith(lowerSeg)) {
                    String head = title.substring(0, title.length() - seg.length())
                            .replaceFirst("[\\s:|\\-–—•»›.,;/]+$", "").trim();
                    if (head.length() >= 6) {
                        title = head;
                    }
                }
            }
        }
        return stripLeadingSeparators(title);
    }


    private static String extractCategoryHeading(String rawTitle, String siteName, String domain, String currentUrl) {
        try {
            String path = Uri.parse(currentUrl).getPath();
            if (path == null || path.isEmpty() || path.equals("/")) return "";
        } catch (Exception ignored) {
            return "";
        }
        if (rawTitle == null || rawTitle.trim().isEmpty() || rawTitle.startsWith("http") || rawTitle.startsWith("data:")) {
            return "";
        }
        String[] parts = rawTitle.trim().split("\\s+[|\\-–—:•»›]\\s+");
        String cand = parts[0].trim();
        String lowerCand = cand.toLowerCase(Locale.ROOT);
        String lowerSite = siteName != null ? siteName.trim().toLowerCase(Locale.ROOT) : "";
        String lowerDom = domain != null ? domain.trim().toLowerCase(Locale.ROOT) : "";
        String domBase = lowerDom.contains(".") ? lowerDom.substring(0, lowerDom.indexOf('.')) : lowerDom;

        if ((!lowerSite.isEmpty() && lowerCand.equals(lowerSite)) || (!lowerDom.isEmpty() && lowerCand.equals(lowerDom)) || (!domBase.isEmpty() && lowerCand.equals(domBase))) {
            if (parts.length > 1) {
                cand = parts[1].trim();
                lowerCand = cand.toLowerCase(Locale.ROOT);
            } else {
                return "";
            }
        }
        if (cand.length() < 2 || cand.length() > 60 || lowerCand.equals(lowerSite) || lowerCand.equals(lowerDom)) {
            return "";
        }
        return cand;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void enableOverviewMode(final NinjaWebView webView, final String currentUrl) {
        enableOverviewModeInternal(webView, currentUrl, 0, false);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void enableOverviewModeInternal(final NinjaWebView webView, final String currentUrl, final int attempt, final boolean isFallback) {
        final boolean wasJsEnabled = webView.getSettings().getJavaScriptEnabled();
        if (cachedOverviewJs == null || cachedSharedJs == null) {
            try {
                if (cachedSharedJs == null) cachedSharedJs = loadAssetJs(webView.getContext(), "reader_shared.js");
                if (cachedOverviewJs == null) cachedOverviewJs = loadAssetJs(webView.getContext(), "reader_overview.js");
            } catch (Exception e) {
                if (isFallback) {
                    handleReaderFailureOrReload(webView, currentUrl);
                } else {
                    renderReaderErrorPage(webView, currentUrl);
                }
                return;
            }
        }
        if (!wasJsEnabled) {
            webView.getSettings().setJavaScriptEnabled(true);
        }

        String wakeOverviewJs = "(function(){" +
                "if(document.documentElement.hasAttribute('data-foss-reader'))return 'SKIP';" +
                "window.__fossOverviewReady=false;" +
                "var h=Math.max(document.body.scrollHeight,document.documentElement.scrollHeight);" +
                "window.scrollTo(0,Math.min(900,Math.floor(h*0.3)));" +
                "setTimeout(function(){window.scrollTo(0,0);window.__fossOverviewReady=true;},140);" +
                "return 'OK';})();";

        webView.evaluateJavascript(wakeOverviewJs, wakeRes -> {
            if ("\"SKIP\"".equals(wakeRes)) {
                restoreWebViewVisibility(webView);
                return;
            }
            waitForOverviewAndExtract(webView, currentUrl, attempt, isFallback, wasJsEnabled, 0);
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void waitForOverviewAndExtract(final NinjaWebView webView, final String currentUrl, final int attempt, final boolean isFallback, final boolean wasJsEnabled, final int pollCount) {
        if (webView == null) return;
        String checkJs = "(function(){" +
                "if(!window.__fossOverviewReady)return 'WAIT';" +
                "if(document.readyState!=='complete'&&" + pollCount + "<6)return 'WAIT';" +
                "var imgs=document.querySelectorAll('article img, main img, [class*=\"teaser\"] img');" +
                "var pending=0;" +
                "for(var i=0;i<imgs.length&&i<8;i++){" +
                "  var s=imgs[i].currentSrc||imgs[i].src||'';" +
                "  if(s.indexOf('http')===0&&!imgs[i].complete)pending++;" +
                "}" +
                "if(pending>0&&" + pollCount + "<6)return 'WAIT';" +
                "return 'READY';" +
                "})();";

        if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(true);
        webView.evaluateJavascript(checkJs, state -> {
            if ("\"WAIT\"".equals(state) && pollCount < 6) {
                webView.postDelayed(() -> waitForOverviewAndExtract(webView, currentUrl, attempt, isFallback, wasJsEnabled, pollCount + 1), 300);
                return;
            }
            if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(true);
            webView.evaluateJavascript(cachedSharedJs + "\n" + cachedOverviewJs, value -> {
                if (!wasJsEnabled) {
                    webView.getSettings().setJavaScriptEnabled(false);
                }
                try {
                    if ("\"ALREADY_READER\"".equals(value)) {
                        restoreWebViewVisibility(webView);
                        return;
                    }
                    if (value == null || value.equals("null") || value.length() < 20) {
                        if (isFallback) {
                            handleReaderFailureOrReload(webView, currentUrl);
                            return;
                        }
                        if (attempt < 1) {
                            webView.postDelayed(() -> enableOverviewModeInternal(webView, currentUrl, attempt + 1, false), 500);
                            return;
                        }
                        renderReaderErrorPage(webView, currentUrl);
                        return;
                    }
                    String jsonStr = new JSONArray("[" + value + "]").getString(0);
                    JSONObject rootObj = new JSONObject(jsonStr);
                    JSONArray arr = rootObj.getJSONArray("items");
                    String siteName = rootObj.optString("siteName", "");
                    String pageHeading = rootObj.optString("pageHeading", "");
                    String siteDesc = rootObj.optString("siteDesc", "");
                    String pageLang = rootObj.optString("lang", "");

                    if (attempt == 0 && (currentUrl.contains("postillon") || currentUrl.contains("blogspot"))) {
                        if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(true);
                        String feedJs = "(function(){" +
                                "window.__fossFeedMap='PENDING';" +
                                "fetch('/feeds/posts/summary?alt=json&max-results=40')" +
                                ".then(function(r){return r.ok?r.json():null;})" +
                                ".then(function(d){var map={};if(d&&d.feed&&d.feed.entry){" +
                                "d.feed.entry.forEach(function(e){var u='';(e.link||[]).forEach(function(l){if(l.rel==='alternate')u=l.href;});" +
                                "var th=e.media$thumbnail?e.media$thumbnail.url:'';" +
                                "if(u&&th)map[u.replace(/^https?:/,'')]=th.replace(/\\/(s|w)\\d+[^/]*\\//g,'/s800/').replace(/=(s|w)\\d+[^&?]*/g,'=s800');});}" +
                                "window.__fossFeedMap=JSON.stringify(map);})" +
                                ".catch(function(){window.__fossFeedMap='{}';});})();";
                        webView.evaluateJavascript(feedJs, unused -> webView.postDelayed(() -> {
                            if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(true);
                            webView.evaluateJavascript("window.__fossFeedMap || '{}'", mapVal -> {
                                if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(false);
                                try {
                                    if (!"\"PENDING\"".equals(mapVal)) {
                                        String mapStr = new JSONArray("[" + mapVal + "]").getString(0);
                                        JSONObject mapObj = new JSONObject(mapStr);
                                        for (int i = 0; i < arr.length(); i++) {
                                            JSONObject it = arr.getJSONObject(i);
                                            String key = it.optString("url", "").replaceFirst("^https?:", "");
                                            if (mapObj.has(key)) it.put("img", mapObj.getString(key));
                                        }
                                    }
                                } catch (Exception ignored) {}
                                renderOverviewCards(webView, currentUrl, arr, siteName, pageHeading, siteDesc, pageLang);
                            });
                        }, 450));
                        return;
                    }
                    renderOverviewCards(webView, currentUrl, arr, siteName, pageHeading, siteDesc, pageLang);
                } catch (Exception e) {
                    if (isFallback) handleReaderFailureOrReload(webView, currentUrl);
                    else renderReaderErrorPage(webView, currentUrl);
                }
            });
        });
    }


    private static void renderOverviewCards(final NinjaWebView webView, final String currentUrl, final JSONArray arr, final String rawSiteName, final String pageHeading, final String rawSiteDesc, final String pageLang) {
        try {
            StringBuilder sb = new StringBuilder();
            String domain = getCleanDomain(currentUrl);
            String siteTitle = !rawSiteName.trim().isEmpty() ? rawSiteName.trim() : domain;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.getJSONObject(i);
                String title = Html.escapeHtml(item.optString("title", ""));
                String url = Html.escapeHtml(item.optString("url", ""));
                String desc = Html.escapeHtml(item.optString("desc", ""));
                String kicker = Html.escapeHtml(item.optString("kicker", ""));
                String img = Html.escapeHtml(item.optString("img", ""));

                sb.append("<article class=\"overview-card\">");
                if (!img.isEmpty()) {
                    sb.append("<div style=\"background: var(--surface); text-align: center;\">")
                            .append("<img class=\"overview-card-img\" alt=\"\" onerror=\"this.parentElement.remove()\" src=\"").append(img).append("\"></div>");
                }
                sb.append("<div style=\"padding: 16px;\">");
                if (!kicker.isEmpty()) {
                    sb.append("<div style=\"font-size: 0.72em; font-weight: 700; letter-spacing: 0.05em; text-transform: uppercase; color: var(--muted); margin-bottom: 4px;\">")
                            .append(kicker).append("</div>");
                }
                sb.append("<h2 style=\"font-size: 1.08em; font-weight: 700; line-height: 1.32; color: var(--text); margin: 0 0 ")
                        .append(desc.isEmpty() ? "0" : "8px").append(" 0;\">")
                        .append("<a href=\"").append(url).append("\" target=\"_blank\" rel=\"noopener\" class=\"overview-card-link\">")
                        .append(title).append("</a></h2>");
                if (!desc.isEmpty()) {
                    sb.append("<div class=\"overview-card-desc\" style=\"font-size: 0.88em; line-height: 1.45; color: var(--muted);\">").append(desc).append("</div>");
                }
                sb.append("</div></article>");
            }

            String heading = extractCategoryHeading(!pageHeading.isEmpty() ? pageHeading : webView.getTitle(), siteTitle, domain, currentUrl);
            String cleanDesc = rawSiteDesc != null ? rawSiteDesc.replaceAll("\\s+", " ").trim() : "";
            if (cleanDesc.equalsIgnoreCase(siteTitle) || cleanDesc.equalsIgnoreCase(domain) || cleanDesc.equalsIgnoreCase(heading)) cleanDesc = "";
            String line2Overview = (!heading.isEmpty() && !cleanDesc.isEmpty()) ? heading + " • " + cleanDesc : (!heading.isEmpty() ? heading : cleanDesc);

            String articleIconSvg = "<svg aria-hidden=\"true\" width=\"13\" height=\"13\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.2\" stroke-linecap=\"round\" stroke-linejoin=\"round\" style=\"flex-shrink: 0;\">" +
                    "<path d=\"M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z\"></path><polyline points=\"14 2 14 8 20 8\"></polyline>" +
                    "<line x1=\"16\" y1=\"13\" x2=\"8\" y2=\"13\"></line><line x1=\"16\" y1=\"17\" x2=\"8\" y2=\"17\"></line></svg>";

            List<String> metaItems = new ArrayList<>();
            metaItems.add("<span class=\"meta-item\">" + articleIconSvg + arr.length() + "</span>");
            String finalHtml = buildReaderHtml(webView, "", Html.escapeHtml(siteTitle), Html.escapeHtml(line2Overview), metaItems, sb.toString(), currentUrl, false, false, pageLang);
            writeHtmlToWebView(webView, currentUrl, finalHtml);
        } catch (Exception e) {
            renderReaderErrorPage(webView, currentUrl);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void renderReaderErrorPage(final NinjaWebView webView, final String currentUrl) {
        if (webView == null) return;
        String domain = getCleanDomain(currentUrl);

        String rawTitle = webView.getTitle();
        String pageTitle = (rawTitle != null && !rawTitle.trim().isEmpty() && !rawTitle.startsWith("http")) ? rawTitle.trim() : "";
        String errorText = Html.escapeHtml(webView.getContext().getString(R.string.setting_reader_error));
        String contentHtml = "<p style=\"color: var(--muted);\">" + errorText + "</p>";

        String finalHtml = buildReaderHtml(webView, Html.escapeHtml(pageTitle), Html.escapeHtml(domain), "", new ArrayList<>(), contentHtml, currentUrl, false, false, "");
        writeHtmlToWebView(webView, currentUrl, finalHtml);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void writeHtmlToWebView(final NinjaWebView webView, final String currentUrl, final String finalHtml) {
        final boolean wasJsEnabled = webView.getSettings().getJavaScriptEnabled();
        webView.setReaderMode();
        webView.getSettings().setLoadsImagesAutomatically(true);
        webView.getSettings().setBlockNetworkImage(false);
        String escapedHtml = JSONObject.quote(finalHtml);
        String replaceJs = "(function() {" +
                "  try {" +
                "    if (document.contentType && document.contentType.indexOf('html') === -1) return 'ERR';" +
                "    var doc = new DOMParser().parseFromString(" + escapedHtml + ", 'text/html');" +
                "    document.documentElement.setAttribute('data-foss-reader', '1');" +
                "    if (doc.head) document.head.innerHTML = doc.head.innerHTML;" +
                "    if (doc.body) document.body.innerHTML = doc.body.innerHTML;" +
                "    doc.querySelectorAll('script').forEach(function(oldSc) {" +
                "      var sc = document.createElement('script');" +
                "      sc.textContent = oldSc.textContent;" +
                "      document.body.appendChild(sc);" +
                "    });" +
                "    window.scrollTo(0, 0);" +
                "    return 'OK';" +
                "  } catch (e) { return 'ERR'; }" +
                "})();";

        webView.getSettings().setJavaScriptEnabled(true);
        webView.evaluateJavascript(replaceJs, v -> {
            if (!"\"OK\"".equals(v)) {
                webView.loadDataWithBaseURL(currentUrl, finalHtml, "text/html", "UTF-8", null);
            }
            webView.applyCustomSelectionStyle();
            webView.postDelayed(() -> restoreWebViewVisibility(webView), 280);
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    public static void enableReaderMode(final NinjaWebView webView, final String currentUrl) {
        if (webView == null || currentUrl == null || !currentUrl.startsWith("http") || currentUrl.contains("no_reader=1")) {
            restoreWebViewVisibility(webView);
            return;
        }
        String path = Uri.parse(currentUrl).getPath();
        if (path != null && path.toLowerCase(Locale.ROOT).matches(".*\\.(jpe?g|png|gif|webp|svg|bmp|ico|avif|pdf|mp4|webm|mp3|ogg|wav|m4a|zip|apk|json|xml|txt|csv)$")) {
            restoreWebViewVisibility(webView);
            return;
        }
        if (path == null || path.isEmpty() || path.equals("/")) {
            enableOverviewMode(webView, currentUrl);
            return;
        }

        final boolean wasJsEnabled = webView.getSettings().getJavaScriptEnabled();
        if (cachedReadabilityJs == null || cachedExtractorJs == null || cachedSharedJs == null) {
            try {
                if (cachedSharedJs == null) cachedSharedJs = loadAssetJs(webView.getContext(), "reader_shared.js");
                if (cachedReadabilityJs == null) cachedReadabilityJs = loadAssetJs(webView.getContext(), "Readability.js");
                if (cachedExtractorJs == null) cachedExtractorJs = loadAssetJs(webView.getContext(), "reader_extractor.js");
            } catch (Exception e) {
                renderReaderErrorPage(webView, currentUrl);
                return;
            }
        }
        if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(true);

        String wrapperJs = cachedSharedJs + "\n" + cachedReadabilityJs + "\n" + cachedExtractorJs;

        String wakeJs = "(function(){" +
                "if(document.documentElement.hasAttribute('data-foss-reader'))return 'SKIP';" +
                "window.__fossWakeDone=false;" +
                "var h=Math.max(document.body.scrollHeight,document.documentElement.scrollHeight);" +
                "window.scrollTo(0,Math.floor(h*0.5));" +
                "setTimeout(function(){window.scrollTo(0,0);window.__fossWakeDone=true;},50);" +
                "return 'OK';})();";

        webView.evaluateJavascript(wakeJs, wakeRes -> {
            if ("\"SKIP\"".equals(wakeRes)) {
                restoreWebViewVisibility(webView);
                return;
            }
            waitForPageReadyAndExtract(webView, currentUrl, wrapperJs, wasJsEnabled, 0);
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void waitForPageReadyAndExtract(final NinjaWebView webView, final String currentUrl, final String wrapperJs, final boolean wasJsEnabled, final int pollCount) {
        if (webView == null) return;
        String readyCheckJs = "(function(){" +
                "if(!window.__fossWakeDone)return 'WAIT';" +
                "var bodyLen=(document.body&&document.body.innerText)?document.body.innerText.trim().length:0;" +
                "if((document.readyState==='loading'||bodyLen<300)&&" + pollCount + "<6)return 'WAIT';" +
                "return 'READY';" +
                "})();";

        if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(true);
        webView.evaluateJavascript(readyCheckJs, state -> {
            if ("\"WAIT\"".equals(state) && pollCount < 6) {
                webView.postDelayed(() -> waitForPageReadyAndExtract(webView, currentUrl, wrapperJs, wasJsEnabled, pollCount + 1), 150);
                return;
            }
            if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(true);
            webView.evaluateJavascript(wrapperJs, value -> {
                if (!wasJsEnabled) webView.getSettings().setJavaScriptEnabled(false);
                try {
                    if ("\"ALREADY_READER\"".equals(value)) {
                        restoreWebViewVisibility(webView);
                        return;
                    }
                    if ("\"TRY_OVERVIEW\"".equals(value) || value == null || value.equals("null") || value.length() < 20) {
                        enableOverviewModeInternal(webView, currentUrl, 0, true);
                        return;
                    }
                    String jsonStr = new JSONArray("[" + value + "]").getString(0);
                    JSONObject obj = new JSONObject(jsonStr);
                    String rawTitle = obj.optString("title", "");
                    String contentHtml = obj.optString("content", "");
                    String plainText = obj.optString("text", "");
                    String rawDate = obj.optString("date", "");
                    String rawModifiedDate = obj.optString("modifiedDate", "");
                    String rawSiteName = obj.optString("siteName", "");
                    String subTeaser = obj.optString("subTeaser", "");
                    String rawByline = obj.optString("byline", "");
                    String pageLang = obj.optString("lang", "");
                    boolean hasEmbeds = obj.optBoolean("hasEmbeds", false);
                    boolean hasPaywall = obj.optBoolean("hasPaywall", false);

                    if (plainText.trim().length() < 200) {
                        enableOverviewModeInternal(webView, currentUrl, 0, true);
                        return;
                    }
                    String domain = getCleanDomain(currentUrl);
                    String siteTitle = !rawSiteName.trim().isEmpty() ? rawSiteName.trim() : domain;
                    int words = plainText.trim().split("\\s+").length;

                    String cleanSubTeaser = subTeaser.replaceAll("\\s+", " ").trim();
                    if (cleanSubTeaser.length() < 8 || cleanSubTeaser.equalsIgnoreCase(siteTitle)
                            || cleanSubTeaser.equalsIgnoreCase(domain) || cleanSubTeaser.length() > plainText.trim().length() * 0.6) {
                        cleanSubTeaser = "";
                    }

                    String title = deduplicateTitle(rawTitle, cleanSubTeaser);
                    String wordsSvg = "<svg aria-hidden=\"true\" focusable=\"false\" width=\"12\" height=\"12\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.4\" stroke-linecap=\"round\" stroke-linejoin=\"round\" style=\"flex-shrink: 0;\"><path d=\"M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z\"></path><polyline points=\"14 2 14 8 20 8\"></polyline><line x1=\"16\" y1=\"13\" x2=\"8\" y2=\"13\"></line><line x1=\"16\" y1=\"17\" x2=\"8\" y2=\"17\"></line></svg>";
                    String calendarSvg = "<svg aria-hidden=\"true\" focusable=\"false\" width=\"12\" height=\"12\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.4\" stroke-linecap=\"round\" stroke-linejoin=\"round\" style=\"flex-shrink: 0;\"><rect x=\"3\" y=\"4\" width=\"18\" height=\"18\" rx=\"2\" ry=\"2\"></rect><line x1=\"16\" y1=\"2\" x2=\"16\" y2=\"6\"></line><line x1=\"8\" y1=\"2\" x2=\"8\" y2=\"6\"></line><line x1=\"3\" y1=\"10\" x2=\"21\" y2=\"10\"></line></svg>";
                    String updatedSvg = "<svg aria-hidden=\"true\" focusable=\"false\" width=\"12\" height=\"12\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.4\" stroke-linecap=\"round\" stroke-linejoin=\"round\" style=\"flex-shrink: 0;\"><polyline points=\"23 4 23 10 17 10\"></polyline><path d=\"M20.49 15a9 9 0 1 1-2.12-9.36L23 10\"></path></svg>";
                    String authorSvg = "<svg aria-hidden=\"true\" focusable=\"false\" width=\"12\" height=\"12\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.4\" stroke-linecap=\"round\" stroke-linejoin=\"round\" style=\"flex-shrink: 0;\"><path d=\"M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2\"></path><circle cx=\"12\" cy=\"7\" r=\"4\"></circle></svg>";

                    String srWords = Html.escapeHtml(webView.getContext().getString(R.string.reader_meta_words));
                    String srPublished = Html.escapeHtml(webView.getContext().getString(R.string.reader_meta_published));
                    String srUpdated = Html.escapeHtml(webView.getContext().getString(R.string.reader_meta_updated));
                    String srAuthor = Html.escapeHtml(webView.getContext().getString(R.string.reader_meta_author));

                    List<String> metaItems = new ArrayList<>();
                    metaItems.add("<span class=\"meta-item\">" + wordsSvg + "<span class=\"sr-only\">" + srWords + " </span>" + words + "</span>");


                    String formattedDate = formatArticleDate(rawDate);
                    if (!formattedDate.isEmpty()) {
                        metaItems.add("<span class=\"meta-item\">" + calendarSvg + "<span class=\"sr-only\">" + srPublished + " </span>" + Html.escapeHtml(formattedDate) + "</span>");
                    }
                    String formattedModifiedDate = formatArticleDate(rawModifiedDate);
                    if (!formattedModifiedDate.isEmpty() && !formattedModifiedDate.equals(formattedDate)) {
                        metaItems.add("<span class=\"meta-item\">" + updatedSvg + "<span class=\"sr-only\">" + srUpdated + " </span>" + Html.escapeHtml(formattedModifiedDate) + "</span>");
                    }
                    String cleanAuthor = rawByline.replaceAll("\\s+", " ").trim().replaceFirst("(?i)^(von|by|autor|author)\\s*:?\\s+", "");
                    if (cleanAuthor.length() >= 3 && cleanAuthor.length() <= 60 && !cleanAuthor.equalsIgnoreCase(siteTitle)
                            && !cleanAuthor.equalsIgnoreCase(domain) && !cleanAuthor.toLowerCase(Locale.ROOT).contains("redaktion")) {
                        metaItems.add("<span class=\"meta-item\">" + authorSvg + "<span class=\"sr-only\">" + srAuthor + " </span>" + Html.escapeHtml(cleanAuthor) + "</span>");
                    }

                    Uri parsedUri = Uri.parse(currentUrl);
                    String scheme = parsedUri.getScheme() != null ? parsedUri.getScheme() : "https";
                    String authority = parsedUri.getAuthority() != null ? parsedUri.getAuthority() : "";
                    if (!authority.isEmpty()) {
                        String overviewUrl = Html.escapeHtml(scheme + "://" + authority + "/");
                        String displayHost = Html.escapeHtml(!siteTitle.isEmpty() ? siteTitle : authority.replaceFirst("^www\\.", ""));
                        String bottomIconHtml = buildFooterIconHtml(webView.getFavicon());
                        contentHtml += "<div style=\"margin-top: 24px; text-align: center;\">" +
                                "<a href=\"" + overviewUrl + "\" style=\"display: inline-flex; align-items: center; gap: 8px; background: var(--surface); color: var(--text); text-decoration: none; padding: 8px 16px; border-radius: 8px; font-size: 0.88em; font-weight: 600;\">" +
                                bottomIconHtml + "<span style=\"white-space: nowrap; overflow: hidden; text-overflow: ellipsis; max-width: 240px;\">" + displayHost + "</span></a></div>";
                    }
                    contentHtml = contentHtml.replaceAll("(?i)(<h[1-6]\\b[^>]*>(?:\\s*<[^>]+>)*)[\\s:|\\-–—•»›]+", "$1");
                    contentHtml = contentHtml.replaceAll("(?i)<img\\b(?![^>]*\\bonerror=)", "<img referrerpolicy=\"no-referrer\" onerror=\"window.__rImgErr(this)\"");
                    String zoomAria = Html.escapeHtml(webView.getContext().getString(R.string.reader_original_site));
                    contentHtml = contentHtml.replace("aria-label=\"Bild vergrößern\"", "aria-label=\"" + zoomAria + "\" title=\"" + zoomAria + "\"");
                    String finalHtml = buildReaderHtml(webView, Html.escapeHtml(title), Html.escapeHtml(siteTitle), Html.escapeHtml(cleanSubTeaser), metaItems, contentHtml, currentUrl, hasEmbeds, hasPaywall, pageLang);
                    writeHtmlToWebView(webView, currentUrl, finalHtml);
                } catch (Exception e) {
                    enableOverviewModeInternal(webView, currentUrl, 0, true);
                }
            });
        });
    }

    private static void handleReaderFailureOrReload(final NinjaWebView webView, final String currentUrl) {
        if (webView == null) return;
        Object lastReloaded = webView.getTag(READER_RELOADED_URL_TAG_KEY);
        if (!currentUrl.equals(lastReloaded)) {
            webView.setTag(READER_RELOADED_URL_TAG_KEY, currentUrl);
            webView.reload();
        } else {
            renderReaderErrorPage(webView, currentUrl);
        }
    }

    public static void hideWebViewForReader(NinjaWebView webView, String url) {
        if (webView == null || url == null || !url.startsWith("http") || url.contains("no_reader=1")) return;
        HelperUtils.AppColors.init(webView.getContext());
        webView.setBackgroundColor(HelperUtils.AppColors.colorSurface);
        if (webView.getParent() instanceof View parent) parent.setBackgroundColor(HelperUtils.AppColors.colorSurface);
        webView.setVisibility(View.INVISIBLE);
        webView.setAlpha(0f);

        Object oldTask = webView.getTag(READER_HIDE_TAG_KEY);
        if (oldTask instanceof Runnable r) webView.removeCallbacks(r);

        Runnable fallbackTask = () -> {
            if (webView.getVisibility() != View.VISIBLE || webView.getAlpha() < 1f) restoreWebViewVisibility(webView);
        };
        webView.setTag(READER_HIDE_TAG_KEY, fallbackTask);
        webView.postDelayed(fallbackTask, 10000);
    }


    private static void restoreWebViewVisibility(NinjaWebView webView) {
        if (webView == null) return;
        Object oldTask = webView.getTag(READER_HIDE_TAG_KEY);
        if (oldTask instanceof Runnable r) {
            webView.removeCallbacks(r);
            webView.setTag(READER_HIDE_TAG_KEY, null);
        }
        webView.setVisibility(View.VISIBLE);
        webView.setAlpha(1f);
    }

    private static String loadAssetJs(Context context, String fileName) throws Exception {
        try (InputStream is = context.getAssets().open(fileName);
             BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
    }

    private static String toCssHex(@ColorInt int color) {
        return String.format(Locale.US, "#%06X", (0xFFFFFF & color));
    }

    private static String toCssRgba(@ColorInt int color) {
        return String.format(Locale.US, "rgba(%d, %d, %d, %.2f)",
                Color.red(color), Color.green(color), Color.blue(color), (float) 0.24);
    }

    private static String formatArticleDate(String rawDate) {
        if (rawDate == null || rawDate.trim().isEmpty()) return "";
        String cleaned = rawDate.trim();
        int year = -1, month = -1, day = -1;

        java.util.regex.Matcher iso = java.util.regex.Pattern.compile("(\\d{4})-(\\d{1,2})-(\\d{1,2})").matcher(cleaned);
        java.util.regex.Matcher num = java.util.regex.Pattern.compile("(\\d{1,2})[./-](\\d{1,2})[./-](\\d{2,4})").matcher(cleaned);

        if (iso.find()) {
            year = Integer.parseInt(Objects.requireNonNull(iso.group(1)));
            month = Integer.parseInt(Objects.requireNonNull(iso.group(2))) - 1;
            day = Integer.parseInt(Objects.requireNonNull(iso.group(3)));
        } else if (num.find()) {
            int p1 = Integer.parseInt(Objects.requireNonNull(num.group(1)));
            int p2 = Integer.parseInt(Objects.requireNonNull(num.group(2)));
            int y = Integer.parseInt(Objects.requireNonNull(num.group(3)));
            if (y < 100) y += 2000;
            if (p2 > 12 && p1 <= 12) {
                month = p1 - 1;
                day = p2;
            } else {
                day = p1;
                month = p2 - 1;
            }
            year = y;
        }

        int hour = -1, minute = -1;
        java.util.regex.Matcher timeMatcher = java.util.regex.Pattern
                .compile("(?:T|[\\s,|•–-]+(?:at|um|[àa]|alle)?\\s*)(\\d{1,2})[:.](\\d{2})(?::\\d{2})?(?:\\s*(a\\.?m\\.?|p\\.?m\\.?))?", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(cleaned);
        if (timeMatcher.find()) {
            int h = Integer.parseInt(Objects.requireNonNull(timeMatcher.group(1)));
            int m = Integer.parseInt(Objects.requireNonNull(timeMatcher.group(2)));
            String ampm = timeMatcher.group(3);
            if (ampm != null) {
                String lowerAmPm = ampm.toLowerCase(Locale.ROOT).replace(".", "");
                if ("pm".equals(lowerAmPm) && h < 12) h += 12;
                else if ("am".equals(lowerAmPm) && h == 12) h = 0;
            }
            if (h >= 0 && h <= 23 && m >= 0 && m <= 59) {
                hour = h;
                minute = m;
            }
        }

        if (year > 0 && month >= 0 && day > 0) {
            try {
                java.util.Calendar cal = java.util.Calendar.getInstance();
                cal.set(year, month, day, Math.max(hour, 0), Math.max(minute, 0), 0);
                Locale locale = Locale.getDefault();
                String datePattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMMy");
                String formattedDate = new java.text.SimpleDateFormat(datePattern, locale).format(cal.getTime());

                if (hour >= 0) {
                    String timePattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "jm");
                    String formattedTime = new java.text.SimpleDateFormat(timePattern, locale).format(cal.getTime());
                    if ("de".equalsIgnoreCase(locale.getLanguage()) && !formattedTime.toLowerCase(Locale.ROOT).contains("uhr")) {
                        formattedTime += " Uhr";
                    }
                    return formattedDate + ", " + formattedTime;
                }
                return formattedDate;
            } catch (Exception ignored) {}
        }
        return "";
    }

    private static String buildReaderHtml(NinjaWebView webView, String title, String siteTitle, String sectionTitle, List<String> metaItems, String content, String currentUrl, boolean hasEmbeds, boolean hasPaywall, String pageLang) {
        Context context = webView != null ? webView.getContext() : null;
        if (context != null) HelperUtils.AppColors.init(context);

        String bg = toCssHex(HelperUtils.AppColors.colorSurface);
        String surface = toCssHex(HelperUtils.AppColors.colorSurfaceContainerHighest);
        String card = toCssHex(HelperUtils.AppColors.colorSurfaceContainerLow);
        String quoteBg = toCssHex(HelperUtils.AppColors.colorSecondaryContainer);
        String quoteText = toCssHex(HelperUtils.AppColors.colorOnSecondaryContainer);
        String text = toCssHex(HelperUtils.AppColors.colorOnSurface);
        String muted = toCssHex(HelperUtils.AppColors.colorOnSurfaceVariant);
        String accent = toCssHex(HelperUtils.AppColors.colorSecondary);
        String border = toCssHex(HelperUtils.AppColors.colorOutlineVariant);
        String selection = toCssRgba(HelperUtils.AppColors.colorPrimary);
        String errorColor = toCssHex(HelperUtils.AppColors.colorError);

        String base = currentUrl.split("#")[0];
        String originalUrl = Html.escapeHtml(base + (base.contains("?") ? "&" : "?") + "no_reader=1#reader_btn=orig");
        String embedUrl = Html.escapeHtml(base + (base.contains("?") ? "&" : "?") + "no_reader=1#reader_btn=embed");
        String reloadUrl = Html.escapeHtml(base + "#reader_btn=reload");
        String wikiHelpUrl = "https://codeberg.org/Gaukler_Faun/FOSS_Browser/wiki/Home";

        String origLabel = Html.escapeHtml(context != null ? context.getString(R.string.reader_original_site) : "Original site");
        String embedLabel = Html.escapeHtml(context != null ? context.getString(R.string.reader_embedded_content) : "Hidden embeds — open original site");
        String reloadLabel = Html.escapeHtml(context != null ? context.getString(R.string.menu_reload) : "Reload");
        String helpLabel = Html.escapeHtml(context != null ? context.getString(R.string.app_help) : "Help");
        String navLabel = Html.escapeHtml(context != null ? context.getString(R.string.setting_reader) : "Reading mode");
        String copyLabelRaw = context != null ? context.getString(R.string.menu_shareClipboard) : "Copy to clipboard";
        String paywallLabel = Html.escapeHtml(context != null ? context.getString(R.string.reader_paywall_content) : "Paywall — open original site");

        String infoBadgeHtml = "";
        if (hasPaywall) {
            String lockSvg = "<svg aria-hidden=\"true\" focusable=\"false\" width=\"16\" height=\"16\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.3\" stroke-linecap=\"round\" stroke-linejoin=\"round\" style=\"display: block;\"><rect x=\"3\" y=\"11\" width=\"18\" height=\"11\" rx=\"2\" ry=\"2\"></rect><path d=\"M7 11V7a5 5 0 0 1 10 0v4\"></path></svg>";
            infoBadgeHtml = "<a href=\"" + embedUrl + "\" class=\"reader-info-btn\" title=\"" + paywallLabel + "\" aria-label=\"" + paywallLabel + "\" style=\"display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0; color: var(--error); padding: 8px; margin: -8px -8px -8px -2px; text-decoration: none;\">" + lockSvg + "</a>";
        } else if (hasEmbeds) {
            String playSvg = "<svg aria-hidden=\"true\" focusable=\"false\" width=\"16\" height=\"16\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.3\" stroke-linecap=\"round\" stroke-linejoin=\"round\" style=\"display: block;\"><circle cx=\"12\" cy=\"12\" r=\"10\"></circle><polygon points=\"10 8 16 12 10 16 10 8\"></polygon></svg>";
            infoBadgeHtml = "<a href=\"" + embedUrl + "\" class=\"reader-info-btn\" title=\"" + embedLabel + "\" aria-label=\"" + embedLabel + "\" style=\"display: inline-flex; align-items: center; justify-content: center; flex-shrink: 0; color: var(--accent); padding: 8px; margin: -8px -8px -8px -2px; text-decoration: none;\">" + playSvg + "</a>";
        }

        String line1Html = (siteTitle != null && !siteTitle.isEmpty()) ? "<div class=\"meta-row-site\"><span class=\"meta-ellipsis\">" + siteTitle + "</span>" + infoBadgeHtml + "</div>" : "";
        String line2Html = (sectionTitle != null && !sectionTitle.isEmpty()) ? "<div class=\"meta-row-section\">" + sectionTitle + "</div>" : "";
        String line3Html = (metaItems != null && !metaItems.isEmpty()) ? "<div class=\"meta-row-details\">" + String.join("", metaItems) + "</div>" : "";
        String metaBox = "<div class=\"meta\">" + line1Html + line2Html + line3Html + "</div>";
        String headingHtml = (title != null && !title.isEmpty()) ? "<h1>" + title + "</h1>" : "";

        String externalIconSvg = "<svg aria-hidden=\"true\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6\"></path><polyline points=\"15 3 21 3 21 9\"></polyline><line x1=\"10\" y1=\"14\" x2=\"21\" y2=\"3\"></line></svg>";
        String reloadIconSvg = "<svg aria-hidden=\"true\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><polyline points=\"23 4 23 10 17 10\"></polyline><path d=\"M20.49 15a9 9 0 1 1-2.12-9.36L23 10\"></path></svg>";
        String helpIconSvg = "<svg aria-hidden=\"true\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><circle cx=\"12\" cy=\"12\" r=\"10\"></circle><path d=\"M9.09 9a3 3 0 0 1 5.83 1c0 2-3 3-3 3\"></path><line x1=\"12\" y1=\"17\" x2=\"12.01\" y2=\"17\"></line></svg>";

        String topActionBar = "<nav class=\"top-actions\" aria-label=\"" + navLabel + "\">" +
                "<a href=\"" + originalUrl + "\" class=\"top-btn\" title=\"" + origLabel + "\" aria-label=\"" + origLabel + "\">" + externalIconSvg + "</a>" +
                "<a href=\"" + reloadUrl + "\" class=\"top-btn\" title=\"" + reloadLabel + "\" aria-label=\"" + reloadLabel + "\">" + reloadIconSvg + "</a>" +
                "<a href=\"" + wikiHelpUrl + "\" target=\"_blank\" rel=\"noopener\" class=\"top-btn\" title=\"" + helpLabel + "\" aria-label=\"" + helpLabel + "\">" + helpIconSvg + "</a></nav>";

        String pageTitleTag = (title != null && !title.isEmpty()) ? title : (siteTitle != null ? siteTitle : "");
        String resolvedLang = (pageLang != null && pageLang.matches("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8})*")) ? pageLang : Locale.getDefault().getLanguage();
        String safeLang = Html.escapeHtml(resolvedLang);

        boolean isDarkTheme = Color.luminance(HelperUtils.AppColors.colorSurface) < 0.5f;
        String schemeVal = isDarkTheme ? "dark" : "light";

        return "<!DOCTYPE html><html lang=\"" + safeLang + "\" data-foss-reader=\"1\"><head>" +
                "<meta charset=\"utf-8\"><base href=\"" + Html.escapeHtml(currentUrl) + "\"><title>" + pageTitleTag + "</title>" +
                "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"><meta name=\"color-scheme\" content=\"" + schemeVal + "\">" +
                "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; img-src * data: blob: http: https:; style-src 'unsafe-inline'; script-src 'unsafe-inline';\">" +
                "<style>" +

                ":root { color-scheme: " + schemeVal + "; --bg: " + bg + "; --surface: " + surface + "; --card: " + card + "; --quote-bg: " + quoteBg + "; --quote-text: " + quoteText + "; --text: " + text + "; --muted: " + muted + "; --accent: " + accent + "; --border: " + border + "; --selection: " + selection + "; --error: " + errorColor + "; }" +
                "* { box-sizing: border-box; -webkit-tap-highlight-color: var(--selection); } ::selection { background: var(--selection); }" +
                "html { background-color: var(--bg) !important; }" +
                "body { max-width: 62ch; margin: 0 auto; padding: 76px 16px 64px 16px; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif; font-size: 17.5px; line-height: 1.66; color: var(--text) !important; background-color: var(--bg) !important; word-wrap: break-word; -webkit-font-smoothing: antialiased; }" +
                ".top-actions { position: fixed; top: 16px; right: 16px; z-index: 1000; display: flex; align-items: center; gap: 8px; }" +
                ".top-btn { position: relative; overflow: hidden; display: inline-flex; align-items: center; justify-content: center; width: 44px; height: 44px; border-radius: 50%; background: var(--card); -webkit-backdrop-filter: blur(8px); backdrop-filter: blur(8px); color: var(--text); border: 1px solid var(--border); text-decoration: none; cursor: pointer; box-shadow: 0 2px 8px rgba(0,0,0,0.22); }" +
                ".top-btn svg { width: 20px; height: 20px; position: relative; z-index: 1; pointer-events: none; }" +
                ".top-btn::after { content: \"\"; position: absolute; inset: 0; border-radius: 50%; background: var(--text); opacity: 0; transform: scale(0); transition: transform 0.35s ease-out, opacity 0.45s ease-out; pointer-events: none; }" +
                ".top-btn:active::after { transform: scale(1.6); opacity: 0.16; transition: 0s; }" +
                ".sr-only { position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; clip: rect(0, 0, 0, 0); white-space: nowrap; border: 0; }" +
                ".article-header { margin-bottom: 20px; }" +
                ".meta { display: inline-flex; flex-direction: column; gap: 5px; max-width: 100%; background-color: var(--card); border: 1px solid var(--border); padding: 10px 14px; border-radius: 12px; font-size: 0.78em; line-height: 1.42; letter-spacing: 0.03em; margin-bottom: 14px; }" +
                ".meta:last-child { margin-bottom: 0; }" +
                ".meta-row-site { display: flex; align-items: center; min-width: 0; max-width: 100%; text-transform: uppercase; color: var(--accent); font-weight: 700; }" +
                ".meta-ellipsis { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; display: block; min-width: 0; }" +
                ".meta-row-section { display: block; max-width: 100%; color: var(--text); font-weight: 700; white-space: normal; overflow-wrap: anywhere; }" +
                ".meta-row-details { display: flex; flex-wrap: wrap; align-items: center; gap: 2px 14px; overflow: hidden; min-width: 0; color: var(--muted); font-weight: 400; }" +
                ".meta-item { position: relative; display: inline-flex; align-items: center; }" +
                ".meta-item + .meta-item::before { content: \"•\"; position: absolute; left: -9px; opacity: 0.5; pointer-events: none; }" +
                ".meta-item svg { display: inline-block; margin-right: 4px; flex-shrink: 0; }" +
                "h1 { font-size: 1.50em; line-height: 1.24; font-weight: 800; letter-spacing: -0.015em; color: var(--text); margin: 0; }" +
                ".article-header + p { font-size: 1.05em; line-height: 1.60; font-weight: 500; color: var(--text); margin-bottom: 24px; }" +
                "h2 { font-size: 1.18em; line-height: 1.32; font-weight: 700; letter-spacing: -0.01em; color: var(--accent); margin: 24px 0 8px 0; }" +
                "h3, h4 { font-size: 1.05em; line-height: 1.38; font-weight: 700; color: var(--text); margin: 24px 0 8px 0; }" +
                "p, li, blockquote, .overview-card-desc { -webkit-hyphens: auto; hyphens: auto; hyphenate-limit-chars: 6 3 2; } " +
                "h1, h2, h3, h4, pre, code, .meta { -webkit-hyphens: none; hyphens: none; } " +
                "p { margin: 0 0 16px 0; } a { color: var(--accent); text-decoration: underline; text-decoration-thickness: 1.5px; text-underline-offset: 3px; overflow-wrap: anywhere; }" +
                "ul, ol { margin: 24px 0; padding: 12px 16px 12px 32px; background: var(--card); border-radius: 12px; border: 1px solid var(--border); }" +
                "li { margin-bottom: 8px; } li:last-child { margin-bottom: 0; } li::marker { color: var(--accent); font-weight: 700; }" +
                "aside { margin: 24px 0; padding: 16px; background: var(--quote-bg); color: var(--quote-text); border-radius: 12px; border: 1px solid var(--border); border-top: 4px solid var(--accent); font-size: 0.95em; }" +
                "aside > *:first-child { margin-top: 0; } aside > *:last-child { margin-bottom: 0; }" +
                "figure { margin: 24px auto; padding: 0; background: var(--card); border-radius: 6px; border: 1px solid var(--border); overflow: hidden; text-align: center; width: fit-content; max-width: 100%; }" +
                "figure * { margin-top: 0 !important; margin-bottom: 0 !important; } figure *:empty:not(img):not(svg):not(svg *) { display: none !important; }" +
                "figcaption { font-size: 0.80em; line-height: 1.45; color: var(--muted); padding: 12px 16px; text-align: left; border-top: 1px solid var(--border); overflow-wrap: anywhere; }" +
                "figcaption small, figcaption cite, figcaption span:last-child { display: block; margin-top: 4px !important; font-size: 0.92em; opacity: 0.82; } figcaption:empty { display: none !important; }" +
                "img { width: auto !important; max-width: 100% !important; height: auto !important; border-radius: 6px; border: 1px solid var(--border); margin: 24px auto; display: block; font-size: 0.78em; line-height: 1.45; font-style: italic; color: var(--muted); opacity: 0.88; padding: 0; }" +
                "figure img { margin: 0 auto !important; border: none !important; border-radius: 0 !important; width: auto !important; max-width: 100% !important; height: auto !important; display: block; padding: 0 !important; }" +
                "img.reader-inline-img { max-width: 100%; width: auto; height: auto; vertical-align: middle; border: none; border-radius: 0; margin: 0 2px; display: inline-block; padding: 0 !important; opacity: 1; }" +
                "img.reader-favicon { width: 16px !important; height: 16px !important; margin: 0 !important; border: none !important; border-radius: 4px !important; display: inline-block !important; flex-shrink: 0; opacity: 1 !important; padding: 0 !important; }" +
                "img.overview-card-img { display: block !important; margin: 0 auto !important; border: none !important; border-radius: 0 !important; width: auto !important; max-width: 100% !important; height: auto !important; opacity: 1 !important; }" +
                ".overview-card { position: relative; margin: 12px 0; border: 1px solid var(--border); border-radius: 12px; overflow: hidden; background: var(--card); }" +
                ".overview-card-link { color: inherit; text-decoration: none; } .overview-card-link::after { content: \"\"; position: absolute; inset: 0; z-index: 10; }" +
                "a.reader-img-link { display: block; text-decoration: none; border: none; } a img { pointer-events: auto; }" +
                "blockquote { position: relative; margin: 24px 0; padding: 16px; background: var(--quote-bg); border-left: 4px solid var(--accent); border-radius: 0 12px 12px 0; font-style: italic; color: var(--quote-text); }" +
                "blockquote blockquote { margin: 0; padding: 0; border-left: none; background: transparent; } blockquote p:last-child { margin-bottom: 0; }" +
                "q { font-style: italic; color: var(--muted); }" +
                "code { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 0.86em; background: var(--surface); padding: 2px 6px; border-radius: 6px; color: var(--accent); }" +
                "pre { position: relative; margin: 24px 0; padding: 38px 16px 14px 16px; background: var(--surface); border: none; border-radius: 12px; overflow-x: auto; line-height: 1.48; }" +
                "pre::before { content: \"\"; position: absolute; top: 14px; left: 16px; width: 9px; height: 9px; border-radius: 50%; background: var(--muted); opacity: 0.45; box-shadow: 15px 0 0 var(--muted), 30px 0 0 var(--muted); }" +
                "pre code { background: transparent; padding: 0; font-size: 0.84em; color: var(--text); }" +
                ".copy-code-btn { position: absolute; top: 0; right: 0; display: inline-flex; align-items: center; justify-content: center; width: 48px; height: 48px; padding: 0; border: none; background: transparent; cursor: pointer; }" +
                ".copy-code-pill { display: inline-flex; align-items: center; justify-content: center; width: 28px; height: 28px; border: 1px solid var(--border); border-radius: 8px; background: var(--card); color: var(--text); }" +
                ".copy-code-pill svg { width: 14px; height: 14px; pointer-events: none; }" +
                ".reader-img-zoom-wrap { position: relative; display: block; margin: 0; padding: 0; }" +
                ".reader-img-zoom-btn { position: absolute; right: 0; bottom: 0; width: 48px; height: 48px; max-height: 100%; display: inline-flex; align-items: flex-end; justify-content: flex-end; padding: 6px; text-decoration: none; z-index: 5; }" +
                ".reader-img-zoom-pill { display: inline-flex; align-items: center; justify-content: center; width: 22px; height: 22px; border: 1px solid var(--border); border-radius: 6px; background: var(--card); color: var(--text); opacity: 0.72; box-shadow: 0 1px 3px rgba(0,0,0,0.16); transition: opacity 0.15s ease; }" +
                ".reader-img-zoom-btn:active .reader-img-zoom-pill, .reader-img-zoom-btn:focus-visible .reader-img-zoom-pill { opacity: 1; }" +
                ".reader-img-zoom-pill svg { width: 12px; height: 12px; pointer-events: none; }" +
                "details { margin: 24px 0; padding: 12px 16px; background: var(--card); border: 1px solid var(--border); border-radius: 12px; }" +
                "summary { font-weight: 700; color: var(--accent); cursor: pointer; }" +
                "hr { border: none; height: 1px; background: var(--border); margin: 24px auto; width: 40%; }" +
                "table { width: 100%; border-collapse: collapse; margin: 24px 0; font-size: 0.88em; background: var(--card); border-radius: 6px; overflow: hidden; display: block; overflow-x: auto; }" +
                "th { background: var(--surface); color: var(--text); font-weight: 700; } th, td { border: 1px solid var(--border); padding: 8px 12px; text-align: left; }" +
                ".top-btn, .reader-info-btn, .copy-code-btn { -webkit-touch-callout: none; user-select: none; }" +
                "a:focus-visible, button:focus-visible, summary:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }" +
                ".reader-toast { position: fixed; bottom: 24px; left: 50%; transform: translate(-50%, 16px); background: var(--surface); color: var(--text); border: 1px solid var(--border); padding: 8px 16px; border-radius: 999px; font-size: 0.84em; font-weight: 600; box-shadow: 0 4px 14px rgba(0,0,0,0.28); opacity: 0; pointer-events: none; transition: opacity 0.2s ease, transform 0.2s ease; z-index: 2000; white-space: nowrap; }" +
                ".reader-toast.show { opacity: 1; transform: translate(-50%, 0); }" +
                "@media (prefers-reduced-motion: reduce) { .top-btn::after, .reader-toast { transition: none !important; } }" +
                "</style></head><body>" + topActionBar +
                "<header class=\"article-header\">" + metaBox + headingHtml + "</header><main>" + content + "</main>" +
                "<div id=\"reader-toast\" class=\"reader-toast\" role=\"status\" aria-live=\"polite\"></div>" +
                "<script>(function(){function initReaderUi(){" +
                "var label=" + JSONObject.quote(copyLabelRaw) + ";" +
                "var copySvg='<svg aria-hidden=\"true\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><rect x=\"9\" y=\"9\" width=\"13\" height=\"13\" rx=\"2\" ry=\"2\"></rect><path d=\"M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1\"></path></svg>';" +
                "var checkSvg='<svg aria-hidden=\"true\" viewBox=\"0 0 24 24\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2.4\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><polyline points=\"20 6 9 17 4 12\"></polyline></svg>';" +
                "function showToast(msg){var t=document.getElementById('reader-toast');if(!t)return;t.textContent=msg;t.classList.add('show');clearTimeout(window.__rt);window.__rt=setTimeout(function(){t.classList.remove('show');},1800);}" +
                "document.querySelectorAll('.org-src-container > code, main > code, p > code:only-child').forEach(function(c){" +
                "  if(c.closest('pre'))return;" +
                "  var isOrg=c.parentElement&&c.parentElement.classList.contains('org-src-container');" +
                "  var isBlock=isOrg||c.querySelector('br')||c.innerText.indexOf('\\n')!==-1;" +
                "  if(!isBlock)return;" +
                "  var pre=document.createElement('pre');" +
                "  var target=isOrg?c.parentElement:c;" +
                "  target.parentNode.replaceChild(pre,target);" +
                "  pre.appendChild(c);" +
                "});" +
                "document.querySelectorAll('pre').forEach(function(pre){" +
                "  if(pre.querySelector('.copy-code-btn'))return;" +
                "  var codeEl=pre.querySelector('code');" +
                "  var txt=(codeEl?codeEl.innerText:pre.innerText).trim();" +
                "  var a=document.createElement('a');a.className='copy-code-btn';a.setAttribute('role','button');a.setAttribute('aria-label',label);a.title=label;" +
                "  a.href='https://' + 'reader-copy.invalid' + String.fromCharCode(63) + 'text' + String.fromCharCode(61) + encodeURIComponent(txt);" +
                "  a.innerHTML='<span class=\"copy-code-pill\">'+copySvg+'</span>';" +
                "  a.addEventListener('click',function(){" +
                "    var ta=document.createElement('textarea');ta.value=txt;ta.setAttribute('readonly','');ta.style.cssText='position:fixed;top:0;left:0;width:1px;height:1px;opacity:0;';document.body.appendChild(ta);ta.select();try{document.execCommand('copy');}catch(e){}document.body.removeChild(ta);" +
                "    a.innerHTML='<span class=\"copy-code-pill\">'+checkSvg+'</span>';" +
                "    showToast(label);" +
                "    setTimeout(function(){a.innerHTML='<span class=\"copy-code-pill\">'+copySvg+'</span>';},1500);" +
                "  });" +
                "  pre.appendChild(a);" +
                "});" +
                "window.__rImgErr=function(im){" +
                "  if(!im||!im.parentNode)return;" +
                "  var u=im.getAttribute('src');if(!u)return;" +
                "  if(!im.dataset.queryStripped&&u.indexOf('?')!==-1){" +
                "    im.dataset.queryStripped='1';" +
                "    im.setAttribute('src',u.split('?')[0]);" +
                "    return;" +
                "  }" +
                "  if(!im.dataset.noRefTried){im.dataset.noRefTried='1';im.referrerPolicy='no-referrer';im.removeAttribute('src');setTimeout(function(){im.setAttribute('src',u);},30);return;}" +
                "  var alt=(im.getAttribute('alt')||'').trim();" +
                "  var fig=im.closest('figure');" +
                "  if(alt.length>=5){" +
                "    var box=document.createElement('div');box.style.cssText='padding:14px 16px;background:var(--surface);color:var(--muted);font-size:0.85em;font-style:italic;text-align:left;';" +
                "    if(!fig)box.style.cssText+='margin:24px 0;border-radius:6px;border:1px solid var(--border);';" +
                "    box.textContent=alt;im.replaceWith(box);" +
                "  }else{" +
                "    im.remove();if(fig&&!fig.querySelector('img')&&fig.textContent.trim().length===0)fig.remove();" +
                "  }" +
                "};" +
                "document.querySelectorAll('main img:not(.reader-inline-img)').forEach(function(im){if(im.complete&&im.naturalWidth===0)window.__rImgErr(im);});" +
                "}if(document.readyState==='loading'){document.addEventListener('DOMContentLoaded',initReaderUi);}else{initReaderUi();}" +
                "})();</script></body></html>";
    }
}
