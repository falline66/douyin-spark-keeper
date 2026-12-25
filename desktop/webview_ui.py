from __future__ import annotations

import base64
import json
import os
import subprocess
import sys
import threading
from dataclasses import asdict
from pathlib import Path
from typing import Any, Optional

import webview

from config import (
    APP_DIR,
    AppConfig,
    BUNDLE_DIR,
    DATA_DIR,
    LOGS_DIR,
    SentHistory,
    load_friends_cache_meta,
    load_sticker_catalog_meta,
)
from douyin_bot import DouyinSparkBot, RunResult
from scheduler import get_task_status, install_daily_task, remove_daily_task


def _get_ui_index_path() -> Path:
    for base in (BUNDLE_DIR, APP_DIR):
        cand = base / "ui" / "index.html"
        if cand.exists():
            return cand
    raise FileNotFoundError("未找到前端 UI 资源文件 ui/index.html")


def _encode_stickers_for_ui() -> list[dict[str, Any]]:
    _, items = load_sticker_catalog_meta()
    encoded: list[dict[str, Any]] = []
    for item in items:
        fpath = Path(item.get("file", ""))
        data_url = ""
        if fpath.exists():
            try:
                raw = fpath.read_bytes()
                b64 = base64.b64encode(raw).decode("ascii")
                mime = "image/webp" if fpath.suffix.lower() == ".webp" else "image/png"
                data_url = f"data:{mime};base64,{b64}"
            except Exception:
                pass
        encoded.append(
            {
                "index": int(item.get("index", 1)),
                "id": str(item.get("id", "")),
                "dataUrl": data_url,
            }
        )
    return encoded


def _build_state_payload(cfg: AppConfig) -> dict[str, Any]:
    hist = SentHistory()
    sched_enabled, sched_msg = get_task_status()
    _, friends = load_friends_cache_meta()
    return {
        "config": asdict(cfg),
        "todayCount": len(hist.get_today_records()),
        "scheduleEnabled": sched_enabled,
        "scheduleStatus": sched_msg,
        "stickers": _encode_stickers_for_ui(),
        "friends": friends,
    }


