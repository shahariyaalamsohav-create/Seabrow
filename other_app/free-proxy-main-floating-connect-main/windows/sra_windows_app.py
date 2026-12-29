"""SRA for Windows — Desktop Companion App (Python / Tkinter).

Features matching the SRA Android app:
- Home & Firebase Realtime Database listener (`proxy_signal`, `auto_clicker_p1..pN`, `otp_signal`)
- Windows System Proxy connect/disconnect (HTTP/SOCKS5) via Internet Settings registry
- Proxy Profiles with JSON/URI import & export (compatible with SRA Android backups)
- Multi-profile Auto Clicker (P1, P2, P3, + dynamic P4+) running concurrently
- Hot-Reader OTP fetcher (Smail1s, DongVanFB, Direct Microsoft Graph plain-text + raw MIME)
- MTOOL suite: C-USER extractor, LIVE UID batch checker, Notepad, Random Password generator
"""

from __future__ import annotations

import ctypes
import json
import os
import sys
import threading
import time
import urllib.parse
import uuid
import webbrowser
from dataclasses import asdict
from pathlib import Path
from typing import Any, Dict, List, Optional

import tkinter as tk
from tkinter import filedialog, messagebox, scrolledtext, simpledialog, ttk

from sra_core import (
    AutoClickerProfile,
    ClickTarget,
    ProxyProfile,
    default_clicker_profiles,
    export_profiles_json,
    export_profiles_uri_lines,
    extract_c_users,
    extract_otp_code,
    extract_plain_text_from_mime_source,
    generate_passwords,
    merge_proxy_profiles,
    normalize_email,
    parse_profile_node_signal,
    parse_proxy_import,
    parse_proxy_signal_value,
    parse_uid_inputs,
    test_proxy_connection,
)

try:
    import requests
except ImportError:  # pragma: no cover
    requests = None  # type: ignore

try:
    import pyautogui
    pyautogui.FAILSAFE = True
except ImportError:  # pragma: no cover
    pyautogui = None  # type: ignore

APP_DIR = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent))
DATA_DIR = Path(os.environ.get("APPDATA", str(Path.home()))) / "SRA_Windows"
CONFIG_FILE = DATA_DIR / "config.json"
PROFILES_FILE = DATA_DIR / "proxy_profiles.json"
CLICKER_FILE = DATA_DIR / "clicker_profiles.json"
NOTEPAD_FILE = DATA_DIR / "notepad.txt"

BG_DARK = "#10141B"
CARD_BG = "#181E28"
ACCENT = "#4C8BF5"
GREEN = "#2ECC71"
AMBER = "#F5A623"
RED = "#EF5350"
TEXT_MAIN = "#E8EEF7"
TEXT_MUTED = "#98A4B5"
CONTACT_URL = "https://t.me/shahariyaa"


# ---------------------------------------------------------------------------
# Windows System Proxy Helper
# ---------------------------------------------------------------------------

def set_windows_system_proxy(enabled: bool, profile: Optional[ProxyProfile] = None) -> tuple[bool, str]:
    if sys.platform != "win32":
        return False, "System proxy toggle is only available on Windows."
    try:
        import winreg  # type: ignore

        key_path = r"Software\Microsoft\Windows\CurrentVersion\Internet Settings"
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, key_path, 0, winreg.KEY_SET_VALUE) as key:
            if enabled and profile is not None:
                server = f"socks={profile.host}:{profile.port}" if profile.type.upper() == "SOCKS5" else f"{profile.host}:{profile.port}"
                winreg.SetValueEx(key, "ProxyEnable", 0, winreg.REG_DWORD, 1)
                winreg.SetValueEx(key, "ProxyServer", 0, winreg.REG_SZ, server)
                winreg.SetValueEx(key, "ProxyOverride", 0, winreg.REG_SZ, "<local>;localhost;127.*")
                msg = f"System proxy ON: {server}"
            else:
                winreg.SetValueEx(key, "ProxyEnable", 0, winreg.REG_DWORD, 0)
                msg = "System proxy OFF"

        # Notify WinINet immediately so browsers pick up the change
        wininet = ctypes.windll.Wininet
        wininet.InternetSetOptionW(0, 39, 0, 0)  # INTERNET_OPTION_SETTINGS_CHANGED
        wininet.InternetSetOptionW(0, 37, 0, 0)  # INTERNET_OPTION_REFRESH
        return True, msg
    except Exception as exc:
        return False, f"Windows proxy error: {exc}"


# ---------------------------------------------------------------------------
# Persistence Helpers
# ---------------------------------------------------------------------------

def _ensure_data_dir() -> None:
    DATA_DIR.mkdir(parents=True, exist_ok=True)


def _auto_detect_firebase_url() -> str:
    candidate = Path(__file__).resolve().parent.parent / "app" / "google-services.json"
    if candidate.is_file():
        try:
            data = json.loads(candidate.read_text(encoding="utf-8"))
            url = str(data.get("project_info", {}).get("firebase_url") or "").strip()
            if url:
                return url.rstrip("/")
        except Exception:
            pass
    return os.environ.get("FIREBASE_DATABASE_URL", "").strip().rstrip("/")


def load_config() -> Dict[str, Any]:
    _ensure_data_dir()
    cfg = {
        "firebase_database_url": _auto_detect_firebase_url(),
        "poll_interval_seconds": 2.0,
        "auto_copy_firebase_otp_only": True,
        "active_proxy_id": "",
    }
    if CONFIG_FILE.is_file():
        try:
            cfg.update(json.loads(CONFIG_FILE.read_text(encoding="utf-8")))
        except Exception:
            pass
    return cfg


def save_config(cfg: Dict[str, Any]) -> None:
    _ensure_data_dir()
    CONFIG_FILE.write_text(json.dumps(cfg, indent=2), encoding="utf-8")


