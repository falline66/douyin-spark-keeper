from __future__ import annotations

import argparse
import sys

from config import AppConfig, SentHistory
from douyin_bot import DouyinSparkBot
from scheduler import get_task_status, install_daily_task, remove_daily_task


def _launch_countdown(cfg: AppConfig) -> str:
    try:
        from webview_ui import run_countdown_dialog

        return run_countdown_dialog()
    except Exception:
        from gui import CountdownConfirmDialog

        return CountdownConfirmDialog(cfg).show()


def _launch_main(auto_start_send: bool = False) -> None:
    try:
        from webview_ui import run_main_window

        run_main_window(auto_start_send=auto_start_send)
    except Exception:
        from gui import MainControlApp

        MainControlApp(auto_start_send=auto_start_send).run()


def main() -> int:
    parser = argparse.ArgumentParser(description="抖音网页版自动续火花助手 (Liquid Glass)")
    parser.add_argument(
        "--scheduled",
        action="store_true",
        help="弹出 10 秒倒计时确认窗口（由每天 00:01 定时任务触发）",
    )
    parser.add_argument(
        "--preview",
        action="store_true",
        help="预览倒计时弹窗（即使今日已发也强制显示）",
    )
    parser.add_argument("--run", action="store_true", help="命令行直接执行正式续火花")
    parser.add_argument("--dry-run", action="store_true", help="命令行执行演习扫描（不发送）")
    parser.add_argument("--login", action="store_true", help="打开浏览器扫码登录抖音")
    parser.add_argument("--inspect", action="store_true", help="采集私信页面 DOM 结构诊断报告")
    parser.add_argument("--install-task", nargs="?", const="00:01", help="创建/更新每日定时任务（默认 00:01）")
    parser.add_argument("--remove-task", action="store_true", help="删除定时任务")
    parser.add_argument("--task-status", action="store_true", help="查看定时任务状态")
    args = parser.parse_args()

    cfg = AppConfig.load()

    if args.install_task is not None:
        cfg.schedule_time = args.install_task
        cfg.save()
        ok, msg = install_daily_task(args.install_task)
        print(msg)
        return 0 if ok else 1

    if args.remove_task:
        ok, msg = remove_daily_task()
        print(msg)
        return 0 if ok else 1

    if args.task_status:
        _, msg = get_task_status()
        print(msg)
        return 0

    if args.login:
        res = DouyinSparkBot(cfg).run_login_only()
        return 0 if not res.error else 1

    if args.inspect:
        res = DouyinSparkBot(cfg).run_inspect()
        return 0 if not res.error else 1

    if args.dry_run:
        res = DouyinSparkBot(cfg).run_keep_spark(dry_run=True)
        return 0 if not res.error else 1

    if args.run:
        res = DouyinSparkBot(cfg).run_keep_spark(dry_run=False)
        return 0 if not res.error else 1

    if args.scheduled:
        if not args.preview and len(SentHistory().get_today_records()) > 0:
            return 0
        choice = _launch_countdown(cfg)
        if choice == "cancel":
            return 0
        if choice == "run":
            _launch_main(auto_start_send=True)
            return 0
        _launch_main(auto_start_send=False)
        return 0

    _launch_main(auto_start_send=False)
    return 0


if __name__ == "__main__":
    sys.exit(main())
