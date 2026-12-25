from __future__ import annotations

import json
import os
import sys
from dataclasses import dataclass, field, asdict
from datetime import date, datetime
from pathlib import Path
from typing import Any

if getattr(sys, "frozen", False):
    APP_DIR = Path(sys.executable).resolve().parent
    BUNDLE_DIR = Path(getattr(sys, "_MEIPASS", APP_DIR))
else:
    APP_DIR = Path(__file__).resolve().parent
    BUNDLE_DIR = APP_DIR

DATA_DIR = Path(os.environ.get("LOCALAPPDATA", str(APP_DIR))) / "DouyinSparkKeeper"
PROJECT_DIR = APP_DIR
CONFIG_FILE = DATA_DIR / "config.json"
HISTORY_FILE = DATA_DIR / "sent_history.json"
PROFILE_DIR = DATA_DIR / "edge_profile"
LOGS_DIR = DATA_DIR / "logs"
STICKER_CACHE_DIR = DATA_DIR / "sticker_cache"
FRIENDS_CACHE_FILE = DATA_DIR / "friends_cache.json"

DEFAULT_SYSTEM_EXCLUDES = [
    "互动消息",
    "系统通知",
    "陌生人消息",
    "粉丝",
    "赞",
    "@我的",
    "评论",
    "抖音小助手",
    "通知",
    "抖店",
    "官方通知",
    "消息通知",
]


def get_icon_path() -> Path | None:
    for base in (BUNDLE_DIR, APP_DIR):
        cand = base / "assets" / "spark.ico"
        if cand.exists():
            return cand
    return None


def clear_sticker_cache() -> None:
    """Remove cached sticker thumbnails (e.g., when switching Douyin accounts or refreshing)."""
    if not STICKER_CACHE_DIR.exists():
        return
    for p in STICKER_CACHE_DIR.glob("*"):
        try:
            if p.is_file():
                p.unlink()
        except Exception:
            pass


def load_sticker_catalog_meta() -> tuple[str, list[dict[str, Any]]]:
    """Return (account_id, stickers_list) from the local per-PC sticker cache."""
    cat_path = STICKER_CACHE_DIR / "catalog.json"
    if not cat_path.exists():
        return "", []
    try:
        data = json.loads(cat_path.read_text(encoding="utf-8"))
        if isinstance(data, dict):
            acc = str(data.get("account_id", ""))
            raw_list = data.get("stickers", [])
        elif isinstance(data, list):
            acc = ""
            raw_list = data
        else:
            return "", []
        valid = [
            x
            for x in raw_list
            if isinstance(x, dict) and Path(x.get("file", "")).exists()
        ]
        return acc, valid
    except Exception:
        return "", []


def clear_friends_cache() -> None:
    try:
        if FRIENDS_CACHE_FILE.exists():
            FRIENDS_CACHE_FILE.unlink()
    except Exception:
        pass


def load_friends_cache_meta() -> tuple[str, list[dict[str, Any]]]:
    """Return (account_id, friends_list) from local per-PC friend cache."""
    if not FRIENDS_CACHE_FILE.exists():
        return "", []
    try:
        data = json.loads(FRIENDS_CACHE_FILE.read_text(encoding="utf-8"))
        if isinstance(data, dict):
            return str(data.get("account_id", "")), list(data.get("friends", []))
    except Exception:
        pass
    return "", []


def save_friends_cache(account_id: str, friends: list[dict[str, Any]]) -> None:
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    FRIENDS_CACHE_FILE.write_text(
        json.dumps(
            {"account_id": account_id, "friends": friends},
            ensure_ascii=False,
            indent=2,
        ),
        encoding="utf-8",
    )


