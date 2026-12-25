from __future__ import annotations

import subprocess
import sys
from pathlib import Path
from typing import Tuple

from config import APP_DIR

TASK_NAME = "DouyinSparkKeeper_Daily"


def _resolve_task_command() -> tuple[str, str, str]:
    """Return (executable, arguments, working_dir) for Windows Task Scheduler."""
    if getattr(sys, "frozen", False):
        exe = Path(sys.executable).resolve()
        return str(exe), "--scheduled", str(exe.parent)

    # If packaged EXE exists in dist/, prefer it!
    dist_exe = APP_DIR / "dist" / "抖音自动续火花助手.exe"
    if dist_exe.exists():
        return str(dist_exe), "--scheduled", str(dist_exe.parent)

    exe = Path(sys.executable)
    pythonw = exe.with_name("pythonw.exe")
    if not pythonw.exists():
        venv_pythonw = APP_DIR / ".venv" / "Scripts" / "pythonw.exe"
        pythonw = venv_pythonw if venv_pythonw.exists() else exe
    main_py = APP_DIR / "main.py"
    return str(pythonw), f'"{main_py}" --scheduled', str(APP_DIR)


def _run_ps(script: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        [
            "powershell",
            "-NoProfile",
            "-NonInteractive",
            "-ExecutionPolicy",
            "Bypass",
            "-Command",
            script,
        ],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
    )


def install_daily_task(time_hhmm: str = "00:01") -> Tuple[bool, str]:
    """Register or update the daily Windows Scheduled Task using the current user's interactive session."""
    try:
        parts = time_hhmm.strip().split(":")
        hour = int(parts[0])
        minute = int(parts[1])
        if not (0 <= hour <= 23 and 0 <= minute <= 59):
            raise ValueError("时间超出范围")
        formatted_time = f"{hour:02d}:{minute:02d}"
    except Exception:
        return False, f"无效的时间格式: {time_hhmm}（应为 HH:MM，例如 00:01）"

    exec_path, arg_str, workdir = _resolve_task_command()
    exec_ps = exec_path.replace("'", "''")
    arg_ps = arg_str.replace("'", "''")
    workdir_ps = workdir.replace("'", "''")

    ps_script = f"""
$ErrorActionPreference = 'Stop'
$taskName = '{TASK_NAME}'
$action = New-ScheduledTaskAction -Execute '{exec_ps}' -Argument '{arg_ps}' -WorkingDirectory '{workdir_ps}'
$trigger = New-ScheduledTaskTrigger -Daily -At '{formatted_time}'
$settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries `
    -StartWhenAvailable `
    -ExecutionTimeLimit (New-TimeSpan -Hours 1) `
    -MultipleInstances IgnoreNew
$principal = New-ScheduledTaskPrincipal -UserId $env:USERNAME -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Description '每天定时弹出10秒倒计时确认窗口，自动给抖音有火花好友发送收藏表情续火花' -Force | Out-Null
Write-Output "OK:$formatted_time"
"""
    res = _run_ps(ps_script)
    if res.returncode == 0 and "OK:" in res.stdout:
        return True, f"已创建/更新每日 {formatted_time} 定时任务（任务名：{TASK_NAME}）"
    err = (res.stderr or res.stdout).strip()
    return False, f"创建定时任务失败：{err}"


def remove_daily_task() -> Tuple[bool, str]:
    ps_script = f"""
$ErrorActionPreference = 'Stop'
if (Get-ScheduledTask -TaskName '{TASK_NAME}' -ErrorAction SilentlyContinue) {{
    Unregister-ScheduledTask -TaskName '{TASK_NAME}' -Confirm:$false
    Write-Output 'REMOVED'
}} else {{
    Write-Output 'NOT_FOUND'
}}
"""
    res = _run_ps(ps_script)
    if res.returncode == 0:
        if "REMOVED" in res.stdout:
            return True, f"已删除定时任务（{TASK_NAME}）"
        return True, "当前未设置定时任务"
    err = (res.stderr or res.stdout).strip()
    return False, f"删除定时任务失败：{err}"


def get_task_status() -> Tuple[bool, str]:
    """Return (is_enabled, human_readable_status)."""
    ps_script = f"""
$t = Get-ScheduledTask -TaskName '{TASK_NAME}' -ErrorAction SilentlyContinue
if (-not $t) {{
    Write-Output 'NONE'
    exit 0
}}
$info = Get-ScheduledTaskInfo -TaskName '{TASK_NAME}' -ErrorAction SilentlyContinue
$nextRun = if ($info -and $info.NextRunTime) {{ $info.NextRunTime.ToString('yyyy-MM-dd HH:mm') }} else {{ '未知' }}
Write-Output ("EXISTS|" + $t.State + "|" + $nextRun)
"""
    res = _run_ps(ps_script)
    out = (res.stdout or "").strip()
    if out.startswith("EXISTS|"):
        parts = out.split("|")
        state = parts[1] if len(parts) > 1 else "Unknown"
        next_run = parts[2] if len(parts) > 2 else "未知"
        enabled = state.lower() != "disabled"
        return enabled, f"已启用（下次触发: {next_run}）"
    return False, "未开启"
