<p align="center">
  <img src="fastlane/metadata/android/en-US/images/featuresGraphic.png" width="700" alt="FOSS Browser banner on a cream background. Left: Text reading FOSS Browser - free and open source software, underlined by a thin line and your privacy | your data. Right: Circular olive-green logo featuring a keyhole silhouette."/>
</p>

<p align="center">
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/CHANGELOG.md"><strong>Changelog</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/issues"><strong>Issues</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/LICENSE.md"><strong>License</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/PRIVACY.md"><strong>Privacy</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/README.md"><strong>README</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/releases"><strong>Releases</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/SCREENSHOTS.md"><strong>Screenshots</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki"><strong>Wiki</strong></a>
  <br>
</p>

<br>

> **A lightweight, privacy-focused Android browser built on the Android WebView.**  
> **FOSS Browser** combines per-site privacy controls, a clean Reader & Overview mode, background media playback, and easy one-handed navigation — without the bloat of heavy browser engines.


### Why Free & Open Source?

Software that respects your privacy should not be a black box. Licensed under **GPL-3.0**, FOSS Browser guarantees your **Four Essential Freedoms**:

- 🚀 **Run:** Use the browser freely for any purpose.
- 🔍 **Study & Change:** Inspect and modify the full source code anytime.
- 📦 **Redistribute:** Share exact copies with friends or the community.
- 🛠️ **Improve & Share:** Distribute your own modified versions (and keep them open for everyone).

---

### Key Features

#### 🛡️ Privacy & Per-Site Control
Set up a global **Standard Profile** and save custom rules for individual websites — toggle JavaScript, cookies, AdBlock, fingerprint protection, and permissions (like camera or location) per site.

* **Built-in AdBlock:** Updates automatically in the background using trusted blocklists (e.g., Steven Black, HaGeZi) or your own custom lists.
* **Cookie & Banner Blocking:** Block third-party cookies, automatically reject cookie consent banners, and hide annoying *"Install our app"* pop-ups.
* **Anti-Tracking:** Remove tracking tags from links (`?utm_...`, `?fbclid=...`), send Global Privacy Control signals (`Sec-GPC: 1`), hide the app identifier (`X-Requested-With`), and enable fingerprint protection.
* **Clean Exit:** Automatically clear your history, cookies, cache, and site data when closing the app, and optionally disable Android Autofill.
* **Zero Telemetry:** No analytics, no tracking, and no data collection. Read the full [Privacy Policy](/Gaukler_Faun/FOSS_Browser/src/branch/master/PRIVACY.md).

#### 📖 Distraction-Free Reader Mode
Turn cluttered news sites, blogs, and encyclopedias into a calm, fast reading view that works even when JavaScript is disabled.

* **Clean Article & Wiki View:** Extracts the main article (using Mozilla Readability alongside dedicated support for Wikipedia, structured article data, and image galleries) — removing ads, comment sections, promo boxes, and duplicate images while keeping quotes, captions, and useful info like source, word count, date, and author.
* **Auto-Generated Table of Contents:** Automatically adds a collapsible, translated Table of Contents to longer articles and wiki pages across 29+ languages so you can jump straight to any chapter.
* **Homepage Overview Mode:** Automatically turns news homepages and overview pages into a clean card feed with article previews, thumbnails, and an article counter.
* **Safe & Accessible (WCAG 2.1 AA):** Removes hidden scripts and unsafe links before showing the page, blocks external trackers via strict security rules (CSP), and marks paywalled articles (lock icon) or removed media players (play icon) so you can open the original page with one tap.

#### 🎧 Background Media Playback
Keep audio streams and web media playing smoothly in the background, even when switching apps or turning off your screen.

* **Background Player Service:** Can be enabled in the settings and hands off media streams to a dedicated Android background player so playback continues without interruption.
* **Lightweight & Automatic Cleanup:** Automatically stops playback, frees up battery and memory, and closes the notification when the stream ends, runs into an error, or when you swipe away the player notification.
* **Supported Media:** Works best with direct HTML5 audio/video files, podcasts, and web radio streams. Complex streaming players (such as YouTube) and external `<iframe>` embeds are not supported by the background player.

