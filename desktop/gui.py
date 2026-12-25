from __future__ import annotations

import ctypes
import json
import os
import subprocess
import sys
import threading
import tkinter as tk
from pathlib import Path
from tkinter import messagebox, scrolledtext, ttk
from typing import Any, Callable, Optional

from PIL import Image, ImageTk

from config import (
    AppConfig,
    DATA_DIR,
    LOGS_DIR,
    SentHistory,
    get_icon_path,
    load_friends_cache_meta,
    load_sticker_catalog_meta,
)
from douyin_bot import DouyinSparkBot, RunResult
from scheduler import get_task_status, install_daily_task, remove_daily_task

# Douyin-inspired dark palette
BG = "#161823"
CARD = "#1F2230"
CARD_ALT = "#2A2E42"
FG = "#F5F5F7"
MUTED = "#A6ABC0"
ACCENT = "#FE2C55"
ACCENT_HOVER = "#E0244A"
CYAN = "#25F4EE"
GREEN = "#2ED573"
ORANGE = "#FFA502"
BORDER = "#353B54"


def _enable_hidpi() -> None:
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)
    except Exception:
        pass


def _get_dpi_scale(win: tk.Misc) -> float:
    try:
        return max(1.0, win.winfo_fpixels("1i") / 96.0)
    except Exception:
        return 1.0


def _apply_app_icon(win: tk.Tk | tk.Toplevel) -> None:
    icon = get_icon_path()
    if icon and icon.exists():
        try:
            win.iconbitmap(default=str(icon))
        except Exception:
            pass


