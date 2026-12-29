# SRA for Windows (Companion App)

Desktop companion for Windows 10/11 matching the SRA Android app features:

- **Home & Firebase Sync**: Connects to your Firebase Realtime Database (`proxy_signal`, `auto_clicker_p1..pN`, and `otp_signal`).
- **Proxy Profiles**: Manage HTTP / SOCKS5 profiles, test reachability, toggle Windows System Proxy, and **Import/Export** JSON or URI backups shared with the Android app.
- **Auto Clicker (`P1`, `P2`, `P3`, ... `PN`)**: Capture mouse targets, run multiple profiles concurrently, and auto-listen on `auto_clicker_pN` without editing code when you add new profiles.
- **Hot-Reader**: Fetch OTPs via direct Microsoft Graph plain-text + raw MIME ("View message source") for Arabic & English emails, or Smail1s, with strict Firebase `otp_signal` auto-copy.
- **MTOOL**: C-USER Extractor, LIVE UID Batch Checker, Notepad, and Random Password Generator.

## Quick Start on Windows

1. Install **Python 3.10+** (check *"Add Python to PATH"*).
2. Double-click **`run_windows.bat`** to launch immediately.
3. Optional: Double-click **`build_exe.bat`** to build a standalone **`dist\SRA-Windows.exe`**.

## Firebase Configuration

Paste your Firebase Realtime Database URL (e.g. `https://<project-id>.firebaseio.com`) inside the **Home & Firebase** tab and click **Save & Connect**. If this folder is inside the exported project repo, it auto-detects the URL from `../app/google-services.json` when available.

## Contact Developer

Telegram: https://t.me/shahariyaa