#### 📱 One-Handed UI & Power Tools
Designed with **Material You**, FOSS Browser adapts to your Day/Night theme and Android 12+ wallpaper colors — placing all controls within easy thumb reach at the bottom of your screen.

* **Smart Toolbar & Gestures:** Hides automatically while scrolling and supports nearly 20 customizable actions via **4-way swipe gestures** and **long-press shortcuts**.
* **Bookmark Filters:** Organize large bookmark collections with color-coded labels (e.g., *News*, *Work*, *Shopping*) and open them by long-pressing the bookmark icon.
* **Tab & Session Control:** Open external links silently in background tabs, restore open tabs after a reboot, keep the screen awake while reading, or turn on the playful **Cat Mode** 😺.
* **Local Backups:** Export and restore your bookmarks, history, saved site rules, and settings offline whenever you switch phones.

#### ♿ Accessibility & Languages
FOSS Browser is built to be inclusive, comfortable to read, and accessible to everyone:

* **Screen Reader Support (WCAG 2.1 AA) & Visual Comfort:** Uses clear page structure, translated screen-reader labels, large touch targets, visible keyboard focus outlines, and helpful button tooltips across the Reader Mode. Automatically matches your system's Material light or dark theme, respects your system's reduced-motion setting, and includes a built-in Night Mode for websites.
* **29 Supported Languages:** Available in 29 languages (including right-to-left support for Arabic, Persian, and Hebrew). Missing your language or spotted a translation mistake? Please [open an issue](/Gaukler_Faun/FOSS_Browser/issues) so we can add or fix it!

<p align="center">
  🇬🇧 English · 🇸🇦 العربية · 🖖 tlhIngan Hol · 🇨🇿 Čeština · 🇩🇪 Deutsch · 🇬🇷 Ελληνικά · 🌍 Esperanto · 🇪🇸 Español · 🇪🇪 Eesti · 🇮🇷 فارسی · 🇫🇷 Français · 🇮🇱 עברית · 🇭🇺 Magyar · 🇮🇩 Bahasa Indonesia · 🇮🇹 Italiano · 🇯🇵 日本語 · 🇳🇱 Nederlands · 🇵🇱 Polski · 🇵🇹 Português · 🇷🇴 Română · 🇷🇺 Русский · 🇭🇷 Srpskohrvatski · 🇷🇸 Српски · 🇸🇪 Svenska · 🇹🇷 Türkçe · 🇺🇦 Українська · 🇻🇳 Tiếng Việt · 🇨🇳 简体中文 · 🇹🇼 繁體中文
</p>

---

<p align="center">
  <strong>UI</strong> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Context-menu"><strong>Context menu</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Filter-Dialog"><strong>Filter-Dialog</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Main-screen"><strong>Main screen</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Overview"><strong>Overview</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Reading-mode"><strong>Reader mode</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Search-Dialog.-"><strong>Search-Dialog</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Settings-Dialog.-"><strong>Settings-Dialog</strong></a>
  <br><br>
  <strong>Settings</strong> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Backup"><strong>Backup</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Bookmark-filter"><strong>Bookmark filter</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Browser-settings"><strong>Browser</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Delete"><strong>Delete</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Gestures"><strong>Gestures</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Menu"><strong>Menu</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Saved-websites"><strong>Saved websites</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki/Edit-standard-profile"><strong>Standard profile</strong></a>
  <br><br>
  <strong>Links</strong> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/CHANGELOG.md"><strong>Changelog</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/issues"><strong>Issues</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/LICENSE.md"><strong>License</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/PRIVACY.md"><strong>Privacy</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/README.md"><strong>README</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/releases"><strong>Releases</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/src/branch/master/SCREENSHOTS.md"><strong>Screenshots</strong></a> &nbsp;•&nbsp;
  <a href="/Gaukler_Faun/FOSS_Browser/wiki"><strong>Wiki</strong></a>
  <br><br>
  📦 <a href="https://f-droid.org" target="_blank" rel="noopener noreferrer"><strong>Get it on F-Droid</strong></a> &nbsp;•&nbsp;
  ☕ <a href="https://paypal.me" target="_blank" rel="noopener noreferrer"><strong>Support via PayPal</strong></a>
</p>