def _fit_and_center(
    win: tk.Tk | tk.Toplevel,
    min_logical_w: int,
    min_logical_h: int,
    resizable: bool = True,
) -> None:
    """Compute DPI-safe geometry AFTER widgets are packed so nothing is ever clipped."""
    win.update_idletasks()
    scale = _get_dpi_scale(win)
    sw = win.winfo_screenwidth()
    sh = win.winfo_screenheight()

    req_w = win.winfo_reqwidth()
    req_h = win.winfo_reqheight()

    w = max(int(min_logical_w * scale), req_w + int(16 * scale))
    h = max(int(min_logical_h * scale), req_h + int(16 * scale))

    w = min(w, sw - 60)
    h = min(h, sh - 90)

    x = max(0, (sw - w) // 2)
    y = max(0, (sh - h) // 2)
    win.geometry(f"{w}x{h}+{x}+{y}")
    if resizable:
        win.minsize(min(req_w, sw - 80), min(req_h, sh - 100))
    else:
        win.resizable(False, False)


def load_sticker_catalog() -> list[dict[str, Any]]:
    _, items = load_sticker_catalog_meta()
    return items


def load_friends_catalog() -> list[dict[str, Any]]:
    _, items = load_friends_cache_meta()
    return items


class FriendPickerDialog:
    """Visual multi-select dialog to pick specific friends (whitelist) from current Douyin account."""

    def __init__(
        self,
        parent: tk.Tk,
        config: AppConfig,
        initial_selected: list[str],
        on_confirm: Callable[[list[str]], None],
        on_log: Callable[[str], None],
    ) -> None:
        self.parent = parent
        self.config = config
        self.selected_set: set[str] = {x.strip() for x in initial_selected if x.strip()}
        self.on_confirm = on_confirm
        self.on_log = on_log
        self._fetching = False
        self._vars: dict[str, tk.BooleanVar] = {}

        self.win = tk.Toplevel(parent)
        self.win.title("勾选指定发送的好友")
        self.win.configure(bg=BG)
        self.win.transient(parent)
        self.win.grab_set()
        _apply_app_icon(self.win)

        self._scale = _get_dpi_scale(self.win)
        self._build_ui()
        self._render_list()
        _fit_and_center(self.win, min_logical_w=480, min_logical_h=520, resizable=True)

        if not load_friends_catalog():
            self.win.after(200, self._refresh_from_douyin)

    def _s(self, px: int) -> int:
        return max(1, int(px * self._scale))

    def _build_ui(self) -> None:
        outer = tk.Frame(self.win, bg=BG, padx=self._s(16), pady=self._s(14))
        outer.pack(fill="both", expand=True)

        top = tk.Frame(outer, bg=BG)
        top.pack(fill="x", pady=(0, self._s(8)))

        tk.Label(
            top,
            text="👥 勾选要发送的好友/群聊",
            font=("Microsoft YaHei UI", 12, "bold"),
            fg=FG,
            bg=BG,
        ).pack(side="left")

        self.btn_refresh = tk.Button(
            top,
            text="🔄 从抖音刷新好友",
            font=("Microsoft YaHei UI", 9),
            bg=CARD_ALT,
            fg=CYAN,
            activebackground=BORDER,
            activeforeground=CYAN,
            relief="flat",
            padx=self._s(10),
            pady=self._s(5),
            cursor="hand2",
            command=self._refresh_from_douyin,
        )
        self.btn_refresh.pack(side="right")

        # Search + quick select bar
        bar = tk.Frame(outer, bg=BG)
        bar.pack(fill="x", pady=(0, self._s(8)))

        tk.Label(bar, text="搜索:", font=("Microsoft YaHei UI", 9), fg=MUTED, bg=BG).pack(
            side="left", padx=(0, self._s(4))
        )
        self.var_search = tk.StringVar()
        self.var_search.trace_add("write", lambda *_: self._render_list())
        tk.Entry(
            bar,
            textvariable=self.var_search,
            bg=CARD_ALT,
            fg=FG,
            insertbackground=FG,
            relief="flat",
            font=("Microsoft YaHei UI", 9),
        ).pack(side="left", fill="x", expand=True, padx=(0, self._s(8)), ipady=self._s(3))

        tk.Button(
            bar,
            text="全选有火花",
            font=("Microsoft YaHei UI", 9),
            bg=CARD_ALT,
            fg=ORANGE,
            relief="flat",
            padx=self._s(8),
            pady=self._s(4),
            cursor="hand2",
            command=self._select_all_spark,
        ).pack(side="left", padx=(0, self._s(6)))

        tk.Button(
            bar,
            text="清空",
            font=("Microsoft YaHei UI", 9),
            bg=CARD_ALT,
            fg=MUTED,
            relief="flat",
            padx=self._s(8),
            pady=self._s(4),
            cursor="hand2",
            command=self._clear_all,
        ).pack(side="left")

        self.info_label = tk.Label(
            outer,
            text="",
            font=("Microsoft YaHei UI", 9),
            fg=MUTED,
            bg=BG,
        )
        self.info_label.pack(anchor="w", pady=(0, self._s(6)))

        # Scrollable friend checklist
        body = tk.Frame(outer, bg=CARD, highlightbackground=BORDER, highlightthickness=1)
        body.pack(fill="both", expand=True, pady=(0, self._s(10)))

        self.canvas = tk.Canvas(body, bg=CARD, highlightthickness=0)
        vbar = ttk.Scrollbar(body, orient="vertical", command=self.canvas.yview)
        self.list_frame = tk.Frame(self.canvas, bg=CARD, padx=self._s(10), pady=self._s(8))

        self.list_frame.bind(
            "<Configure>",
            lambda e: self.canvas.configure(scrollregion=self.canvas.bbox("all")),
        )
        self._canvas_win = self.canvas.create_window((0, 0), window=self.list_frame, anchor="nw")
        self.canvas.bind(
            "<Configure>",
            lambda e: self.canvas.itemconfigure(self._canvas_win, width=e.width),
        )
        self.canvas.configure(yscrollcommand=vbar.set)

        self.canvas.pack(side="left", fill="both", expand=True)
        vbar.pack(side="right", fill="y")

        self.canvas.bind_all(
            "<MouseWheel>",
            lambda e: self.canvas.yview_scroll(int(-1 * (e.delta / 120)), "units")
            if self.win.winfo_exists()
            else None,
        )

        # Bottom buttons
        foot = tk.Frame(outer, bg=BG)
        foot.pack(fill="x")

        self.count_label = tk.Label(
            foot,
            text=f"已选 {len(self.selected_set)} 位好友",
            font=("Microsoft YaHei UI", 9, "bold"),
            fg=CYAN,
            bg=BG,
        )
        self.count_label.pack(side="left")

        tk.Button(
            foot,
            text="确定保存",
            font=("Microsoft YaHei UI", 10, "bold"),
            bg=ACCENT,
            fg="white",
            activebackground=ACCENT_HOVER,
            activeforeground="white",
            relief="flat",
            padx=self._s(16),
            pady=self._s(6),
            cursor="hand2",
            command=self._save_and_close,
        ).pack(side="right")

        tk.Button(
            foot,
            text="取消",
            font=("Microsoft YaHei UI", 10),
            bg=CARD_ALT,
            fg=FG,
            relief="flat",
            padx=self._s(14),
            pady=self._s(6),
            cursor="hand2",
            command=self.win.destroy,
        ).pack(side="right", padx=(0, self._s(8)))

    def _update_count(self) -> None:
        self.count_label.config(text=f"已选 {len(self.selected_set)} 位好友")

    def _toggle_name(self, name: str, var: tk.BooleanVar) -> None:
        if var.get():
            self.selected_set.add(name)
        else:
            self.selected_set.discard(name)
        self._update_count()

    def _render_list(self) -> None:
        for child in self.list_frame.winfo_children():
            child.destroy()
        self._vars.clear()

        friends = load_friends_catalog()
        kw = self.var_search.get().strip().lower()

        if not friends:
            self.info_label.config(
                text="暂无本地好友缓存，正在自动读取当前抖音账号的好友列表...", fg=CYAN
            )
            tk.Label(
                self.list_frame,
                text="暂无好友列表缓存，请稍候或点击右上角「从抖音刷新好友」。",
                font=("Microsoft YaHei UI", 9),
                fg=MUTED,
                bg=CARD,
                pady=self._s(30),
            ).pack()
            return

        spark_total = sum(1 for f in friends if f.get("hasSpark"))
        self.info_label.config(
            text=f"共 {len(friends)} 位好友/群聊（其中 🔥 {spark_total} 位有火花，排在最前面）",
            fg=MUTED,
        )

        # Ensure any manually typed names still appear at the top if not in cached list
        cached_names = {f["name"] for f in friends}
        display_rows = []
        for s_name in sorted(self.selected_set):
            if s_name not in cached_names:
                display_rows.append({"name": s_name, "hasSpark": False, "custom": True})
        display_rows.extend(friends)

        shown = 0
        for item in display_rows:
            name = item["name"]
            if kw and kw not in name.lower():
                continue
            shown += 1
            has_spark = bool(item.get("hasSpark"))
            var = tk.BooleanVar(value=(name in self.selected_set))
            self._vars[name] = var

            row_f = tk.Frame(self.list_frame, bg=BG if shown % 2 == 0 else CARD, padx=self._s(8), pady=self._s(4))
            row_f.pack(fill="x", pady=self._s(1))

            cb = tk.Checkbutton(
                row_f,
                text=name,
                variable=var,
                font=("Microsoft YaHei UI", 9, "bold" if has_spark else "normal"),
                fg=FG,
                bg=row_f["bg"],
                activebackground=row_f["bg"],
                activeforeground=FG,
                selectcolor=CARD_ALT,
                anchor="w",
                command=lambda n=name, v=var: self._toggle_name(n, v),
            )
            cb.pack(side="left", fill="x", expand=True)

            if has_spark:
                tk.Label(
                    row_f,
                    text="🔥 有火花",
                    font=("Microsoft YaHei UI", 8, "bold"),
                    fg=ACCENT,
                    bg=row_f["bg"],
                ).pack(side="right", padx=(self._s(6), 0))
            elif item.get("custom"):
                tk.Label(
                    row_f,
                    text="手动输入",
                    font=("Microsoft YaHei UI", 8),
                    fg=CYAN,
                    bg=row_f["bg"],
                ).pack(side="right", padx=(self._s(6), 0))

        self._update_count()

    def _select_all_spark(self) -> None:
        for f in load_friends_catalog():
            if f.get("hasSpark"):
                self.selected_set.add(f["name"])
        self._render_list()

    def _clear_all(self) -> None:
        self.selected_set.clear()
        self._render_list()

    def _save_and_close(self) -> None:
        # Preserve catalog order where possible
        ordered: list[str] = []
        for f in load_friends_catalog():
            if f["name"] in self.selected_set and f["name"] not in ordered:
                ordered.append(f["name"])
        for n in sorted(self.selected_set):
            if n not in ordered:
                ordered.append(n)
        self.on_confirm(ordered)
        self.win.destroy()

    def _refresh_from_douyin(self) -> None:
        if self._fetching:
            return
        self._fetching = True
        self.btn_refresh.config(state="disabled", text="⏳ 读取中...")
        self.info_label.config(text="正在打开浏览器扫描当前账号的好友列表（不发消息）...", fg=CYAN)

        def _worker() -> None:
            bot = DouyinSparkBot(self.config, on_log=self.on_log)
            items, err = bot.fetch_friends_list()

            def _done() -> None:
                self._fetching = False
                if not self.win.winfo_exists():
                    return
                self.btn_refresh.config(state="normal", text="🔄 从抖音刷新好友")
                if err:
                    self.info_label.config(text=f"读取失败：{err}", fg=ORANGE)
                else:
                    self._render_list()

            self.parent.after(0, _done)

        threading.Thread(target=_worker, daemon=True).start()


class StickerPickerDialog:
    """Visual 4-column Favorite Sticker Picker dialog."""

    def __init__(
        self,
        parent: tk.Tk,
        config: AppConfig,
        on_select: Callable[[int, str], None],
        on_log: Callable[[str], None],
    ) -> None:
        self.parent = parent
        self.config = config
        self.on_select = on_select
        self.on_log = on_log
        self._photo_refs: list[ImageTk.PhotoImage] = []
        self._fetching = False

        self.win = tk.Toplevel(parent)
        self.win.title("选择收藏的表情包")
        self.win.configure(bg=BG)
        self.win.transient(parent)
        self.win.grab_set()
        _apply_app_icon(self.win)

        self._scale = _get_dpi_scale(self.win)
        self._build_ui()
        self._render_grid()
        _fit_and_center(self.win, min_logical_w=520, min_logical_h=480, resizable=True)

        # Auto-fetch if cache is empty
        if not load_sticker_catalog():
            self.win.after(200, self._refresh_from_douyin)

    def _s(self, px: int) -> int:
        return max(1, int(px * self._scale))

    def _build_ui(self) -> None:
        outer = tk.Frame(self.win, bg=BG, padx=self._s(16), pady=self._s(14))
        outer.pack(fill="both", expand=True)

        top = tk.Frame(outer, bg=BG)
        top.pack(fill="x", pady=(0, self._s(10)))

        tk.Label(
            top,
            text="🖼️ 点击选择你要发送的收藏表情",
            font=("Microsoft YaHei UI", 12, "bold"),
            fg=FG,
            bg=BG,
        ).pack(side="left")

        self.btn_refresh = tk.Button(
            top,
            text="🔄 同步当前账号收藏",
            font=("Microsoft YaHei UI", 9),
            bg=CARD_ALT,
            fg=CYAN,
            activebackground=BORDER,
            activeforeground=CYAN,
            relief="flat",
            padx=self._s(10),
            pady=self._s(5),
            cursor="hand2",
            command=self._refresh_from_douyin,
        )
        self.btn_refresh.pack(side="right")

        self.info_label = tk.Label(
            outer,
            text=f"当前已选：收藏第 {self.config.sticker_index} 个（点击任意表情立即切换）",
            font=("Microsoft YaHei UI", 9),
            fg=MUTED,
            bg=BG,
        )
        self.info_label.pack(anchor="w", pady=(0, self._s(8)))

        # Scrollable canvas for 4-column sticker grid
        body = tk.Frame(outer, bg=CARD, highlightbackground=BORDER, highlightthickness=1)
        body.pack(fill="both", expand=True)

        self.canvas = tk.Canvas(body, bg=CARD, highlightthickness=0)
        vbar = ttk.Scrollbar(body, orient="vertical", command=self.canvas.yview)
        self.grid_frame = tk.Frame(self.canvas, bg=CARD, padx=self._s(10), pady=self._s(10))

        self.grid_frame.bind(
            "<Configure>",
            lambda e: self.canvas.configure(scrollregion=self.canvas.bbox("all")),
        )
        self._canvas_win = self.canvas.create_window((0, 0), window=self.grid_frame, anchor="nw")
        self.canvas.bind(
            "<Configure>",
            lambda e: self.canvas.itemconfigure(self._canvas_win, width=e.width),
        )
        self.canvas.configure(yscrollcommand=vbar.set)

        self.canvas.pack(side="left", fill="both", expand=True)
        vbar.pack(side="right", fill="y")

        # Mousewheel support
        self.canvas.bind_all(
            "<MouseWheel>",
            lambda e: self.canvas.yview_scroll(int(-1 * (e.delta / 120)), "units")
            if self.win.winfo_exists()
            else None,
        )

    def _render_grid(self) -> None:
        for child in self.grid_frame.winfo_children():
            child.destroy()
        self._photo_refs.clear()

        catalog = load_sticker_catalog()
        if not catalog:
            tk.Label(
                self.grid_frame,
                text="暂无本地收藏表情预览。\n正在从抖音网页版拉取，或点击右上角「从抖音刷新收藏」...",
                font=("Microsoft YaHei UI", 10),
                fg=MUTED,
                bg=CARD,
                pady=self._s(40),
            ).pack()
            return

        for col in range(4):
            self.grid_frame.columnconfigure(col, weight=1, uniform="stk_col")

        thumb_px = self._s(68)
        for idx, item in enumerate(catalog):
            r = idx // 4
            c = idx % 4
            num = int(item["index"])
            sid = str(item.get("id", ""))
            selected = num == self.config.sticker_index

            cell = tk.Frame(
                self.grid_frame,
                bg=CARD_ALT if selected else BG,
                highlightbackground=ACCENT if selected else BORDER,
                highlightthickness=2 if selected else 1,
                padx=self._s(6),
                pady=self._s(6),
                cursor="hand2",
            )
            cell.grid(row=r, column=c, sticky="nsew", padx=self._s(5), pady=self._s(5))

            try:
                pil_img = Image.open(item["file"]).convert("RGBA")
                pil_img.thumbnail((thumb_px, thumb_px))
                photo = ImageTk.PhotoImage(pil_img)
                self._photo_refs.append(photo)
                img_lbl = tk.Label(cell, image=photo, bg=cell["bg"], cursor="hand2")
                img_lbl.pack(pady=(self._s(2), self._s(4)))
            except Exception:
                img_lbl = tk.Label(cell, text="[表情]", fg=MUTED, bg=cell["bg"])
                img_lbl.pack(pady=self._s(16))

            badge_txt = f"✓ 第 {num} 个" if selected else f"第 {num} 个"
            txt_lbl = tk.Label(
                cell,
                text=badge_txt,
                font=("Microsoft YaHei UI", 9, "bold" if selected else "normal"),
                fg=ACCENT if selected else FG,
                bg=cell["bg"],
                cursor="hand2",
            )
            txt_lbl.pack()

            def _make_handler(n: int, sticker_id: str):
                return lambda _e=None: self._choose(n, sticker_id)

            handler = _make_handler(num, sid)
            cell.bind("<Button-1>", handler)
            img_lbl.bind("<Button-1>", handler)
            txt_lbl.bind("<Button-1>", handler)

    def _choose(self, index_1based: int, sticker_id: str) -> None:
        self.on_select(index_1based, sticker_id)
        self.win.destroy()

    def _refresh_from_douyin(self) -> None:
        if self._fetching:
            return
        self._fetching = True
        self.btn_refresh.config(state="disabled", text="⏳ 拉取中...")
        self.info_label.config(text="正在打开 Edge 读取你的收藏表情（不会发消息），请稍候几秒...", fg=CYAN)

        def _worker() -> None:
            bot = DouyinSparkBot(self.config, on_log=self.on_log)
            items, err = bot.fetch_favorite_stickers(max_count=0)

            def _done() -> None:
                self._fetching = False
                if not self.win.winfo_exists():
                    return
                self.btn_refresh.config(state="normal", text="🔄 同步当前账号收藏")
                if err:
                    self.info_label.config(text=f"拉取失败：{err}", fg=ORANGE)
                else:
                    self.info_label.config(
                        text=f"已加载 {len(items)} 个收藏表情 — 点击任意表情立即选择！",
                        fg=GREEN,
                    )
                    self._render_grid()

            self.parent.after(0, _done)

        threading.Thread(target=_worker, daemon=True).start()


class CountdownConfirmDialog:
    """
    10-second always-on-top countdown confirmation window triggered by the daily 00:01 schedule.
    Result: 'run' | 'cancel' | 'panel'
    """

    def __init__(self, config: AppConfig) -> None:
        self.config = config
        self.remaining_ms = max(3, int(config.countdown_sec)) * 1000
        self.total_ms = self.remaining_ms
        self.result: str = "cancel"
        self._after_id: Optional[str] = None

        _enable_hidpi()
        self.root = tk.Tk()
        self.root.title("抖音自动续火花 - 定时提醒")
        self.root.configure(bg=BG)
        self.root.attributes("-topmost", True)
        self.root.protocol("WM_DELETE_WINDOW", self._on_cancel)
        self.root.bind("<Escape>", lambda e: self._on_cancel())
        _apply_app_icon(self.root)

        self._scale = _get_dpi_scale(self.root)
        self._build_ui()
        _fit_and_center(self.root, min_logical_w=460, min_logical_h=270, resizable=False)

    def _s(self, px: int) -> int:
        return max(1, int(px * self._scale))

    def _build_ui(self) -> None:
        outer = tk.Frame(self.root, bg=BG, padx=self._s(22), pady=self._s(18))
        outer.pack(fill="both", expand=True)

        tk.Label(
            outer,
            text="🔥 抖音每日自动续火花",
            font=("Microsoft YaHei UI", 14, "bold"),
            fg=FG,
            bg=BG,
        ).pack(anchor="w")

        scope_desc = (
            f"指定的 {len(self.config.whitelist)} 位好友"
            if self.config.send_mode == "whitelist" and self.config.whitelist
            else "所有有火花好友"
        )
        tk.Label(
            outer,
            text=(
                f"即将打开浏览器为{scope_desc}发送收藏第 {self.config.sticker_index} 个表情包。"
                "\n如果现在不想发送，点击「取消本次」或直接关闭窗口即可。"
            ),
            font=("Microsoft YaHei UI", 9),
            fg=MUTED,
            bg=BG,
            justify="left",
            wraplength=self._s(410),
        ).pack(anchor="w", pady=(self._s(8), self._s(14)))

        card = tk.Frame(
            outer,
            bg=CARD,
            padx=self._s(16),
            pady=self._s(14),
            highlightbackground=BORDER,
            highlightthickness=1,
        )
        card.pack(fill="x", pady=(0, self._s(16)))

        self.countdown_label = tk.Label(
            card,
            text=f"{self.remaining_ms // 1000} 秒后自动开始",
            font=("Microsoft YaHei UI", 17, "bold"),
            fg=ACCENT,
            bg=CARD,
        )
        self.countdown_label.pack()

        style = ttk.Style()
        style.theme_use("clam")
        style.configure(
            "Spark.Horizontal.TProgressbar",
            troughcolor=CARD_ALT,
            background=ACCENT,
            bordercolor=CARD,
            lightcolor=ACCENT,
            darkcolor=ACCENT,
            thickness=self._s(10),
        )
        self.progress = ttk.Progressbar(
            card,
            style="Spark.Horizontal.TProgressbar",
            orient="horizontal",
            mode="determinate",
            maximum=self.total_ms,
            value=self.total_ms,
        )
        self.progress.pack(fill="x", pady=(self._s(10), 0))

        btn_row = tk.Frame(outer, bg=BG)
        btn_row.pack(fill="x")
        btn_row.columnconfigure(0, weight=1, uniform="cd_btn")
        btn_row.columnconfigure(1, weight=1, uniform="cd_btn")
        btn_row.columnconfigure(2, weight=1, uniform="cd_btn")

        tk.Button(
            btn_row,
            text="立即开始",
            font=("Microsoft YaHei UI", 10, "bold"),
            bg=ACCENT,
            fg="white",
            activebackground=ACCENT_HOVER,
            activeforeground="white",
            relief="flat",
            padx=self._s(10),
            pady=self._s(8),
            cursor="hand2",
            command=self._on_run_now,
        ).grid(row=0, column=0, sticky="ew", padx=(0, self._s(8)))

        tk.Button(
            btn_row,
            text="取消本次 (Esc)",
            font=("Microsoft YaHei UI", 10, "bold"),
            bg=CARD_ALT,
            fg=FG,
            activebackground=BORDER,
            activeforeground=FG,
            relief="flat",
            padx=self._s(10),
            pady=self._s(8),
            cursor="hand2",
            command=self._on_cancel,
        ).grid(row=0, column=1, sticky="ew", padx=(0, self._s(8)))

        tk.Button(
            btn_row,
            text="打开主面板",
            font=("Microsoft YaHei UI", 10),
            bg=CARD,
            fg=CYAN,
            activebackground=CARD_ALT,
            activeforeground=CYAN,
            relief="flat",
            padx=self._s(10),
            pady=self._s(8),
            cursor="hand2",
            command=self._on_open_panel,
        ).grid(row=0, column=2, sticky="ew")

    def _tick(self) -> None:
        if self.remaining_ms <= 0:
            self.result = "run"
            self.root.destroy()
            return

        sec_display = (self.remaining_ms + 999) // 1000
        self.countdown_label.config(text=f"{sec_display} 秒后自动开始")
        self.progress["value"] = self.remaining_ms
        self.remaining_ms -= 100
        self._after_id = self.root.after(100, self._tick)

    def _cancel_timer(self) -> None:
        if self._after_id:
            try:
                self.root.after_cancel(self._after_id)
            except Exception:
                pass
            self._after_id = None

    def _on_run_now(self) -> None:
        self._cancel_timer()
        self.result = "run"
        self.root.destroy()

    def _on_cancel(self) -> None:
        self._cancel_timer()
        self.result = "cancel"
        self.root.destroy()

    def _on_open_panel(self) -> None:
        self._cancel_timer()
        self.result = "panel"
        self.root.destroy()

    def show(self) -> str:
        self.root.lift()
        self.root.focus_force()
        self._tick()
        self.root.mainloop()
        return self.result


class MainControlApp:
    """Full one-click control panel for Douyin Spark Keeper (DPI-responsive)."""

    def __init__(self, auto_start_send: bool = False) -> None:
        self.config = AppConfig.load()
        self.history = SentHistory()
        self.auto_start_send = auto_start_send
        self._worker: Optional[threading.Thread] = None
        self._stop_event = threading.Event()
        self._preview_photo: Optional[ImageTk.PhotoImage] = None

        _enable_hidpi()
        self.root = tk.Tk()
        self.root.title("抖音自动续火花助手")
        self.root.configure(bg=BG)
        self.root.protocol("WM_DELETE_WINDOW", self._on_close)
        _apply_app_icon(self.root)

        self._scale = _get_dpi_scale(self.root)
        self._build_ui()
        self._refresh_status()
        self._refresh_sticker_preview()
        self._update_scope_ui()
        _fit_and_center(self.root, min_logical_w=780, min_logical_h=640, resizable=True)

        if self.auto_start_send:
            self.root.after(300, lambda: self._start_task("auto_send"))

    def _s(self, px: int) -> int:
        return max(1, int(px * self._scale))

    def _build_ui(self) -> None:
        main = tk.Frame(self.root, bg=BG, padx=self._s(16), pady=self._s(14))
        main.pack(fill="both", expand=True)

        # Header
        header = tk.Frame(main, bg=BG)
        header.pack(fill="x", pady=(0, self._s(10)))

        left_h = tk.Frame(header, bg=BG)
        left_h.pack(side="left", fill="x", expand=True)
        tk.Label(
            left_h,
            text="🔥 抖音自动续火花助手",
            font=("Microsoft YaHei UI", 14, "bold"),
            fg=FG,
            bg=BG,
        ).pack(anchor="w")
        tk.Label(
            left_h,
            text="极速模式 · 基于 Edge 自动给所有有火花好友（亮着 / 熄灭 / 重燃中）发送自选收藏表情",
            font=("Microsoft YaHei UI", 9),
            fg=MUTED,
            bg=BG,
        ).pack(anchor="w", pady=(self._s(2), 0))

        self.today_badge = tk.Label(
            header,
            text="今日已发: 0 人",
            font=("Microsoft YaHei UI", 9, "bold"),
            fg=CYAN,
            bg=CARD,
            padx=self._s(12),
            pady=self._s(6),
            highlightbackground=BORDER,
            highlightthickness=1,
        )
        self.today_badge.pack(side="right", anchor="center")

        # Quick Actions Card (5-column responsive grid)
        act_card = tk.Frame(
            main,
            bg=CARD,
            padx=self._s(12),
            pady=self._s(10),
            highlightbackground=BORDER,
            highlightthickness=1,
        )
        act_card.pack(fill="x", pady=(0, self._s(10)))

        tk.Label(
            act_card,
            text="一键操作",
            font=("Microsoft YaHei UI", 9, "bold"),
            fg=FG,
            bg=CARD,
        ).pack(anchor="w", pady=(0, self._s(8)))

        btn_grid = tk.Frame(act_card, bg=CARD)
        btn_grid.pack(fill="x")
        for col in range(5):
            btn_grid.columnconfigure(col, weight=1, uniform="act_col")

        self.btn_send = self._make_btn(
            btn_grid,
            "🔥 立即续火花",
            bg=ACCENT,
            fg="white",
            bold=True,
            cmd=lambda: self._start_task("send"),
        )
        self.btn_send.grid(row=0, column=0, sticky="ew", padx=(0, self._s(6)))

        self.btn_dry = self._make_btn(
            btn_grid,
            "🧪 演习模式",
            bg=CARD_ALT,
            fg=CYAN,
            cmd=lambda: self._start_task("dry_run"),
        )
        self.btn_dry.grid(row=0, column=1, sticky="ew", padx=(0, self._s(6)))

        self.btn_login = self._make_btn(
            btn_grid,
            "🔑 登录/检查",
            bg=CARD_ALT,
            fg=FG,
            cmd=lambda: self._start_task("login"),
        )
        self.btn_login.grid(row=0, column=2, sticky="ew", padx=(0, self._s(6)))

        self.btn_inspect = self._make_btn(
            btn_grid,
            "🔍 页面诊断",
            bg=CARD_ALT,
            fg=MUTED,
            cmd=lambda: self._start_task("inspect"),
        )
        self.btn_inspect.grid(row=0, column=3, sticky="ew", padx=(0, self._s(6)))

        self.btn_stop = self._make_btn(
            btn_grid,
            "⏹️ 紧急停止",
            bg="#4A202A",
            fg="#FF8A9B",
            cmd=self._stop_task,
        )
        self.btn_stop.grid(row=0, column=4, sticky="ew")
        self.btn_stop.config(state="disabled")

        # Favorite Sticker Selector Card (Dedicated, clear, visual!)
        stk_card = tk.Frame(
            main,
            bg=CARD,
            padx=self._s(12),
            pady=self._s(10),
            highlightbackground=BORDER,
            highlightthickness=1,
        )
        stk_card.pack(fill="x", pady=(0, self._s(10)))

        self.var_sticker = tk.StringVar(value=str(self.config.sticker_index))
        self.var_lock_sticker = tk.BooleanVar(value=bool(self.config.lock_sticker_by_id))

        stk_row = tk.Frame(stk_card, bg=CARD)
        stk_row.pack(fill="x")

        # Live thumbnail preview box
        self.preview_box = tk.Label(
            stk_row,
            text="❤️",
            font=("Microsoft YaHei UI", 14),
            fg=ACCENT,
            bg=BG,
            width=3,
            highlightbackground=BORDER,
            highlightthickness=1,
        )
        self.preview_box.pack(side="left", padx=(0, self._s(10)))

        stk_mid = tk.Frame(stk_row, bg=CARD)
        stk_mid.pack(side="left", fill="x", expand=True)

        stk_top = tk.Frame(stk_mid, bg=CARD)
        stk_top.pack(fill="x")

        tk.Label(
            stk_top,
            text="自选收藏表情：第",
            font=("Microsoft YaHei UI", 10, "bold"),
            fg=FG,
            bg=CARD,
        ).pack(side="left")

        self.spin_sticker = tk.Spinbox(
            stk_top,
            from_=1,
            to=100,
            textvariable=self.var_sticker,
            width=4,
            font=("Microsoft YaHei UI", 10, "bold"),
            bg=CARD_ALT,
            fg=CYAN,
            buttonbackground=CARD_ALT,
            insertbackground=FG,
            relief="flat",
            command=self._on_sticker_index_changed,
        )
        self.spin_sticker.pack(side="left", padx=self._s(6), ipady=self._s(2))
        self.spin_sticker.bind("<Return>", lambda _e: self._on_sticker_index_changed())
        self.spin_sticker.bind("<FocusOut>", lambda _e: self._on_sticker_index_changed())

        tk.Label(
            stk_top,
            text="个",
            font=("Microsoft YaHei UI", 10, "bold"),
            fg=FG,
            bg=CARD,
        ).pack(side="left", padx=(0, self._s(14)))

        tk.Checkbutton(
            stk_top,
            text="锁定该表情（以后新收藏表情时不顺延）",
            variable=self.var_lock_sticker,
            font=("Microsoft YaHei UI", 9),
            fg=MUTED,
            bg=CARD,
            activebackground=CARD,
            activeforeground=FG,
            selectcolor=BG,
            command=self._on_lock_toggled,
        ).pack(side="left")

        self.sticker_hint = tk.Label(
            stk_mid,
            text="支持直接改数字，或点右侧按钮可视化浏览并点选收藏里的任意表情",
            font=("Microsoft YaHei UI", 8),
            fg=MUTED,
            bg=CARD,
        )
        self.sticker_hint.pack(anchor="w", pady=(self._s(3), 0))

        self.btn_pick_sticker = self._make_btn(
            stk_row,
            "🖼️ 浏览/自选收藏表情",
            bg="#26324A",
            fg=CYAN,
            bold=True,
            cmd=self._open_sticker_picker,
        )
        self.btn_pick_sticker.pack(side="right", padx=(self._s(10), 0))

        # Target Scope (All Spark Friends vs Specific Friends Whitelist) Card
        scope_card = tk.Frame(
            main,
            bg=CARD,
            padx=self._s(12),
            pady=self._s(10),
            highlightbackground=BORDER,
            highlightthickness=1,
        )
        scope_card.pack(fill="x", pady=(0, self._s(10)))

        self.var_send_mode = tk.StringVar(value=self.config.send_mode or "all_spark")
        self.var_wl_spark_only = tk.BooleanVar(value=bool(self.config.whitelist_require_spark))
        self.var_whitelist = tk.StringVar(value=", ".join(self.config.whitelist))
        self.var_blacklist = tk.StringVar(value=", ".join(self.config.blacklist))

        scope_top = tk.Frame(scope_card, bg=CARD)
        scope_top.pack(fill="x", pady=(0, self._s(6)))

        tk.Label(
            scope_top,
            text="发送对象：",
            font=("Microsoft YaHei UI", 9, "bold"),
            fg=FG,
            bg=CARD,
        ).pack(side="left", padx=(0, self._s(6)))

        tk.Radiobutton(
            scope_top,
            text="全部有火花好友",
            variable=self.var_send_mode,
            value="all_spark",
            font=("Microsoft YaHei UI", 9),
            fg=FG,
            bg=CARD,
            activebackground=CARD,
            activeforeground=FG,
            selectcolor=BG,
            command=self._on_scope_mode_changed,
        ).pack(side="left", padx=(0, self._s(12)))

        tk.Radiobutton(
            scope_top,
            text="仅指定部分好友",
            variable=self.var_send_mode,
            value="whitelist",
            font=("Microsoft YaHei UI", 9, "bold"),
            fg=CYAN,
            bg=CARD,
            activebackground=CARD,
            activeforeground=CYAN,
            selectcolor=BG,
            command=self._on_scope_mode_changed,
        ).pack(side="left", padx=(0, self._s(10)))

        self.cb_wl_spark = tk.Checkbutton(
            scope_top,
            text="仅在有火花时发送",
            variable=self.var_wl_spark_only,
            font=("Microsoft YaHei UI", 9),
            fg=MUTED,
            bg=CARD,
            activebackground=CARD,
            activeforeground=FG,
            selectcolor=BG,
            command=lambda: self._save_settings(silent=True),
        )
        self.cb_wl_spark.pack(side="left")

        self.btn_pick_friends = self._make_btn(
            scope_top,
            "👥 勾选指定好友",
            bg="#26324A",
            fg=CYAN,
            bold=True,
            cmd=self._open_friend_picker,
        )
        self.btn_pick_friends.pack(side="right")

        # Input row switches cleanly between Whitelist and Blacklist depending on mode
        self.scope_input_row = tk.Frame(scope_card, bg=CARD)
        self.scope_input_row.pack(fill="x")
        self.scope_input_row.columnconfigure(1, weight=1)

        self.scope_list_label = tk.Label(
            self.scope_input_row,
            text="排除黑名单(逗号分隔):",
            font=("Microsoft YaHei UI", 9),
            fg=MUTED,
            bg=CARD,
        )
        self.scope_list_label.grid(row=0, column=0, sticky="w", padx=(0, self._s(6)))

        self.entry_blacklist = tk.Entry(
            self.scope_input_row,
            textvariable=self.var_blacklist,
            bg=CARD_ALT,
            fg=FG,
            insertbackground=FG,
            relief="flat",
            font=("Microsoft YaHei UI", 9),
        )
        self.entry_whitelist = tk.Entry(
            self.scope_input_row,
            textvariable=self.var_whitelist,
            bg=CARD_ALT,
            fg=CYAN,
            insertbackground=FG,
            relief="flat",
            font=("Microsoft YaHei UI", 9),
        )

        # Speed & Schedule Card
        cfg_card = tk.Frame(
            main,
            bg=CARD,
            padx=self._s(12),
            pady=self._s(10),
            highlightbackground=BORDER,
            highlightthickness=1,
        )
        cfg_card.pack(fill="x", pady=(0, self._s(10)))

        self.var_min_delay = tk.StringVar(value=str(self.config.min_delay_sec))
        self.var_max_delay = tk.StringVar(value=str(self.config.max_delay_sec))
        self.var_countdown = tk.StringVar(value=str(self.config.countdown_sec))
        self.var_sched_time = tk.StringVar(value=self.config.schedule_time)

        row1 = tk.Frame(cfg_card, bg=CARD)
        row1.pack(fill="x", pady=(0, self._s(8)))
        self._inline_field(row1, "发送间隔(秒，建议1~3):", self.var_min_delay, width=5)
        tk.Label(row1, text="~", font=("Microsoft YaHei UI", 9), fg=MUTED, bg=CARD).pack(
            side="left", padx=(0, self._s(4))
        )
        tk.Entry(
            row1,
            textvariable=self.var_max_delay,
            bg=CARD_ALT,
            fg=FG,
            insertbackground=FG,
            relief="flat",
            width=5,
            font=("Microsoft YaHei UI", 9),
        ).pack(side="left", padx=(0, self._s(12)), ipady=self._s(2))
        self._inline_field(row1, "倒计时(秒):", self.var_countdown, width=5)
        self._inline_field(row1, "每日定时:", self.var_sched_time, width=7)

        self._make_btn(row1, "💾 保存设置", bg=CARD_ALT, fg=GREEN, cmd=self._save_settings).pack(side="right")

        row3 = tk.Frame(cfg_card, bg=CARD)
        row3.pack(fill="x")

        self.sched_status_label = tk.Label(
            row3,
            text="定时任务：检测中...",
            font=("Microsoft YaHei UI", 9),
            fg=ORANGE,
            bg=CARD,
        )
        self.sched_status_label.pack(side="left")

        sched_btns = tk.Frame(row3, bg=CARD)
        sched_btns.pack(side="right")

        self._make_btn(
            sched_btns,
            "⏰ 开启/更新定时",
            bg="#1F3B36",
            fg=GREEN,
            cmd=self._enable_schedule,
        ).pack(side="left", padx=(0, self._s(6)))

        self._make_btn(
            sched_btns,
            "🗑️ 关闭定时",
            bg=CARD_ALT,
            fg=MUTED,
            cmd=self._remove_schedule,
        ).pack(side="left", padx=(0, self._s(6)))

        self._make_btn(
            sched_btns,
            "⏱️ 预览倒计时弹窗",
            bg=CARD_ALT,
            fg=CYAN,
            cmd=self._preview_countdown,
        ).pack(side="left")

        # Log area
        log_card = tk.Frame(
            main,
            bg=CARD,
            padx=self._s(12),
            pady=self._s(10),
            highlightbackground=BORDER,
            highlightthickness=1,
        )
        log_card.pack(fill="both", expand=True)

        log_header = tk.Frame(log_card, bg=CARD)
        log_header.pack(fill="x", pady=(0, self._s(6)))

        self.status_label = tk.Label(
            log_header,
            text="状态：就绪",
            font=("Microsoft YaHei UI", 9, "bold"),
            fg=FG,
            bg=CARD,
        )
        self.status_label.pack(side="left")

        log_btns = tk.Frame(log_header, bg=CARD)
        log_btns.pack(side="right")

        self._make_btn(log_btns, "🧹 清空", bg=CARD_ALT, fg=MUTED, cmd=self._clear_log_box).pack(
            side="left", padx=(0, self._s(6))
        )
        self._make_btn(log_btns, "🔄 重置今日记录", bg=CARD_ALT, fg=ORANGE, cmd=self._reset_today_history).pack(
            side="left", padx=(0, self._s(6))
        )
        self._make_btn(log_btns, "📂 数据/日志目录", bg=CARD_ALT, fg=MUTED, cmd=self._open_data_dir).pack(
            side="left"
        )

        self.log_box = scrolledtext.ScrolledText(
            log_card,
            bg="#11131C",
            fg="#E4E6F0",
            insertbackground=FG,
            font=("Consolas", 9),
            relief="flat",
            height=7,
            state="disabled",
            wrap="word",
        )
        self.log_box.pack(fill="both", expand=True)

        self._append_log(
            "💡 提示：手动点「立即续火花」可随时重复发送；当天只要手动发过一次，定时自动续火花就不会再重复自动触发。"
        )

    def _make_btn(
        self,
        parent: tk.Widget,
        text: str,
        bg: str,
        fg: str,
        cmd,
        bold: bool = False,
    ) -> tk.Button:
        return tk.Button(
            parent,
            text=text,
            font=("Microsoft YaHei UI", 9, "bold" if bold else "normal"),
            bg=bg,
            fg=fg,
            activebackground=BORDER,
            activeforeground=fg,
            relief="flat",
            padx=self._s(10),
            pady=self._s(6),
            cursor="hand2",
            command=cmd,
        )

    def _inline_field(
        self,
        parent: tk.Widget,
        label: str,
        var: tk.StringVar,
        width: int = 6,
    ) -> None:
        tk.Label(parent, text=label, font=("Microsoft YaHei UI", 9), fg=MUTED, bg=CARD).pack(
            side="left", padx=(0, self._s(4))
        )
        tk.Entry(
            parent,
            textvariable=var,
            bg=CARD_ALT,
            fg=FG,
            insertbackground=FG,
            relief="flat",
            width=width,
            font=("Microsoft YaHei UI", 9),
        ).pack(side="left", padx=(0, self._s(10)), ipady=self._s(2))

    def _refresh_sticker_preview(self) -> None:
        try:
            idx = max(1, int(self.var_sticker.get().strip()))
        except Exception:
            idx = self.config.sticker_index

        catalog = load_sticker_catalog()
        matched = next((x for x in catalog if int(x.get("index", 0)) == idx), None)
        if matched and Path(matched["file"]).exists():
            try:
                px = self._s(42)
                pil_img = Image.open(matched["file"]).convert("RGBA")
                pil_img.thumbnail((px, px))
                self._preview_photo = ImageTk.PhotoImage(pil_img)
                self.preview_box.config(image=self._preview_photo, text="", width=px, height=px)
                lock_txt = "（已锁定此表情）" if self.var_lock_sticker.get() else "（按位置发送）"
                self.sticker_hint.config(
                    text=f"当前预览：收藏第 {idx} 个表情 {lock_txt}",
                    fg=CYAN,
                )
                return
            except Exception:
                pass

        self._preview_photo = None
        self.preview_box.config(image="", text=f"#{idx}", width=3, height=0)
        self.sticker_hint.config(
            text=f"当前选择：收藏第 {idx} 个表情（点右侧「浏览/自选收藏表情」可拉取预览图）",
            fg=MUTED,
        )

    def _on_sticker_index_changed(self) -> None:
        try:
            idx = int(self.var_sticker.get().strip())
            if idx < 1:
                return
        except Exception:
            return
        self.config.sticker_index = idx
        # Keep URL keyword synced with cached item for this index (or clear if uncached)
        catalog = load_sticker_catalog()
        matched = next((x for x in catalog if int(x.get("index", 0)) == idx), None)
        self.config.sticker_url_keyword = str(matched.get("id", "")) if matched else ""
        if not matched:
            self.var_lock_sticker.set(False)
            self.config.lock_sticker_by_id = False
        self.config.save()
        self._refresh_sticker_preview()

    def _on_lock_toggled(self) -> None:
        want_lock = bool(self.var_lock_sticker.get())
        if want_lock and not self.config.sticker_url_keyword:
            catalog = load_sticker_catalog()
            matched = next(
                (x for x in catalog if int(x.get("index", 0)) == self.config.sticker_index),
                None,
            )
            if matched:
                self.config.sticker_url_keyword = str(matched.get("id", ""))
            else:
                self.var_lock_sticker.set(False)
                messagebox.showinfo(
                    "需要先拉取表情",
                    "请先点击右侧「🖼️ 浏览/自选收藏表情」拉取一次表情列表，选择后再开启锁定。",
                )
                return
        self.config.lock_sticker_by_id = want_lock
        self.config.save()
        self._refresh_sticker_preview()

    def _update_scope_ui(self) -> None:
        is_wl = self.var_send_mode.get() == "whitelist"
        if is_wl:
            self.entry_blacklist.grid_forget()
            self.scope_list_label.config(text="指定发送好友(逗号分隔):", fg=CYAN)
            self.entry_whitelist.grid(row=0, column=1, sticky="ew", ipady=self._s(2))
            self.cb_wl_spark.config(state="normal")
        else:
            self.entry_whitelist.grid_forget()
            self.scope_list_label.config(text="排除黑名单(可选，逗号分隔):", fg=MUTED)
            self.entry_blacklist.grid(row=0, column=1, sticky="ew", ipady=self._s(2))
            self.cb_wl_spark.config(state="disabled")

    def _on_scope_mode_changed(self) -> None:
        self._update_scope_ui()
        self._save_settings(silent=True)

    def _open_friend_picker(self) -> None:
        if self._worker and self._worker.is_alive():
            messagebox.showwarning("任务运行中", "请先等待当前任务完成再读取好友列表。")
            return

        current_wl = [
            x.strip()
            for x in self.var_whitelist.get().replace("，", ",").split(",")
            if x.strip()
        ]

        def _on_picked(names: list[str]) -> None:
            self.var_whitelist.set(", ".join(names))
            if names:
                self.var_send_mode.set("whitelist")
            self._update_scope_ui()
            self._save_settings(silent=True)
            self._append_log(
                f"👥 已保存指定好友名单（共 {len(names)} 人）：{', '.join(names) if names else '空'}"
            )

        FriendPickerDialog(
            self.root,
            self.config,
            initial_selected=current_wl,
            on_confirm=_on_picked,
            on_log=self._append_log,
        )

    def _open_sticker_picker(self) -> None:
        if self._worker and self._worker.is_alive():
            messagebox.showwarning("任务运行中", "请先等待当前任务完成再拉取表情。")
            return

        def _on_picked(num: int, sticker_id: str) -> None:
            self.var_sticker.set(str(num))
            self.config.sticker_index = num
            self.config.sticker_url_keyword = sticker_id
            self.config.save()
            self._refresh_sticker_preview()
            self._append_log(f"🖼️ 已切换为：收藏第 {num} 个表情")

        StickerPickerDialog(self.root, self.config, on_select=_on_picked, on_log=self._append_log)

    def _append_log(self, text: str) -> None:
        def _do() -> None:
            self.log_box.config(state="normal")
            self.log_box.insert("end", text + "\n")
            self.log_box.see("end")
            self.log_box.config(state="disabled")

        self.root.after(0, _do)

    def _clear_log_box(self) -> None:
        self.log_box.config(state="normal")
        self.log_box.delete("1.0", "end")
        self.log_box.config(state="disabled")

    def _refresh_status(self) -> None:
        self.history = SentHistory()
        today_cnt = len(self.history.get_today_records())
        self.today_badge.config(text=f"今日已发: {today_cnt} 人")

        enabled, msg = get_task_status()
        self.sched_status_label.config(
            text=f"定时任务：{msg}",
            fg=GREEN if enabled else ORANGE,
        )

    def _save_settings(self, silent: bool = False) -> bool:
        try:
            sticker_idx = int(self.var_sticker.get().strip())
            min_d = float(self.var_min_delay.get().strip())
            max_d = float(self.var_max_delay.get().strip())
            cd = int(self.var_countdown.get().strip())
            sched = self.var_sched_time.get().strip()
            parts = sched.split(":")
            if len(parts) != 2 or not (0 <= int(parts[0]) <= 23 and 0 <= int(parts[1]) <= 59):
                raise ValueError("定时时间格式应为 HH:MM（例如 00:01）")
            if sticker_idx < 1:
                raise ValueError("收藏表情序号必须 >= 1")
            if min_d < 0.0 or max_d < min_d:
                raise ValueError("发送间隔需满足 0.0 <= 最小 <= 最大")
            if cd < 3:
                raise ValueError("倒计时秒数建议 >= 3 秒")
        except Exception as exc:
            messagebox.showerror("参数错误", str(exc))
            return False

        # If sticker_index changed via typing, sync or clear locked ID so user's chosen number always wins!
        if sticker_idx != self.config.sticker_index:
            catalog = load_sticker_catalog()
            matched = next((x for x in catalog if int(x.get("index", 0)) == sticker_idx), None)
            self.config.sticker_url_keyword = str(matched.get("id", "")) if matched else ""
            if not matched:
                self.var_lock_sticker.set(False)

        self.config.sticker_index = sticker_idx
        self.config.lock_sticker_by_id = bool(self.var_lock_sticker.get())
        self.config.send_mode = self.var_send_mode.get() or "all_spark"
        self.config.whitelist_require_spark = bool(self.var_wl_spark_only.get())
        self.config.min_delay_sec = min_d
        self.config.max_delay_sec = max_d
        self.config.countdown_sec = cd
        self.config.schedule_time = f"{int(parts[0]):02d}:{int(parts[1]):02d}"
        self.config.blacklist = [
            x.strip() for x in self.var_blacklist.get().replace("，", ",").split(",") if x.strip()
        ]
        self.config.whitelist = [
            x.strip() for x in self.var_whitelist.get().replace("，", ",").split(",") if x.strip()
        ]
        self.config.save()
        self._refresh_sticker_preview()

        if not silent:
            scope_txt = (
                f"仅指定 {len(self.config.whitelist)} 人"
                if self.config.send_mode == "whitelist"
                else "全部有火花好友"
            )
            self._append_log(
                f"💾 设置已保存（范围：{scope_txt}，收藏第 {self.config.sticker_index} 个表情，间隔 {self.config.min_delay_sec}~{self.config.max_delay_sec}s，定时 {self.config.schedule_time}）。"
            )
        return True

    def _enable_schedule(self) -> None:
        if not self._save_settings(silent=True):
            return
        ok, msg = install_daily_task(self.config.schedule_time)
        self._append_log(f"⏰ {msg}")
        self._refresh_status()
        if ok:
            messagebox.showinfo(
                "定时任务已开启",
                f"{msg}\n\n每天到点会弹出 {self.config.countdown_sec} 秒倒计时确认窗口，不想发送可直接取消。",
            )
        else:
            messagebox.showerror("开启失败", msg)

    def _remove_schedule(self) -> None:
        ok, msg = remove_daily_task()
        self._append_log(f"🗑️ {msg}")
        self._refresh_status()
        if not ok:
            messagebox.showerror("删除失败", msg)

    def _preview_countdown(self) -> None:
        if not self._save_settings(silent=True):
            return
        if getattr(sys, "frozen", False):
            subprocess.Popen(
                [sys.executable, "--scheduled", "--preview"],
                cwd=os.path.dirname(sys.executable),
            )
        else:
            exe = sys.executable
            pythonw = os.path.join(os.path.dirname(exe), "pythonw.exe")
            runner = pythonw if os.path.exists(pythonw) else exe
            main_py = os.path.join(os.path.dirname(os.path.abspath(__file__)), "main.py")
            subprocess.Popen(
                [runner, main_py, "--scheduled", "--preview"],
                cwd=os.path.dirname(main_py),
            )

    def _reset_today_history(self) -> None:
        self.history = SentHistory()
        cnt = self.history.clear_today()
        self._refresh_status()
        self._append_log(f"🔄 已清空今日已发记录（共清除 {cnt} 条），下次运行可重新给这些好友发送。")

    def _open_data_dir(self) -> None:
        LOGS_DIR.mkdir(parents=True, exist_ok=True)
        os.startfile(str(DATA_DIR))

    def _set_running_state(self, running: bool, status_text: str) -> None:
        def _do() -> None:
            state = "disabled" if running else "normal"
            self.btn_send.config(state=state)
            self.btn_dry.config(state=state)
            self.btn_login.config(state=state)
            self.btn_inspect.config(state=state)
            self.btn_pick_sticker.config(state=state)
            self.btn_pick_friends.config(state=state)
            self.btn_stop.config(state="normal" if running else "disabled")
            self.status_label.config(text=status_text, fg=CYAN if running else GREEN)
            if not running:
                self.config = AppConfig.load()
                self.var_sticker.set(str(self.config.sticker_index))
                self.var_lock_sticker.set(bool(self.config.lock_sticker_by_id))
                self._refresh_status()
                self._refresh_sticker_preview()

        self.root.after(0, _do)

    def _start_task(self, mode: str) -> None:
        if self._worker and self._worker.is_alive():
            messagebox.showwarning("任务运行中", "当前已有任务在执行，请等待完成或先点击「紧急停止」。")
            return
        if not self._save_settings(silent=True):
            return

        self._stop_event.clear()
        labels = {
            "send": "状态：正在手动续火花（极速发送）...",
            "auto_send": "状态：正在执行今日自动续火花...",
            "dry_run": "状态：正在执行演习扫描（不发消息）...",
            "login": "状态：正在打开 Edge 等待登录...",
            "inspect": "状态：正在采集页面结构...",
        }
        self._set_running_state(True, labels.get(mode, "状态：运行中..."))

        def _on_progress(data: dict) -> None:
            txt = (
                f"状态：运行中 | 已扫 {data.get('scanned', 0)} 人 · "
                f"有火花 {data.get('matched', 0)} 人 · 已发 {data.get('sent', 0)} 人"
            )
            self.root.after(0, lambda: self.status_label.config(text=txt, fg=CYAN))

        def _on_alert(msg: str) -> None:
            self.root.after(0, lambda: self.root.bell())

        def _worker_fn() -> None:
            bot = DouyinSparkBot(
                config=self.config,
                on_log=self._append_log,
                on_progress=_on_progress,
                on_alert=_on_alert,
                stop_event=self._stop_event,
            )
            res: RunResult
            if mode == "send":
                res = bot.run_keep_spark(dry_run=False, skip_sent_today=False)
            elif mode == "auto_send":
                res = bot.run_keep_spark(dry_run=False, skip_sent_today=True)
            elif mode == "dry_run":
                res = bot.run_keep_spark(dry_run=True, skip_sent_today=False)
            elif mode == "login":
                res = bot.run_login_only()
            else:
                res = bot.run_inspect()

            if res.error:
                final_status = "状态：结束（有异常，请看日志）"
            elif res.stopped:
                final_status = "状态：已手动停止"
            elif mode in ("send", "auto_send"):
                final_status = f"状态：完成（本次成功续火花 {res.sent} 人）"
            elif mode == "dry_run":
                final_status = f"状态：演习完成（检测到 {res.matched_spark} 位有火花好友）"
            else:
                final_status = "状态：完成"

            self._set_running_state(False, final_status)

        self._worker = threading.Thread(target=_worker_fn, daemon=True)
        self._worker.start()

    def _stop_task(self) -> None:
        self._stop_event.set()
        self._append_log("⏹️ 正在停止任务，请稍候...")
        self.btn_stop.config(state="disabled")

    def _on_close(self) -> None:
        if self._worker and self._worker.is_alive():
            if not messagebox.askyesno("确认退出", "任务仍在运行中，确定要停止并退出吗？"):
                return
            self._stop_event.set()
        self.root.destroy()

    def run(self) -> None:
        self.root.mainloop()