@dataclass
class AppConfig:
    sticker_index: int = 1
    sticker_url_keyword: str = ""
    lock_sticker_by_id: bool = False
    account_id: str = ""
    # "all_spark" = all friends with spark (excluding blacklist); "whitelist" = only specified friends
    send_mode: str = "all_spark"
    # When send_mode == "whitelist", whether to still require a spark badge on those specified friends
    whitelist_require_spark: bool = True
    min_delay_sec: float = 1.2
    max_delay_sec: float = 2.2
    countdown_sec: int = 10
    schedule_time: str = "00:01"
    blacklist: list[str] = field(default_factory=list)
    whitelist: list[str] = field(default_factory=list)
    max_scroll_rounds: int = 35
    keep_open_after_done_sec: int = 1
    selectors: dict[str, str] = field(
        default_factory=lambda: {
            "dm_entry": "",
            "conversation_list": "",
            "conversation_item": "",
            "emoji_button": "",
            "favorite_tab": "",
            "sticker_item": "",
        }
    )

    @classmethod
    def load(cls) -> "AppConfig":
        DATA_DIR.mkdir(parents=True, exist_ok=True)
        LOGS_DIR.mkdir(parents=True, exist_ok=True)
        PROFILE_DIR.mkdir(parents=True, exist_ok=True)
        if not CONFIG_FILE.exists():
            cfg = cls()
            cfg.save()
            return cfg
        try:
            raw = json.loads(CONFIG_FILE.read_text(encoding="utf-8"))
        except Exception:
            cfg = cls()
            cfg.save()
            return cfg

        defaults = asdict(cls())
        merged = {**defaults, **raw}
        if isinstance(raw.get("selectors"), dict):
            merged["selectors"] = {**defaults["selectors"], **raw["selectors"]}
        return cls(**{k: merged[k] for k in defaults})

    def save(self) -> None:
        DATA_DIR.mkdir(parents=True, exist_ok=True)
        LOGS_DIR.mkdir(parents=True, exist_ok=True)
        CONFIG_FILE.write_text(
            json.dumps(asdict(self), ensure_ascii=False, indent=2),
            encoding="utf-8",
        )


class SentHistory:
    """Tracks who has already been sent a spark sticker today to prevent duplicate auto-runs."""

    def __init__(self, path: Path = HISTORY_FILE) -> None:
        self.path = path
        self._data: dict[str, list[dict[str, Any]]] = self._load()

    def _load(self) -> dict[str, list[dict[str, Any]]]:
        if not self.path.exists():
            return {}
        try:
            data = json.loads(self.path.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
        except Exception:
            pass
        return {}

    def _save(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.path.write_text(
            json.dumps(self._data, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )

    @staticmethod
    def today_key() -> str:
        return date.today().isoformat()

    def get_today_records(self) -> list[dict[str, Any]]:
        return list(self._data.get(self.today_key(), []))

    def has_sent_today(self, friend_key: str, friend_name: str) -> bool:
        for item in self._data.get(self.today_key(), []):
            if item.get("key") == friend_key or (
                friend_name and item.get("name") == friend_name
            ):
                return True
        return False

    def mark_sent(self, friend_key: str, friend_name: str, reason: str = "") -> None:
        day = self.today_key()
        records = self._data.setdefault(day, [])
        now_str = datetime.now().strftime("%H:%M:%S")
        for item in records:
            if item.get("key") == friend_key or (
                friend_name and item.get("name") == friend_name
            ):
                item["time"] = now_str
                item["reason"] = reason
                self._save()
                return
        records.append(
            {
                "key": friend_key,
                "name": friend_name,
                "reason": reason,
                "time": now_str,
            }
        )
        keys = sorted(self._data.keys())
        if len(keys) > 30:
            for old_key in keys[:-30]:
                self._data.pop(old_key, None)
        self._save()

    def clear_today(self) -> int:
        day = self.today_key()
        count = len(self._data.get(day, []))
        if day in self._data:
            del self._data[day]
            self._save()
        return count


def create_run_log_path(prefix: str = "run") -> Path:
    LOGS_DIR.mkdir(parents=True, exist_ok=True)
    ts = datetime.now().strftime("%Y%m%d_%H%M%S")
    return LOGS_DIR / f"{prefix}_{ts}.log"