class SparkWebApi:
    """JS-exposed Python API bridge for the Liquid Glass WebView2 UI.
    Note: All instance state MUST be underscore-prefixed so pywebview only exposes public methods."""

    def __init__(
        self,
        mode: str = "main",
        auto_start_send: bool = False,
    ) -> None:
        self._mode = mode
        self._auto_start_send = auto_start_send
        self._config = AppConfig.load()
        self._window: Optional[webview.Window] = None
        self._countdown_result: str = "cancel"
        self._worker: Optional[threading.Thread] = None
        self._stop_event = threading.Event()

    def _attach_window(self, win: webview.Window) -> None:
        self._window = win

    def _emit_js(self, fn_name: str, payload: Any) -> None:
        if not self._window:
            return
        try:
            data = json.dumps(payload, ensure_ascii=False)
            self._window.evaluate_js(
                f"window.__sparkBridge && window.__sparkBridge.{fn_name}({data});"
            )
        except Exception:
            pass

    def get_bootstrap(self) -> dict[str, Any]:
        self._config = AppConfig.load()
        if self._mode == "countdown":
            scope_desc = (
                f"指定的 {len(self._config.whitelist)} 位好友"
                if self._config.send_mode == "whitelist" and self._config.whitelist
                else "所有有火花好友"
            )
            return {
                "mode": "countdown",
                "countdownSec": max(3, int(self._config.countdown_sec)),
                "description": (
                    f"即将打开浏览器为{scope_desc}发送收藏第 {self._config.sticker_index} 个表情包，"
                    "不想发送可点击取消或按 Esc 键。"
                ),
            }
        return {
            "mode": "main",
            "autoStartSend": self._auto_start_send,
            "state": _build_state_payload(self._config),
        }

    def countdown_choice(self, choice: str) -> dict[str, Any]:
        self._countdown_result = str(choice or "cancel")
        if self._window:
            try:
                self._window.destroy()
            except Exception:
                pass
        return {"ok": True}

    def minimize_window(self) -> dict[str, Any]:
        if self._window:
            try:
                self._window.minimize()
            except Exception:
                pass
        return {"ok": True}

    def close_window(self) -> dict[str, Any]:
        self._stop_event.set()
        if self._window:
            try:
                self._window.destroy()
            except Exception:
                pass
        return {"ok": True}

    def save_settings(self, data: dict[str, Any]) -> dict[str, Any]:
        try:
            sticker_idx = int(data.get("sticker_index", self._config.sticker_index))
            min_d = float(data.get("min_delay_sec", self._config.min_delay_sec))
            max_d = float(data.get("max_delay_sec", self._config.max_delay_sec))
            cd = int(data.get("countdown_sec", self._config.countdown_sec))
            sched = str(data.get("schedule_time", self._config.schedule_time)).strip()
            parts = sched.split(":")
            if len(parts) != 2 or not (0 <= int(parts[0]) <= 23 and 0 <= int(parts[1]) <= 59):
                return {"ok": False, "error": "定时时间格式应为 HH:MM（例如 00:01）"}
            if sticker_idx < 1:
                return {"ok": False, "error": "收藏表情序号必须 >= 1"}
            if min_d < 0.0 or max_d < min_d:
                return {"ok": False, "error": "发送间隔需满足 0 <= 最小 <= 最大"}
            if cd < 3:
                return {"ok": False, "error": "倒计时秒数不能小于 3 秒"}
        except Exception as exc:
            return {"ok": False, "error": f"参数无效：{exc}"}

        _, catalog = load_sticker_catalog_meta()
        if sticker_idx != self._config.sticker_index:
            matched = next((x for x in catalog if int(x.get("index", 0)) == sticker_idx), None)
            self._config.sticker_url_keyword = str(matched.get("id", "")) if matched else ""
            if not matched:
                self._config.lock_sticker_by_id = False

        want_lock = bool(data.get("lock_sticker_by_id", self._config.lock_sticker_by_id))
        if want_lock and not self._config.sticker_url_keyword:
            matched = next((x for x in catalog if int(x.get("index", 0)) == sticker_idx), None)
            if matched:
                self._config.sticker_url_keyword = str(matched.get("id", ""))
            else:
                want_lock = False

        self._config.sticker_index = sticker_idx
        self._config.lock_sticker_by_id = want_lock
        self._config.send_mode = (
            "whitelist" if data.get("send_mode") == "whitelist" else "all_spark"
        )
        self._config.whitelist_require_spark = bool(
            data.get("whitelist_require_spark", True)
        )
        self._config.min_delay_sec = min_d
        self._config.max_delay_sec = max_d
        self._config.countdown_sec = cd
        self._config.schedule_time = f"{int(parts[0]):02d}:{int(parts[1]):02d}"

        bl_raw = str(data.get("blacklist", ""))
        wl_raw = str(data.get("whitelist", ""))
        self._config.blacklist = [
            x.strip() for x in bl_raw.replace("，", ",").split(",") if x.strip()
        ]
        self._config.whitelist = [
            x.strip() for x in wl_raw.replace("，", ",").split(",") if x.strip()
        ]
        self._config.save()
        return {"ok": True, "state": _build_state_payload(self._config)}

    def select_sticker(self, index_1based: int, sticker_id: str) -> dict[str, Any]:
        self._config.sticker_index = max(1, int(index_1based))
        self._config.sticker_url_keyword = str(sticker_id or "")
        self._config.save()
        self._emit_js("onLog", f"🖼️ 已选择收藏第 {self._config.sticker_index} 个表情")
        return {"ok": True, "state": _build_state_payload(self._config)}

    def enable_schedule(self) -> dict[str, Any]:
        ok, msg = install_daily_task(self._config.schedule_time)
        self._emit_js("onLog", f"⏰ {msg}")
        return {"ok": ok, "message": msg, "state": _build_state_payload(self._config)}

    def remove_schedule(self) -> dict[str, Any]:
        ok, msg = remove_daily_task()
        self._emit_js("onLog", f"🗑️ {msg}")
        return {"ok": ok, "message": msg, "state": _build_state_payload(self._config)}

    def preview_countdown(self) -> dict[str, Any]:
        if getattr(sys, "frozen", False):
            subprocess.Popen(
                [sys.executable, "--scheduled", "--preview"],
                cwd=os.path.dirname(sys.executable),
            )
        else:
            exe = sys.executable
            pythonw = os.path.join(os.path.dirname(exe), "pythonw.exe")
            runner = pythonw if os.path.exists(pythonw) else exe
            main_py = str(APP_DIR / "main.py")
            subprocess.Popen([runner, main_py, "--scheduled", "--preview"], cwd=str(APP_DIR))
        return {"ok": True}

    def reset_today(self) -> dict[str, Any]:
        cnt = SentHistory().clear_today()
        msg = f"已清空今日已发记录（共 {cnt} 条）"
        self._emit_js("onLog", f"🔄 {msg}")
        return {"ok": True, "message": msg, "state": _build_state_payload(self._config)}

    def open_data_dir(self) -> dict[str, Any]:
        LOGS_DIR.mkdir(parents=True, exist_ok=True)
        os.startfile(str(DATA_DIR))
        return {"ok": True}

    def stop_task(self) -> dict[str, Any]:
        self._stop_event.set()
        self._emit_js("onLog", "⏹️ 正在停止任务，请稍候...")
        return {"ok": True}

    def _is_busy(self) -> bool:
        return bool(self._worker and self._worker.is_alive())

    def start_task(self, mode: str) -> dict[str, Any]:
        if self._is_busy():
            return {"ok": False, "error": "当前已有任务正在运行，请等待完成或点击停止"}

        self._stop_event.clear()

        def _worker_fn() -> None:
            bot = DouyinSparkBot(
                config=self._config,
                on_log=lambda line: self._emit_js("onLog", line),
                on_progress=lambda data: self._emit_js("onProgress", data),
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

            self._config = AppConfig.load()
            has_err = bool(res.error)
            if has_err:
                status_text = f"执行结束（提示：{res.error}）"
                toast = res.error
            elif res.stopped:
                status_text = "已手动停止"
                toast = "任务已停止"
            elif mode in ("send", "auto_send"):
                status_text = f"完成 · 本次成功续火花 {res.sent} 人"
                toast = f"续火花完成：成功发送 {res.sent} 人"
            elif mode == "dry_run":
                status_text = f"演习完成 · 命中 {res.matched_spark} 位目标好友"
                toast = f"演习完成：命中 {res.matched_spark} 人"
            elif mode == "login":
                status_text = "登录及收藏同步完成"
                toast = "账号登录与收藏表情已同步"
            else:
                status_text = "页面诊断完成"
                toast = "诊断报告已生成到日志目录"

            self._emit_js(
                "onTaskDone",
                {
                    "hasError": has_err,
                    "statusText": status_text,
                    "toast": toast,
                    "state": _build_state_payload(self._config),
                },
            )

        self._worker = threading.Thread(target=_worker_fn, daemon=True)
        self._worker.start()
        return {"ok": True}

    def refresh_stickers(self) -> dict[str, Any]:
        if self._is_busy():
            return {"ok": False, "error": "当前已有任务运行中，请稍后再试"}
        self._stop_event.clear()

        def _worker_fn() -> None:
            bot = DouyinSparkBot(
                config=self._config,
                on_log=lambda line: self._emit_js("onLog", line),
                stop_event=self._stop_event,
            )
            _, err = bot.fetch_favorite_stickers(max_count=0)
            self._config = AppConfig.load()
            self._emit_js(
                "onStickersRefreshed",
                {
                    "error": err,
                    "state": _build_state_payload(self._config),
                },
            )

        self._worker = threading.Thread(target=_worker_fn, daemon=True)
        self._worker.start()
        return {"ok": True}

    def refresh_friends(self) -> dict[str, Any]:
        if self._is_busy():
            return {"ok": False, "error": "当前已有任务运行中，请稍后再试"}
        self._stop_event.clear()

        def _worker_fn() -> None:
            bot = DouyinSparkBot(
                config=self._config,
                on_log=lambda line: self._emit_js("onLog", line),
                stop_event=self._stop_event,
            )
            _, err = bot.fetch_friends_list()
            self._config = AppConfig.load()
            self._emit_js(
                "onFriendsRefreshed",
                {
                    "error": err,
                    "state": _build_state_payload(self._config),
                },
            )

        self._worker = threading.Thread(target=_worker_fn, daemon=True)
        self._worker.start()
        return {"ok": True}


def run_countdown_dialog() -> str:
    api = SparkWebApi(mode="countdown")
    index_path = _get_ui_index_path()
    win = webview.create_window(
        "抖音自动续火花 - 定时提醒",
        url=str(index_path),
        js_api=api,
        width=440,
        height=390,
        resizable=False,
        frameless=True,
        easy_drag=False,
        on_top=True,
        shadow=True,
        background_color="#070912",
    )
    api._attach_window(win)
    webview.start(gui="edgechromium", http_server=True)
    return api._countdown_result


def run_main_window(auto_start_send: bool = False) -> None:
    api = SparkWebApi(mode="main", auto_start_send=auto_start_send)
    index_path = _get_ui_index_path()
    win = webview.create_window(
        "抖音自动续火花助手",
        url=str(index_path),
        js_api=api,
        width=960,
        height=700,
        min_size=(820, 610),
        resizable=True,
        frameless=True,
        easy_drag=False,
        shadow=True,
        background_color="#070912",
    )
    api._attach_window(win)
    webview.start(gui="edgechromium", http_server=True)