def load_proxy_profiles() -> List[ProxyProfile]:
    _ensure_data_dir()
    if PROFILES_FILE.is_file():
        try:
            return parse_proxy_import(PROFILES_FILE.read_text(encoding="utf-8"))
        except Exception:
            pass
    return []


def save_proxy_profiles(profiles: List[ProxyProfile]) -> None:
    _ensure_data_dir()
    PROFILES_FILE.write_text(export_profiles_json(profiles), encoding="utf-8")


def load_clicker_profiles() -> List[AutoClickerProfile]:
    _ensure_data_dir()
    if CLICKER_FILE.is_file():
        try:
            raw = json.loads(CLICKER_FILE.read_text(encoding="utf-8"))
            result: List[AutoClickerProfile] = []
            for item in raw:
                targets = [
                    ClickTarget(
                        id=int(t["id"]),
                        x=int(t["x"]),
                        y=int(t["y"]),
                        delay_ms=max(40, int(t.get("delay_ms", 300))),
                    )
                    for t in item.get("targets", [])
                ]
                result.append(
                    AutoClickerProfile(
                        id=str(item["id"]),
                        number=int(item["number"]),
                        name=str(item["name"]),
                        targets=targets,
                    )
                )
            if result:
                return result
        except Exception:
            pass
    return default_clicker_profiles()


def save_clicker_profiles(profiles: List[AutoClickerProfile]) -> None:
    _ensure_data_dir()
    data = [
        {
            "id": p.id,
            "number": p.number,
            "name": p.name,
            "targets": [asdict(t) for t in p.targets],
        }
        for p in profiles
    ]
    CLICKER_FILE.write_text(json.dumps(data, indent=2), encoding="utf-8")


# ---------------------------------------------------------------------------
# Main GUI Application
# ---------------------------------------------------------------------------

