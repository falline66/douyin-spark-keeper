# 🔥 抖音自动续火花助手（Douyin Spark Keeper）

一款跨平台的抖音自动续火花工具，提供 **Windows 桌面版** 与 **Android 手机/平板原生版** 两个版本，均采用液态玻璃风格界面与流畅动效。

> **核心理念**：仅模拟正常手动发收藏表情的操作，不破解协议、不抓包、不绕过人机验证，所有账号数据与配置均仅保存在本地设备。

---

## 🖼️ 界面预览

### Windows 桌面版（液态玻璃主面板 & 每日 10 秒倒计时确认窗）

<table>
  <tr>
    <td align="center" width="68%">
      <img src="./docs/images/desktop-dashboard.webp" alt="Windows 桌面版主界面" />
      <br /><sub>Windows 桌面版 · 液态玻璃主面板</sub>
    </td>
    <td align="center" width="32%">
      <img src="./docs/images/desktop-countdown.webp" alt="每日 00:01 10秒倒计时确认弹窗" />
      <br /><sub>每日定时 · 10 秒倒计时确认窗</sub>
    </td>
  </tr>
</table>

### Android 原生版（手机竖屏 & 平板横屏双栏自适应）

<p align="center">
  <img src="./docs/images/android-tablet.webp" alt="Android 平板横屏双栏原生界面" width="90%" />
  <br /><sub>Android 原生液态玻璃 UI（平板横屏双栏展示，手机自动切换紧凑单栏）</sub>
</p>

---

## ✨ 功能特性

| 功能 | Windows 桌面版 (`desktop/`) | Android 手机/平板版 (`android/`) |
| :--- | :--- | :--- |
| **全状态火花识别** | 自动识别亮着、熄灭、重燃中的全部火花好友，跳过无火花好友与系统通知 | 同左，额外过滤免打扰铃铛与大 V 认证蓝标 |
| **全量收藏表情预览** | 跟随当前登录抖音账号，16 线程并发同步**全部**收藏表情缩略图，点选即用 | 一键通过无障碍截图裁剪同步**全部**收藏表情真实缩略图，自动跳过开头 `+` 键 |
| **指定好友 / 全量模式** | 支持「全部有火花好友」或「仅指定部分好友」可视化勾选（支持黑名单/白名单） | 同左，支持搜索昵称与一键全选火花好友 |
| **每日定时 + 10 秒倒计时** | 注册 Windows 每日 `00:01` 定时任务，弹出 10 秒倒计时确认窗（随时可取消） | 每日 `00:01` 闹钟唤醒 10 秒圆环倒计时确认页，支持开机自启 |
| **智能去重策略** | 当天手动发过一次后，自动定时任务会跳过；手动点击「立即续火花」不限次数 | 同左 |
| **多设备适配** | 基于 Edge / Chrome WebView2，独立单文件 `.exe` | 100% 原生 Android UI（零 WebView、~109 KB），支持手机竖屏 & 平板横屏双栏 / 左右分栏 |
| **演习模式** | 只扫描不发送，随时验证识别结果 | 同左，并附带悬浮进度条与一键紧急停止 |

---

## 📦 直接下载使用（推荐）

前往本仓库右侧 **[Releases](../../releases)** 页面下载打包好的成品：

- **Windows 电脑版**：下载 `DouyinSparkKeeper-Windows.zip`，解压后双击运行 `抖音自动续火花助手.exe`（需本机装有 Edge 或 Chrome）。
- **Android 手机 / 平板版**：下载 `DouyinSparkKeeper-Android.apk` 安装，打开后点击顶部开启「无障碍服务」与「悬浮窗权限」即可使用。

---

## 🛠️ 从源码自行构建

### 1. Windows 桌面版（`desktop/`）

环境要求：Windows 10/11、Python 3.10+、Microsoft Edge（或 Chrome）。

```powershell
cd desktop
python -m venv .venv
.\.venv\Scripts\activate
pip install -r requirements.txt

# 直接运行源码
python main.py

# 打包为独立单文件 EXE 与分享版 ZIP
powershell -ExecutionPolicy Bypass -File .\build_exe.ps1
```

### 2. Android 原生版（`android/`）

环境要求：JDK 17+（设置 `JAVA_HOME`）、Android SDK 34 + Build-Tools 34.0.0（设置 `ANDROID_HOME`）、Python 3（需安装 `Pillow` 用于生成多分辨率图标）。

```powershell
cd android
powershell -ExecutionPolicy Bypass -File .\build_apk.ps1
# 产物输出至 android\dist\抖音自动续火花助手.apk
```

---

## 🔒 隐私与安全说明

- **本地隔离存储**：Windows 版登录态与配置保存在 `%LOCALAPPDATA%\DouyinSparkKeeper`，Android 版保存在应用私有存储目录，不上传任何服务器。
- **不绕过验证**：若遇到抖音人机校验或需要扫码登录，程序会暂停并等待用户手动完成。
- **合理控制频率**：内置随机发送间隔设置，建议保持默认间隔并仅在合理范围内使用。

---

## ⚠️ 免责声明

本项目仅供个人学习与自动化效率研究使用，请遵守抖音平台相关使用规范。因不当使用导致的账号限制或其他后果，由使用者自行承担。

## 📄 开源协议

基于 [MIT License](./LICENSE) 开源。