class SRAWindowsApp(tk.Tk):
    def __init__(self) -> None:
        super().__init__()
        self.title("SRA for Windows")
        self.geometry("980x680")
        self.minsize(840, 580)
        self.configure(bg=BG_DARK)

        self.config_data = load_config()
        self.proxy_profiles: List[ProxyProfile] = load_proxy_profiles()
        self.clicker_profiles: List[AutoClickerProfile] = load_clicker_profiles()
        self.proxy_connected = False

        # Concurrent Auto Clicker state
        self.tap_lock = threading.Lock()
        self.clicker_stop_events: Dict[str, threading.Event] = {}
        self.selected_clicker_id = self.clicker_profiles[0].id

        # Firebase REST polling state
        self.firebase_running = False
        self.firebase_stop_event = threading.Event()
        self.last_proxy_sig: Optional[str] = None
        self.last_profile_sigs: Dict[str, str] = {}
        self.last_otp_sig: Optional[str] = None
        self.active_firebase_email: str = ""

        self._configure_styles()
        self._build_ui()
        self.protocol("WM_DELETE_WINDOW", self._on_close)

        if self.config_data.get("firebase_database_url"):
            self._start_firebase_polling()

    def _configure_styles(self) -> None:
        style = ttk.Style(self)
        style.theme_use("clam")
        style.configure("TFrame", background=BG_DARK)
        style.configure("Card.TFrame", background=CARD_BG)
        style.configure("TLabel", background=BG_DARK, foreground=TEXT_MAIN, font=("Segoe UI", 10))
        style.configure("Card.TLabel", background=CARD_BG, foreground=TEXT_MAIN, font=("Segoe UI", 10))
        style.configure("Muted.TLabel", background=CARD_BG, foreground=TEXT_MUTED, font=("Segoe UI", 9))
        style.configure("Title.TLabel", background=BG_DARK, foreground=TEXT_MAIN, font=("Segoe UI", 15, "bold"))
        style.configure("TButton", background="#243044", foreground=TEXT_MAIN, padding=(10, 6), borderwidth=0)
        style.map("TButton", background=[("active", "#31425E")])
        style.configure("Accent.TButton", background=ACCENT, foreground="#FFFFFF", padding=(12, 7))
        style.map("Accent.TButton", background=[("active", "#3A74D8")])
        style.configure("Danger.TButton", background=RED, foreground="#FFFFFF", padding=(12, 7))
        style.configure("TNotebook", background=BG_DARK, borderwidth=0)
        style.configure("TNotebook.Tab", background=CARD_BG, foreground=TEXT_MUTED, padding=(14, 8), font=("Segoe UI", 10, "bold"))
        style.map("TNotebook.Tab", background=[("selected", ACCENT)], foreground=[("selected", "#FFFFFF")])
        style.configure("TEntry", fieldbackground="#0F141D", foreground=TEXT_MAIN, insertcolor=TEXT_MAIN)
        style.configure("TCombobox", fieldbackground="#0F141D", foreground=TEXT_MAIN)

    def _build_ui(self) -> None:
        header = ttk.Frame(self, padding=(16, 12))
        header.pack(fill="x")
        ttk.Label(header, text="SRA for Windows", style="Title.TLabel").pack(side="left")

        contact_btn = ttk.Button(
            header,
            text="Contact Developer (t.me/shahariyaa)",
            command=lambda: webbrowser.open(CONTACT_URL),
        )
        contact_btn.pack(side="right")

        self.notebook = ttk.Notebook(self)
        self.notebook.pack(fill="both", expand=True, padx=12, pady=(0, 8))

        self.tab_home = ttk.Frame(self.notebook, padding=14)
        self.tab_profiles = ttk.Frame(self.notebook, padding=14)
        self.tab_clicker = ttk.Frame(self.notebook, padding=14)
        self.tab_hotreader = ttk.Frame(self.notebook, padding=14)
        self.tab_mtool = ttk.Frame(self.notebook, padding=14)

        self.notebook.add(self.tab_home, text="Home & Firebase")
        self.notebook.add(self.tab_profiles, text="Proxy Profiles")
        self.notebook.add(self.tab_clicker, text="Auto Clicker")
        self.notebook.add(self.tab_hotreader, text="Hot-Reader")
        self.notebook.add(self.tab_mtool, text="MTOOL")

        self._build_home_tab()
        self._build_profiles_tab()
        self._build_clicker_tab()
        self._build_hotreader_tab()
        self._build_mtool_tab()

        self.status_var = tk.StringVar(value="Ready")
        status_bar = tk.Label(
            self,
            textvariable=self.status_var,
            bg="#0C1016",
            fg=TEXT_MUTED,
            anchor="w",
            padx=12,
            pady=4,
            font=("Segoe UI", 9),
        )
        status_bar.pack(fill="x", side="bottom")

    # ------------------------------------------------------------------ Home Tab
    def _build_home_tab(self) -> None:
        card = ttk.Frame(self.tab_home, style="Card.TFrame", padding=16)
        card.pack(fill="x", pady=(0, 12))

        self.proxy_status_label = tk.Label(
            card, text="Disconnected", bg=CARD_BG, fg=TEXT_MUTED, font=("Segoe UI", 20, "bold")
        )
        self.proxy_status_label.pack(anchor="w")

        self.active_profile_label = ttk.Label(card, text="Active profile: None", style="Muted.TLabel")
        self.active_profile_label.pack(anchor="w", pady=(4, 12))

        btn_row = ttk.Frame(card, style="Card.TFrame")
        btn_row.pack(anchor="w")
        self.connect_btn = ttk.Button(btn_row, text="Connect Proxy", style="Accent.TButton", command=self._toggle_proxy)
        self.connect_btn.pack(side="left", padx=(0, 8))
        ttk.Button(btn_row, text="Stop All Clickers", style="Danger.TButton", command=self._stop_all_clickers).pack(side="left")

        fb_card = ttk.Frame(self.tab_home, style="Card.TFrame", padding=16)
        fb_card.pack(fill="x", pady=(0, 12))
        ttk.Label(fb_card, text="Firebase Realtime Database Sync", style="Card.TLabel", font=("Segoe UI", 11, "bold")).pack(anchor="w")
        ttk.Label(
            fb_card,
            text="Listens to proxy_signal, auto_clicker_p1..pN (automatic for all profiles), and otp_signal.",
            style="Muted.TLabel",
        ).pack(anchor="w", pady=(2, 8))

        url_row = ttk.Frame(fb_card, style="Card.TFrame")
        url_row.pack(fill="x")
        self.fb_url_var = tk.StringVar(value=str(self.config_data.get("firebase_database_url") or ""))
        ttk.Entry(url_row, textvariable=self.fb_url_var).pack(side="left", fill="x", expand=True, padx=(0, 8))
        self.fb_btn = ttk.Button(url_row, text="Save & Connect", style="Accent.TButton", command=self._save_and_toggle_firebase)
        self.fb_btn.pack(side="left")

        self.fb_status_label = ttk.Label(fb_card, text="Firebase: idle", style="Muted.TLabel")
        self.fb_status_label.pack(anchor="w", pady=(6, 0))

        log_card = ttk.Frame(self.tab_home, style="Card.TFrame", padding=12)
        log_card.pack(fill="both", expand=True)
        ttk.Label(log_card, text="Live Activity Log", style="Card.TLabel", font=("Segoe UI", 10, "bold")).pack(anchor="w", pady=(0, 6))
        self.log_box = scrolledtext.ScrolledText(
            log_card, height=10, bg="#0D1117", fg=TEXT_MAIN, insertbackground=TEXT_MAIN, font=("Consolas", 9), borderwidth=0
        )
        self.log_box.pack(fill="both", expand=True)
        self.log_box.configure(state="disabled")
        self._refresh_active_profile_ui()

    def _log(self, msg: str) -> None:
        stamp = time.strftime("%H:%M:%S")

        def _append() -> None:
            self.log_box.configure(state="normal")
            self.log_box.insert("end", f"[{stamp}] {msg}\n")
            self.log_box.see("end")
            self.log_box.configure(state="disabled")
            self.status_var.set(msg)

        self.after(0, _append)

    # -------------------------------------------------------------- Profiles Tab
    def _build_profiles_tab(self) -> None:
        top = ttk.Frame(self.tab_profiles)
        top.pack(fill="x", pady=(0, 8))
        ttk.Button(top, text="+ Add", style="Accent.TButton", command=self._add_proxy_dialog).pack(side="left", padx=(0, 6))
        ttk.Button(top, text="Set Active", command=self._activate_selected_proxy).pack(side="left", padx=(0, 6))
        ttk.Button(top, text="Test", command=self._test_selected_proxy).pack(side="left", padx=(0, 6))
        ttk.Button(top, text="Delete", command=self._delete_selected_proxy).pack(side="left", padx=(0, 12))
        ttk.Button(top, text="Import", command=self._import_proxy_profiles).pack(side="right", padx=(6, 0))
        ttk.Button(top, text="Export JSON", command=lambda: self._export_proxy_profiles("json")).pack(side="right", padx=(6, 0))
        ttk.Button(top, text="Export TXT", command=lambda: self._export_proxy_profiles("txt")).pack(side="right")

        self.proxy_list = tk.Listbox(
            self.tab_profiles,
            bg=CARD_BG,
            fg=TEXT_MAIN,
            selectbackground=ACCENT,
            selectforeground="#FFFFFF",
            font=("Consolas", 10),
            borderwidth=0,
        )
        self.proxy_list.pack(fill="both", expand=True)
        self._refresh_proxy_list()

    def _get_active_proxy(self) -> Optional[ProxyProfile]:
        active_id = self.config_data.get("active_proxy_id")
        for p in self.proxy_profiles:
            if p.id == active_id:
                return p
        return self.proxy_profiles[0] if self.proxy_profiles else None

    def _refresh_active_profile_ui(self) -> None:
        active = self._get_active_proxy()
        if active:
            self.active_profile_label.configure(text=f"Active profile: {active.name} ({active.summary})")
        else:
            self.active_profile_label.configure(text="Active profile: None (add or import a profile)")

    def _refresh_proxy_list(self) -> None:
        self.proxy_list.delete(0, "end")
        active = self._get_active_proxy()
        for p in self.proxy_profiles:
            marker = "● " if (active and p.id == active.id) else "  "
            self.proxy_list.insert("end", f"{marker}{p.name:<22} {p.type:<6} {p.host}:{p.port}")
        self._refresh_active_profile_ui()

    def _add_proxy_dialog(self) -> None:
        raw = simpledialog.askstring(
            "Add Proxy",
            "Enter proxy (host:port:user:pass, socks5://user:pass@host:port#Name, or JSON):",
            parent=self,
        )
        if not raw:
            return
        incoming = parse_proxy_import(raw)
        if not incoming:
            messagebox.showwarning("Invalid Proxy", "Could not parse the proxy line.", parent=self)
            return
        self.proxy_profiles, added, skipped = merge_proxy_profiles(self.proxy_profiles, incoming)
        if not self.config_data.get("active_proxy_id") and self.proxy_profiles:
            self.config_data["active_proxy_id"] = self.proxy_profiles[0].id
            save_config(self.config_data)
        save_proxy_profiles(self.proxy_profiles)
        self._refresh_proxy_list()
        self._log(f"Proxy added: {added} (skipped {skipped} duplicates)")

    def _selected_proxy(self) -> Optional[ProxyProfile]:
        sel = self.proxy_list.curselection()
        if not sel:
            return self._get_active_proxy()
        idx = sel[0]
        if 0 <= idx < len(self.proxy_profiles):
            return self.proxy_profiles[idx]
        return None

    def _activate_selected_proxy(self) -> None:
        p = self._selected_proxy()
        if not p:
            return
        self.config_data["active_proxy_id"] = p.id
        save_config(self.config_data)
        self._refresh_proxy_list()
        self._log(f"Switched active proxy to {p.name}")

    def _delete_selected_proxy(self) -> None:
        sel = self.proxy_list.curselection()
        if not sel:
            return
        removed = self.proxy_profiles.pop(sel[0])
        save_proxy_profiles(self.proxy_profiles)
        self._refresh_proxy_list()
        self._log(f"Deleted proxy {removed.name}")

    def _test_selected_proxy(self) -> None:
        p = self._selected_proxy()
        if not p:
            return
        self._log(f"Testing {p.name} ({p.host}:{p.port})...")

        def _worker() -> None:
            ok, detail = test_proxy_connection(p)
            self._log(f"Test {'OK' if ok else 'FAILED'} ({p.name}): {detail}")

        threading.Thread(target=_worker, daemon=True).start()

    def _import_proxy_profiles(self) -> None:
        path = filedialog.askopenfilename(
            title="Import Proxy Profiles",
            filetypes=[("Proxy backups", "*.json *.txt"), ("All files", "*.*")],
        )
        if not path:
            return
        raw = Path(path).read_text(encoding="utf-8", errors="replace")
        incoming = parse_proxy_import(raw)
        if not incoming:
            messagebox.showwarning("Import", "No valid profiles found in file.", parent=self)
            return
        self.proxy_profiles, added, skipped = merge_proxy_profiles(self.proxy_profiles, incoming)
        if not self.config_data.get("active_proxy_id") and self.proxy_profiles:
            self.config_data["active_proxy_id"] = self.proxy_profiles[0].id
            save_config(self.config_data)
        save_proxy_profiles(self.proxy_profiles)
        self._refresh_proxy_list()
        self._log(f"Imported {added} proxy profile(s), skipped {skipped} duplicate(s).")

    def _export_proxy_profiles(self, fmt: str) -> None:
        if not self.proxy_profiles:
            messagebox.showinfo("Export", "No proxy profiles to export.", parent=self)
            return
        ext = ".json" if fmt == "json" else ".txt"
        path = filedialog.asksaveasfilename(defaultextension=ext, initialfile=f"sra-proxies{ext}")
        if not path:
            return
        content = export_profiles_json(self.proxy_profiles) if fmt == "json" else export_profiles_uri_lines(self.proxy_profiles)
        Path(path).write_text(content, encoding="utf-8")
        self._log(f"Exported {len(self.proxy_profiles)} profile(s) to {path}")

    def _toggle_proxy(self) -> None:
        if self.proxy_connected:
            ok, msg = set_windows_system_proxy(False)
            self.proxy_connected = False
            self.proxy_status_label.configure(text="Disconnected", fg=TEXT_MUTED)
            self.connect_btn.configure(text="Connect Proxy")
            self._log(msg)
        else:
            p = self._get_active_proxy()
            if not p:
                messagebox.showinfo("Proxy", "Add or import a proxy profile first.", parent=self)
                return
            ok, msg = set_windows_system_proxy(True, p)
            if ok:
                self.proxy_connected = True
                self.proxy_status_label.configure(text="Connected", fg=GREEN)
                self.connect_btn.configure(text="Disconnect Proxy")
            self._log(msg)

    # ---------------------------------------------------------- Auto Clicker Tab
    def _build_clicker_tab(self) -> None:
        top = ttk.Frame(self.tab_clicker)
        top.pack(fill="x", pady=(0, 8))

        ttk.Label(top, text="Profile:").pack(side="left", padx=(0, 6))
        self.clicker_combo = ttk.Combobox(top, state="readonly", width=22)
        self.clicker_combo.pack(side="left", padx=(0, 8))
        self.clicker_combo.bind("<<ComboboxSelected>>", self._on_clicker_profile_selected)

        ttk.Button(top, text="+ Add Profile", style="Accent.TButton", command=self._add_clicker_profile).pack(side="left", padx=(0, 6))
        ttk.Button(top, text="Delete Profile", command=self._delete_clicker_profile).pack(side="left", padx=(0, 12))
        ttk.Button(top, text="Start Selected", style="Accent.TButton", command=self._start_selected_clicker).pack(side="right", padx=(6, 0))
        ttk.Button(top, text="Stop Selected", style="Danger.TButton", command=self._stop_selected_clicker).pack(side="right")

        self.clicker_node_label = ttk.Label(self.tab_clicker, text="", style="Muted.TLabel")
        self.clicker_node_label.pack(anchor="w", pady=(0, 8))

        t_bar = ttk.Frame(self.tab_clicker)
        t_bar.pack(fill="x", pady=(0, 6))
        ttk.Button(t_bar, text="+ Capture Mouse (3s)", command=self._capture_mouse_target).pack(side="left", padx=(0, 6))
        ttk.Button(t_bar, text="+ Add Manual X,Y", command=self._add_manual_target).pack(side="left", padx=(0, 6))
        ttk.Button(t_bar, text="Remove Selected Target", command=self._remove_selected_target).pack(side="left", padx=(0, 6))
        ttk.Button(t_bar, text="Start ALL Profiles", command=self._start_all_clickers).pack(side="right")

        self.target_list = tk.Listbox(
            self.tab_clicker, bg=CARD_BG, fg=TEXT_MAIN, selectbackground=ACCENT, font=("Consolas", 10), borderwidth=0
        )
        self.target_list.pack(fill="both", expand=True)
        self._refresh_clicker_ui()

    def _current_clicker_profile(self) -> AutoClickerProfile:
        for p in self.clicker_profiles:
            if p.id == self.selected_clicker_id:
                return p
        self.selected_clicker_id = self.clicker_profiles[0].id
        return self.clicker_profiles[0]

    def _refresh_clicker_ui(self) -> None:
        labels = []
        selected_idx = 0
        for idx, p in enumerate(self.clicker_profiles):
            running = " ●" if p.id in self.clicker_stop_events else ""
            labels.append(f"{p.name} ({p.firebase_node_name}){running}")
            if p.id == self.selected_clicker_id:
                selected_idx = idx
        self.clicker_combo["values"] = labels
        self.clicker_combo.current(selected_idx)
        cur = self._current_clicker_profile()
        self.clicker_node_label.configure(
            text=f"Firebase node: {cur.firebase_node_name}  |  All profiles auto-sync with Firebase (no extra code needed for P3, P4, P5...)."
        )
        self.target_list.delete(0, "end")
        for t in cur.targets:
            self.target_list.insert("end", f"#{t.id:<3}  X={t.x:<5}  Y={t.y:<5}  delay={t.delay_ms} ms")

    def _on_clicker_profile_selected(self, _event: Any = None) -> None:
        idx = self.clicker_combo.current()
        if 0 <= idx < len(self.clicker_profiles):
            self.selected_clicker_id = self.clicker_profiles[idx].id
            self._refresh_clicker_ui()

    def _add_clicker_profile(self) -> None:
        used = {p.number for p in self.clicker_profiles}
        next_num = 1
        while next_num in used:
            next_num += 1
        profile = AutoClickerProfile(id=f"profile{next_num}", number=next_num, name=f"Profile {next_num}")
        self.clicker_profiles.append(profile)
        self.selected_clicker_id = profile.id
        save_clicker_profiles(self.clicker_profiles)
        self._refresh_clicker_ui()
        self._log(f"Created {profile.name} (auto-listening on {profile.firebase_node_name})")

    def _delete_clicker_profile(self) -> None:
        if len(self.clicker_profiles) <= 1:
            return
        cur = self._current_clicker_profile()
        self._stop_clicker_profile(cur.id)
        self.clicker_profiles = [p for p in self.clicker_profiles if p.id != cur.id]
        self.selected_clicker_id = self.clicker_profiles[0].id
        save_clicker_profiles(self.clicker_profiles)
        self._refresh_clicker_ui()
        self._log(f"Deleted {cur.name}")

    def _capture_mouse_target(self) -> None:
        if pyautogui is None:
            messagebox.showinfo("PyAutoGUI Missing", "Install dependencies from requirements.txt to capture mouse coordinates.", parent=self)
            return
        self._log("Move mouse to target position — capturing in 3 seconds...")

        def _worker() -> None:
            time.sleep(3)
            pos = pyautogui.position()

            def _add() -> None:
                cur = self._current_clicker_profile()
                cur.targets.append(ClickTarget(id=len(cur.targets) + 1, x=int(pos.x), y=int(pos.y), delay_ms=300))
                save_clicker_profiles(self.clicker_profiles)
                self._refresh_clicker_ui()
                self._log(f"Captured {cur.short_badge} target #{len(cur.targets)} at ({pos.x}, {pos.y})")

            self.after(0, _add)

        threading.Thread(target=_worker, daemon=True).start()

    def _add_manual_target(self) -> None:
        raw = simpledialog.askstring("Add Target", "Enter X,Y,delay_ms (example: 500,320,300):", parent=self)
        if not raw:
            return
        parts = [p.strip() for p in raw.split(",")]
        if len(parts) < 2:
            return
        try:
            x, y = int(parts[0]), int(parts[1])
            delay_ms = max(40, int(parts[2])) if len(parts) >= 3 else 300
        except ValueError:
            messagebox.showwarning("Invalid Target", "Use numbers: X,Y,delay_ms", parent=self)
            return
        cur = self._current_clicker_profile()
        cur.targets.append(ClickTarget(id=len(cur.targets) + 1, x=x, y=y, delay_ms=delay_ms))
        save_clicker_profiles(self.clicker_profiles)
        self._refresh_clicker_ui()

    def _remove_selected_target(self) -> None:
        sel = self.target_list.curselection()
        if not sel:
            return
        cur = self._current_clicker_profile()
        cur.targets.pop(sel[0])
        for i, t in enumerate(cur.targets):
            t.id = i + 1
        save_clicker_profiles(self.clicker_profiles)
        self._refresh_clicker_ui()

    def _start_clicker_profile(self, profile: AutoClickerProfile, override_delay_ms: Optional[int] = None) -> None:
        if pyautogui is None:
            self._log("Auto Clicker needs pyautogui (pip install -r requirements.txt)")
            return
        if not profile.targets:
            self._log(f"{profile.name} has no targets.")
            return
        self._stop_clicker_profile(profile.id)
        stop_ev = threading.Event()
        self.clicker_stop_events[profile.id] = stop_ev
        self.after(0, self._refresh_clicker_ui)
        self._log(f"Started {profile.name} ({len(profile.targets)} targets)")

        def _loop() -> None:
            idx = 0
            try:
                while not stop_ev.is_set():
                    targets = list(profile.targets)
                    if not targets:
                        break
                    t = targets[idx % len(targets)]
                    with self.tap_lock:
                        if stop_ev.is_set():
                            break
                        pyautogui.click(t.x, t.y)
                    idx = (idx + 1) % len(targets)
                    wait_ms = max(40, override_delay_ms or t.delay_ms)
                    stop_ev.wait(wait_ms / 1000.0)
            except Exception as exc:
                self._log(f"{profile.name} stopped: {exc}")
            finally:
                if self.clicker_stop_events.get(profile.id) is stop_ev:
                    self.clicker_stop_events.pop(profile.id, None)
                self.after(0, self._refresh_clicker_ui)

        threading.Thread(target=_loop, daemon=True).start()

    def _stop_clicker_profile(self, profile_id: str) -> None:
        ev = self.clicker_stop_events.pop(profile_id, None)
        if ev is not None:
            ev.set()
            self.after(0, self._refresh_clicker_ui)

    def _start_selected_clicker(self) -> None:
        self._start_clicker_profile(self._current_clicker_profile())

    def _stop_selected_clicker(self) -> None:
        self._stop_clicker_profile(self._current_clicker_profile().id)

    def _start_all_clickers(self) -> None:
        for p in self.clicker_profiles:
            if p.targets:
                self._start_clicker_profile(p)

    def _stop_all_clickers(self) -> None:
        for pid in list(self.clicker_stop_events.keys()):
            self._stop_clicker_profile(pid)
        self._log("Stopped all auto clicker profiles.")

    # ------------------------------------------------------------ Hot-Reader Tab
    def _build_hotreader_tab(self) -> None:
        top = ttk.Frame(self.tab_hotreader, style="Card.TFrame", padding=12)
        top.pack(fill="x", pady=(0, 8))
        ttk.Label(top, text="Hotmail / Outlook account (email|pass|refresh_token|client_id):", style="Card.TLabel").pack(anchor="w")
        self.hr_input_var = tk.StringVar()
        ttk.Entry(top, textvariable=self.hr_input_var).pack(fill="x", pady=6)
        btn_row = ttk.Frame(top, style="Card.TFrame")
        btn_row.pack(fill="x")
        ttk.Button(btn_row, text="Fetch OTP", style="Accent.TButton", command=self._fetch_hotreader_otp).pack(side="left", padx=(0, 6))
        ttk.Button(btn_row, text="Extract OTP from Raw Source Below", command=self._extract_otp_from_source_box).pack(side="left", padx=(0, 6))
        self.hr_signal_lbl = ttk.Label(btn_row, text="Firebase otp_signal: waiting", style="Muted.TLabel")
        self.hr_signal_lbl.pack(side="right")

        self.hr_output = scrolledtext.ScrolledText(
            self.tab_hotreader, bg="#0D1117", fg=TEXT_MAIN, insertbackground=TEXT_MAIN, font=("Consolas", 10), borderwidth=0
        )
        self.hr_output.pack(fill="both", expand=True)

    def _fetch_hotreader_otp(self) -> None:
        if requests is None:
            messagebox.showinfo("Missing Dependency", "Install requests (pip install -r requirements.txt).", parent=self)
            return
        line = self.hr_input_var.get().strip()
        parts = [p.strip() for p in line.split("|")]
        if len(parts) < 2:
            messagebox.showwarning("Format", "Use: email|password|refresh_token|client_id", parent=self)
            return
        email_addr = parts[0]
        password = parts[1]
        refresh_token = parts[2] if len(parts) > 2 else ""
        client_id = parts[3] if len(parts) > 3 else ""

        def _worker() -> None:
            code = ""
            body = ""
            try:
                if refresh_token and client_id:
                    # Direct Microsoft Graph plain-text + raw MIME fallback (handles Arabic emails cleanly)
                    tok = requests.post(
                        "https://login.microsoftonline.com/consumers/oauth2/v2.0/token",
                        data={
                            "client_id": client_id,
                            "refresh_token": refresh_token,
                            "grant_type": "refresh_token",
                        },
                        timeout=15,
                    ).json()
                    access = tok.get("access_token")
                    if access:
                        msgs = requests.get(
                            "https://graph.microsoft.com/v1.0/me/messages?$top=5&$orderby=receivedDateTime%20desc&$select=id,subject,bodyPreview,body",
                            headers={
                                "Authorization": f"Bearer {access}",
                                "Prefer": 'outlook.body-content-type="text"',
                            },
                            timeout=20,
                        ).json().get("value", [])
                        for m in msgs:
                            subject = str(m.get("subject") or "")
                            plain_body = str(m.get("body", {}).get("content") or m.get("bodyPreview") or "")
                            code = extract_otp_code(f"{subject}\n{plain_body}")
                            body = plain_body
                            if not code and m.get("id"):
                                raw_resp = requests.get(
                                    f"https://graph.microsoft.com/v1.0/me/messages/{m['id']}/$value",
                                    headers={"Authorization": f"Bearer {access}"},
                                    timeout=20,
                                )
                                if raw_resp.ok:
                                    body = extract_plain_text_from_mime_source(raw_resp.text)
                                    code = extract_otp_code(f"{subject}\n{body}")
                            if code:
                                break
                else:
                    resp = requests.post(
                        "https://smail1s.com/get_messages",
                        json={"email": email_addr, "password": password, "mode": "roundcube"},
                        timeout=20,
                    ).json()
                    raw_msg = json.dumps(resp, ensure_ascii=False)
                    code = extract_otp_code(raw_msg)
                    body = raw_msg
            except Exception as exc:
                body = f"Error: {exc}"

            def _show() -> None:
                self.hr_output.delete("1.0", "end")
                self.hr_output.insert("end", f"Account: {email_addr}\nOTP Code: {code or 'Not found'}\n\n{body}\n")
                if code and normalize_email(email_addr) == self.active_firebase_email:
                    self._copy_text(code)
                    self._log(f"Firebase signal copied OTP: {code}")
                elif code:
                    self._log(f"OTP found for {email_addr}: {code}")

            self.after(0, _show)

        threading.Thread(target=_worker, daemon=True).start()

    def _extract_otp_from_source_box(self) -> None:
        raw = self.hr_output.get("1.0", "end")
        code = extract_otp_code(raw)
        if code:
            self._copy_text(code)
            self._log(f"Extracted & copied OTP from source: {code}")
        else:
            messagebox.showinfo("OTP", "No OTP code found in the text box.", parent=self)

    # ----------------------------------------------------------------- MTOOL Tab
    def _build_mtool_tab(self) -> None:
        sub = ttk.Notebook(self.tab_mtool)
        sub.pack(fill="both", expand=True)

        # C-USER
        tab_c = ttk.Frame(sub, padding=10)
        sub.add(tab_c, text="C-USER")
        self.cuser_in = scrolledtext.ScrolledText(tab_c, height=8, bg="#0D1117", fg=TEXT_MAIN, font=("Consolas", 9))
        self.cuser_in.pack(fill="both", expand=True, pady=(0, 6))
        ttk.Button(tab_c, text="Extract C-USER UIDs", style="Accent.TButton", command=self._run_cuser_extract).pack(anchor="w", pady=(0, 6))
        self.cuser_out = scrolledtext.ScrolledText(tab_c, height=8, bg="#0D1117", fg=GREEN, font=("Consolas", 9))
        self.cuser_out.pack(fill="both", expand=True)

        # LIVE UID Checker
        tab_l = ttk.Frame(sub, padding=10)
        sub.add(tab_l, text="LIVE Checker")
        self.live_in = scrolledtext.ScrolledText(tab_l, height=8, bg="#0D1117", fg=TEXT_MAIN, font=("Consolas", 9))
        self.live_in.pack(fill="both", expand=True, pady=(0, 6))
        ttk.Button(tab_l, text="Check Live UIDs", style="Accent.TButton", command=self._run_live_checker).pack(anchor="w", pady=(0, 6))
        self.live_out = scrolledtext.ScrolledText(tab_l, height=8, bg="#0D1117", fg=TEXT_MAIN, font=("Consolas", 9))
        self.live_out.pack(fill="both", expand=True)

        # Notepad
        tab_n = ttk.Frame(sub, padding=10)
        sub.add(tab_n, text="NOTEPAD")
        self.notepad_box = scrolledtext.ScrolledText(tab_n, bg="#0D1117", fg=TEXT_MAIN, font=("Consolas", 10))
        self.notepad_box.pack(fill="both", expand=True, pady=(0, 6))
        if NOTEPAD_FILE.is_file():
            self.notepad_box.insert("1.0", NOTEPAD_FILE.read_text(encoding="utf-8", errors="replace"))
        ttk.Button(tab_n, text="Save Note", style="Accent.TButton", command=self._save_notepad).pack(anchor="w")

        # Random Password Generator
        tab_p = ttk.Frame(sub, padding=10)
        sub.add(tab_p, text="RPASSWARD")
        row = ttk.Frame(tab_p)
        row.pack(fill="x", pady=(0, 8))
        ttk.Label(row, text="Length:").pack(side="left", padx=(0, 4))
        self.pw_len_var = tk.StringVar(value="16")
        ttk.Entry(row, textvariable=self.pw_len_var, width=6).pack(side="left", padx=(0, 12))
        ttk.Label(row, text="Qty:").pack(side="left", padx=(0, 4))
        self.pw_qty_var = tk.StringVar(value="5")
        ttk.Entry(row, textvariable=self.pw_qty_var, width=6).pack(side="left", padx=(0, 12))
        ttk.Button(row, text="Generate", style="Accent.TButton", command=self._run_pw_gen).pack(side="left")
        self.pw_out = scrolledtext.ScrolledText(tab_p, bg="#0D1117", fg=TEXT_MAIN, font=("Consolas", 10))
        self.pw_out.pack(fill="both", expand=True)

    def _run_cuser_extract(self) -> None:
        uids = extract_c_users(self.cuser_in.get("1.0", "end"))
        self.cuser_out.delete("1.0", "end")
        self.cuser_out.insert("1.0", "\n".join(uids))
        self._log(f"Extracted {len(uids)} c_user UID(s)")

    def _run_live_checker(self) -> None:
        if requests is None:
            messagebox.showinfo("Missing Dependency", "Install requests (pip install -r requirements.txt).", parent=self)
            return
        inputs = parse_uid_inputs(self.live_in.get("1.0", "end"))
        if not inputs:
            return
        self.live_out.delete("1.0", "end")

        def _worker() -> None:
            live: List[str] = []
            dead: List[str] = []
            for i in range(0, len(inputs), 50):
                chunk = inputs[i : i + 50]
                try:
                    resp = requests.post(
                        "https://live.yamin.bd/api/check-batch",
                        json={"uids": [u for u, _ in chunk]},
                        timeout=30,
                    ).json()
                    for item in resp.get("results", []):
                        uid = str(item.get("uid") or "")
                        status = str(item.get("status") or "unknown")
                        if status.lower() == "live":
                            live.append(uid)
                        else:
                            dead.append(f"{uid} ({status})")
                except Exception as exc:
                    dead.append(f"Batch error: {exc}")
                if i + 50 < len(inputs):
                    time.sleep(2)

            def _show() -> None:
                text = f"LIVE ({len(live)}):\n" + "\n".join(live) + f"\n\nDEAD ({len(dead)}):\n" + "\n".join(dead)
                self.live_out.insert("1.0", text)
                self._log(f"UID check complete: {len(live)} live, {len(dead)} dead")

            self.after(0, _show)

        threading.Thread(target=_worker, daemon=True).start()

    def _save_notepad(self) -> None:
        _ensure_data_dir()
        NOTEPAD_FILE.write_text(self.notepad_box.get("1.0", "end").rstrip("\n"), encoding="utf-8")
        self._log("Note saved.")

    def _run_pw_gen(self) -> None:
        try:
            length = int(self.pw_len_var.get())
            qty = int(self.pw_qty_var.get())
        except ValueError:
            return
        pws = generate_passwords(length=length, quantity=qty)
        self.pw_out.delete("1.0", "end")
        self.pw_out.insert("1.0", "\n".join(pws))

    def _copy_text(self, value: str) -> None:
        self.clipboard_clear()
        self.clipboard_append(value)

    # ----------------------------------------------------- Firebase REST Sync
    def _save_and_toggle_firebase(self) -> None:
        url = self.fb_url_var.get().strip().rstrip("/")
        self.config_data["firebase_database_url"] = url
        save_config(self.config_data)
        if self.firebase_running:
            self._stop_firebase_polling()
        if url:
            self._start_firebase_polling()

    def _start_firebase_polling(self) -> None:
        if requests is None:
            self.fb_status_label.configure(text="Firebase: install requests package")
            return
        url = str(self.config_data.get("firebase_database_url") or "").strip().rstrip("/")
        if not url:
            return
        self.firebase_running = True
        self.firebase_stop_event.clear()
        self.fb_btn.configure(text="Disconnect Firebase")
        self.fb_status_label.configure(text=f"Firebase: listening on {url}")
        self._log("Started Firebase Realtime DB listener")

        def _poll() -> None:
            interval = max(1.0, float(self.config_data.get("poll_interval_seconds", 2.0)))
            initial = True
            while not self.firebase_stop_event.is_set():
                try:
                    # 1) proxy_signal
                    p_val = requests.get(f"{url}/proxy_signal.json", timeout=8).json()
                    p_sig = json.dumps(p_val, sort_keys=True)
                    if not initial and p_sig != self.last_proxy_sig:
                        cmd = parse_proxy_signal_value(p_val)
                        if cmd == "connect" and not self.proxy_connected:
                            self.after(0, self._toggle_proxy)
                        elif cmd == "disconnect" and self.proxy_connected:
                            self.after(0, self._toggle_proxy)
                    self.last_proxy_sig = p_sig

                    # 2) ALL Auto Clicker profiles (auto_clicker_p1, p2, p3, ..., pN)
                    for profile in list(self.clicker_profiles):
                        node = profile.firebase_node_name
                        val = requests.get(f"{url}/{node}.json", timeout=8).json()
                        sig = json.dumps(val, sort_keys=True)
                        if not initial and sig != self.last_profile_sigs.get(node):
                            parsed = parse_profile_node_signal(profile.id, val)
                            if parsed is not None:
                                action, _pkey, delay_ms = parsed
                                if action == "start":
                                    self._start_clicker_profile(profile, delay_ms)
                                else:
                                    self._stop_clicker_profile(profile.id)
                        self.last_profile_sigs[node] = sig

                    # 3) otp_signal (strict email-only auto-copy)
                    otp_val = requests.get(f"{url}/otp_signal.json", timeout=8).json()
                    otp_sig = json.dumps(otp_val, sort_keys=True)
                    if isinstance(otp_val, dict):
                        em = normalize_email(str(otp_val.get("email") or ""))
                        code = str(otp_val.get("code") or "").strip()
                        if em:
                            self.active_firebase_email = em
                            self.after(0, lambda e=em: self.hr_signal_lbl.configure(text=f"Firebase otp_signal: {e}"))
                        if not initial and otp_sig != self.last_otp_sig and code and em == self.active_firebase_email:
                            self.after(0, lambda c=code: self._copy_text(c))
                            self._log(f"Firebase otp_signal copied OTP for {em}: {code}")
                    self.last_otp_sig = otp_sig
                    initial = False
                except Exception as exc:
                    self._log(f"Firebase sync warning: {exc}")
                self.firebase_stop_event.wait(interval)

        threading.Thread(target=_poll, daemon=True).start()

    def _stop_firebase_polling(self) -> None:
        self.firebase_running = False
        self.firebase_stop_event.set()
        self.fb_btn.configure(text="Save & Connect")
        self.fb_status_label.configure(text="Firebase: disconnected")

    def _on_close(self) -> None:
        self._stop_firebase_polling()
        self._stop_all_clickers()
        if self.proxy_connected:
            set_windows_system_proxy(False)
        self.destroy()


def main() -> None:
    app = SRAWindowsApp()
    app.mainloop()


if __name__ == "__main__":
    main()
