(() => {
  const state = {
    mode: "main", // "main" | "countdown"
    config: null,
    stickers: [],
    friends: [],
    selectedFriends: new Set(),
    running: false,
    toastTimer: null,
    cdTimer: null,
  };

  const $ = (id) => document.getElementById(id);

  // ==================== INTERACTIVE LIQUID GLASS EFFECTS ====================
  function bindGlassEffects() {
    // Cursor-tracking liquid specular sheen on cards & buttons
    document.addEventListener("pointermove", (e) => {
      const target = e.target.closest(".interactive-glass, .liquid-btn");
      if (!target) return;
      const r = target.getBoundingClientRect();
      const x = ((e.clientX - r.left) / r.width) * 100;
      const y = ((e.clientY - r.top) / r.height) * 100;
      target.style.setProperty("--mx", `${x}%`);
      target.style.setProperty("--my", `${y}%`);
    });

    // Click ripple wave on all liquid buttons
    document.addEventListener("pointerdown", (e) => {
      const btn = e.target.closest(".liquid-btn");
      if (!btn || btn.disabled) return;
      const r = btn.getBoundingClientRect();
      const size = Math.max(r.width, r.height) * 0.7;
      const wave = document.createElement("span");
      wave.className = "ripple";
      wave.style.width = `${size}px`;
      wave.style.height = `${size}px`;
      wave.style.left = `${e.clientX - r.left - size / 2}px`;
      wave.style.top = `${e.clientY - r.top - size / 2}px`;
      btn.appendChild(wave);
      setTimeout(() => wave.remove(), 580);
    });
  }

  function showToast(msg, color = "#25f4ee") {
    const toast = $("toast");
    const txt = $("toastText");
    const dot = toast.querySelector(".toast-dot");
    txt.textContent = msg;
    dot.style.background = color;
    dot.style.boxShadow = `0 0 10px ${color}`;
    toast.classList.add("show");
    clearTimeout(state.toastTimer);
    state.toastTimer = setTimeout(() => toast.classList.remove("show"), 2600);
  }

  function positionSegThumb(containerEl, thumbEl) {
    if (!containerEl || !thumbEl) return;
    const active = containerEl.querySelector(".seg-btn.active");
    if (!active) return;
    const cr = containerEl.getBoundingClientRect();
    const ar = active.getBoundingClientRect();
    thumbEl.style.width = `${ar.width}px`;
    thumbEl.style.transform = `translateX(${ar.left - cr.left - 4}px)`;
  }

  function popNumber(el, newVal) {
    const prev = el.textContent;
    el.textContent = String(newVal);
    if (prev !== String(newVal)) {
      el.classList.remove("pop");
      void el.offsetWidth;
      el.classList.add("pop");
      setTimeout(() => el.classList.remove("pop"), 260);
    }
  }

  // ==================== TAB & MODAL TRANSITIONS ====================
  function switchTab(tabName) {
    document.querySelectorAll("#mainNav .seg-btn").forEach((b) => {
      const isAct = b.dataset.tab === tabName;
      b.classList.toggle("active", isAct);
      b.setAttribute("aria-selected", String(isAct));
    });
    positionSegThumb($("mainNav"), $("navThumb"));

    document.querySelectorAll(".tab-panel").forEach((p) => {
      p.classList.toggle("active", p.id === `tab-${tabName}`);
    });
    if (tabName === "settings") {
      requestAnimationFrame(() => positionSegThumb($("scopeSegmented"), $("scopeThumb")));
    }
  }

  function openModal(id) {
    const el = $(id);
    if (!el) return;
    el.classList.add("open");
    el.setAttribute("aria-hidden", "false");
  }

  function closeModal(id) {
    const el = $(id);
    if (!el) return;
    el.classList.remove("open");
    el.setAttribute("aria-hidden", "true");
  }

  // ==================== RENDERING STATE ====================
  function setScopeModeUI(mode) {
    document.querySelectorAll("#scopeSegmented .seg-btn").forEach((b) => {
      b.classList.toggle("active", b.dataset.scope === mode);
    });
    requestAnimationFrame(() => positionSegThumb($("scopeSegmented"), $("scopeThumb")));
    $("scopeAllBox").classList.toggle("hidden", mode === "whitelist");
    $("scopeWlBox").classList.toggle("hidden", mode !== "whitelist");
  }

  function renderDashboardSummary() {
    const cfg = state.config;
    if (!cfg) return;

    // Sticker card
    const idx = cfg.sticker_index || 1;
    $("dashStickerIdx").textContent = String(idx);
    $("stickerLockChip").textContent = cfg.lock_sticker_by_id ? "已锁定表情" : "按位置发送";
    $("stickerLockChip").className = cfg.lock_sticker_by_id ? "chip chip-coral" : "chip";

    const preview = $("dashStickerPreview");
    const matched = state.stickers.find((s) => Number(s.index) === Number(idx));
    if (matched && matched.dataUrl) {
      preview.innerHTML = `<img src="${matched.dataUrl}" alt="表情 #${idx}" />`;
    } else {
      preview.innerHTML = `<span class="thumb-placeholder">#${idx}</span>`;
    }

    // Scope card
    const isWl = cfg.send_mode === "whitelist";
    const wl = (cfg.whitelist || []).filter(Boolean);
    const bl = (cfg.blacklist || []).filter(Boolean);
    if (isWl) {
      $("scopeModeChip").textContent = cfg.whitelist_require_spark ? "指定 · 需有火花" : "指定 · 必发";
      $("scopeModeChip").className = "chip chip-coral";
      $("dashScopeTitle").textContent = wl.length ? `仅发给指定的 ${wl.length} 位好友` : "尚未选择指定好友";
      $("dashScopeDesc").textContent = wl.length
        ? wl.slice(0, 5).join("、") + (wl.length > 5 ? ` 等 ${wl.length} 人` : "")
        : "点下方按钮勾选要发送的好友";
    } else {
      $("scopeModeChip").textContent = "全部有火花";
      $("scopeModeChip").className = "chip chip-cyan";
      $("dashScopeTitle").textContent = "全部有火花好友";
      $("dashScopeDesc").textContent = bl.length
        ? `已排除黑名单 ${bl.length} 人：${bl.slice(0, 4).join("、")}`
        : "自动发给私信中亮着、熄灭、重燃中的全部火花好友";
    }
  }

  function applyState(payload) {
    state.config = payload.config;
    state.stickers = payload.stickers || [];
    state.friends = payload.friends || [];

    $("todayCount").textContent = String(payload.todayCount || 0);
    $("dashSchedText").textContent = payload.scheduleEnabled
      ? `${payload.config.schedule_time} · 已启用`
      : "未开启";
    $("dashSchedText").style.color = payload.scheduleEnabled ? "#7af5b0" : "#ffd166";
    $("schedStatusDetail").textContent = `当前状态：${payload.scheduleStatus}`;

    // Populate settings inputs
    const cfg = state.config;
    $("inputBlacklist").value = (cfg.blacklist || []).join(", ");
    $("inputWhitelist").value = (cfg.whitelist || []).join(", ");
    $("chkWlSparkOnly").checked = Boolean(cfg.whitelist_require_spark);
    $("inputMinDelay").value = cfg.min_delay_sec;
    $("inputMaxDelay").value = cfg.max_delay_sec;
    $("inputStickerIdx").value = cfg.sticker_index;
    $("chkLockSticker").checked = Boolean(cfg.lock_sticker_by_id);
    $("inputSchedTime").value = cfg.schedule_time || "00:01";
    $("inputCountdown").value = cfg.countdown_sec || 10;

    setScopeModeUI(cfg.send_mode || "all_spark");
    renderDashboardSummary();
  }

  function renderStickerGrid() {
    const grid = $("stickerGrid");
    const sub = $("stickerModalSub");
    const curIdx = state.config ? Number(state.config.sticker_index) : 1;
    if (sub) {
      sub.textContent = state.stickers.length
        ? `已同步当前账号全部 ${state.stickers.length} 个收藏表情，点击任意表情即可切换`
        : "点击任意表情即可切换，自动跟随当前登录抖音账号";
    }
    if (!state.stickers.length) {
      grid.innerHTML = `<div class="empty-state" style="grid-column:1/-1">暂无本地收藏表情缓存。<br>点击右上角「🔄 同步当前账号收藏」即可自动读取你的全部抖音收藏表情！</div>`;
      return;
    }
    grid.innerHTML = state.stickers
      .map((s, i) => {
        const sel = Number(s.index) === curIdx ? "selected" : "";
        const delay = i < 20 ? Math.min(i * 14, 240) : 0;
        return `
          <div class="sticker-tile ${sel}" data-idx="${s.index}" data-id="${s.id || ""}" style="animation-delay:${delay}ms">
            <img src="${s.dataUrl}" loading="lazy" alt="收藏 #${s.index}" />
            <div class="tile-badge">${sel ? "✓ " : ""}第 ${s.index} 个</div>
          </div>`;
      })
      .join("");
  }

  function renderFriendList() {
    const list = $("friendList");
    const kw = ($("friendSearch").value || "").trim().toLowerCase();
    const cachedNames = new Set(state.friends.map((f) => f.name));
    const rows = [];
    for (const sName of Array.from(state.selectedFriends).sort()) {
      if (!cachedNames.has(sName)) {
        rows.push({ name: sName, hasSpark: false, custom: true });
      }
    }
    rows.push(...state.friends);

    const filtered = rows.filter((r) => !kw || r.name.toLowerCase().includes(kw));
    if (!filtered.length) {
      list.innerHTML = `<div class="empty-state">${
        state.friends.length ? "未找到匹配的好友昵称" : "暂无本地好友缓存，点击右上角「🔄 刷新好友列表」即可读取！"
      }</div>`;
    } else {
      list.innerHTML = filtered
        .map((f) => {
          const checked = state.selectedFriends.has(f.name);
          const safeName = f.name.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/"/g, "&quot;");
          return `
            <div class="friend-row ${checked ? "checked" : ""}" data-name="${safeName}">
              <div class="friend-left">
                <span class="check-circle">
                  ${checked ? '<svg viewBox="0 0 24 24" width="12" height="12" fill="none" stroke="#fff" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><polyline points="20 6 9 17 4 12"/></svg>' : ""}
                </span>
                <span class="friend-name">${safeName}</span>
              </div>
              ${f.hasSpark ? '<span class="spark-tag">🔥 有火花</span>' : f.custom ? '<span class="chip chip-cyan">手动</span>' : ""}
            </div>`;
        })
        .join("");
    }
    $("friendPickedCount").textContent = `已选 ${state.selectedFriends.size} 位好友`;
  }

  // ==================== LOGS & PROGRESS CALLBACKS (FROM PYTHON) ====================
  function appendLog(line) {
    const box = $("logConsole");
    const div = document.createElement("div");
    div.className = "log-line";
    if (line.includes("✅") || line.includes("🎉")) div.classList.add("log-ok");
    else if (line.includes("🔥")) div.classList.add("log-fire");
    else if (line.includes("⚠️") || line.includes("⏳")) div.classList.add("log-warn");
    else if (line.includes("❌")) div.classList.add("log-err");
    else if (line.includes("⏭️") || line.includes("🚫")) div.classList.add("log-skip");
    div.textContent = line;
    box.appendChild(div);
    box.scrollTop = box.scrollHeight;
  }

  function setRunningUI(running, statusMsg, dotClass = "ready") {
    state.running = running;
    $("btnSend").disabled = running;
    $("btnDryRun").disabled = running;
    $("btnLogin").disabled = running;
    $("btnInspect").disabled = running;
    $("btnStop").classList.toggle("hidden", !running);
    $("btnStop").disabled = false;

    const icon = $("btnSendIcon");
    if (running) {
      icon.innerHTML = `<svg class="spin" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="2.4"><circle cx="12" cy="12" r="9" stroke-opacity="0.25"/><path d="M21 12a9 9 0 0 0-9-9" stroke-linecap="round"/></svg>`;
      $("btnSendText").textContent = "正在执行...";
    } else {
      icon.innerHTML = `<svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M8.5 14.5A2.5 2.5 0 0 0 11 12c0-1.38-.5-2-1-3-1.072-2.143-.224-4.054 2-6 .5 2.5 2 4.9 4 6.5 2 1.6 3 3.5 3 5.5a7 7 0 1 1-14 0c0-1.153.433-2.294 1-3a2.5 2.5 0 0 0 2.5 2.5z"/></svg>`;
      $("btnSendText").textContent = "立即续火花";
    }

    $("statusDot").className = `status-dot ${running ? "running" : dotClass}`;
    if (statusMsg) $("statusText").textContent = statusMsg;
  }

  window.__sparkBridge = {
    onLog(line) {
      appendLog(line);
    },
    onProgress(data) {
      popNumber($("statScanned"), data.scanned ?? 0);
      popNumber($("statMatched"), data.matched ?? 0);
      popNumber($("statSent"), data.sent ?? 0);
    },
    onTaskDone(info) {
      setRunningUI(false, info.statusText || "完成", info.hasError ? "error" : "ready");
      if (info.state) applyState(info.state);
      if (info.toast) showToast(info.toast, info.hasError ? "#ff5b7e" : "#2ed573");
    },
    onStickersRefreshed(payload) {
      $("btnSyncStickers").disabled = false;
      $("syncStickersLabel").textContent = "🔄 同步当前账号收藏";
      if (payload.error) {
        showToast(`同步失败：${payload.error}`, "#ff5b7e");
        return;
      }
      if (payload.state) applyState(payload.state);
      renderStickerGrid();
      showToast(`已同步 ${state.stickers.length} 个收藏表情`, "#2ed573");
    },
    onFriendsRefreshed(payload) {
      $("btnSyncFriends").disabled = false;
      $("syncFriendsLabel").textContent = "🔄 刷新好友列表";
      if (payload.error) {
        showToast(`读取失败：${payload.error}`, "#ff5b7e");
        return;
      }
      if (payload.state) applyState(payload.state);
      renderFriendList();
      showToast(`已读取 ${state.friends.length} 位好友`, "#2ed573");
    },
  };

  // ==================== API CALLS ====================
  function collectSettingsFromUI() {
    const activeScope =
      document.querySelector("#scopeSegmented .seg-btn.active")?.dataset.scope || "all_spark";
    return {
      sticker_index: parseInt($("inputStickerIdx").value, 10) || 1,
      lock_sticker_by_id: $("chkLockSticker").checked,
      send_mode: activeScope,
      whitelist_require_spark: $("chkWlSparkOnly").checked,
      min_delay_sec: parseFloat($("inputMinDelay").value),
      max_delay_sec: parseFloat($("inputMaxDelay").value),
      countdown_sec: parseInt($("inputCountdown").value, 10) || 10,
      schedule_time: $("inputSchedTime").value || "00:01",
      blacklist: $("inputBlacklist").value,
      whitelist: $("inputWhitelist").value,
    };
  }

  async function saveSettings(silent = false) {
    const res = await window.pywebview.api.save_settings(collectSettingsFromUI());
    if (!res.ok) {
      showToast(res.error || "参数格式错误", "#ff5b7e");
      return false;
    }
    applyState(res.state);
    if (!silent) showToast("设置已保存", "#2ed573");
    return true;
  }

  async function triggerTask(mode) {
    if (state.running) return;
    if (!(await saveSettings(true))) return;
    popNumber($("statScanned"), 0);
    popNumber($("statMatched"), 0);
    popNumber($("statSent"), 0);
    const labelMap = {
      send: "正在执行续火花（手动发送）...",
      auto_send: "正在执行每日自动续火花...",
      dry_run: "正在执行演习扫描（只扫不发）...",
      login: "正在打开浏览器登录并同步收藏表情...",
      inspect: "正在采集页面诊断结构...",
    };
    setRunningUI(true, labelMap[mode] || "运行中...");
    const res = await window.pywebview.api.start_task(mode);
    if (!res.ok) {
      setRunningUI(false, res.error || "启动失败", "error");
      showToast(res.error || "启动失败", "#ff5b7e");
    }
  }

  // ==================== COUNTDOWN MODE ====================
  function startCountdownMode(init) {
    state.mode = "countdown";
    $("mainApp").classList.add("hidden");
    $("countdownApp").classList.remove("hidden");

    const totalSec = Math.max(3, Number(init.countdownSec || 10));
    const totalMs = totalSec * 1000;
    let remMs = totalMs;
    const circumference = 2 * Math.PI * 58;
    const circle = $("cdRingCircle");
    circle.style.strokeDasharray = String(circumference);

    $("cdDesc").textContent = init.description || "即将打开浏览器自动发送续火花表情，不想发可直接取消。";

    let lastWhole = totalSec;
    $("cdNum").textContent = String(totalSec);

    const finish = (choice) => {
      clearInterval(state.cdTimer);
      window.pywebview.api.countdown_choice(choice);
    };

    $("btnCdNow").onclick = () => finish("run");
    $("btnCdCancel").onclick = () => finish("cancel");
    $("btnCdClose").onclick = () => finish("cancel");
    $("btnCdPanel").onclick = () => finish("panel");
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape") finish("cancel");
    });

    const startTs = performance.now();
    state.cdTimer = setInterval(() => {
      const elapsed = performance.now() - startTs;
      remMs = Math.max(0, totalMs - elapsed);
      const ratio = remMs / totalMs;
      circle.style.strokeDashoffset = String(circumference * (1 - ratio));

      const sec = Math.ceil(remMs / 1000);
      if (sec !== lastWhole && sec > 0) {
        lastWhole = sec;
        const numEl = $("cdNum");
        numEl.textContent = String(sec);
        numEl.classList.remove("tick");
        void numEl.offsetWidth;
        numEl.classList.add("tick");
      }
      if (remMs <= 0) {
        finish("run");
      }
    }, 50);
  }

  // ==================== EVENT WIRING ====================
  function bindMainEvents() {
    // Top window controls
    $("btnMin").onclick = () => window.pywebview.api.minimize_window();
    $("btnClose").onclick = () => window.pywebview.api.close_window();

    // Main tab switcher
    document.querySelectorAll("#mainNav .seg-btn").forEach((btn) => {
      btn.onclick = () => switchTab(btn.dataset.tab);
    });
    $("btnJumpSettings").onclick = () => switchTab("settings");

    // Scope segmented control
    document.querySelectorAll("#scopeSegmented .seg-btn").forEach((btn) => {
      btn.onclick = async () => {
        setScopeModeUI(btn.dataset.scope);
        await saveSettings(true);
      };
    });

    // Primary & secondary task triggers
    $("btnSend").onclick = () => triggerTask("send");
    $("btnDryRun").onclick = () => triggerTask("dry_run");
    $("btnLogin").onclick = () => triggerTask("login");
    $("btnInspect").onclick = () => triggerTask("inspect");
    $("btnStop").onclick = async () => {
      $("btnStop").disabled = true;
      await window.pywebview.api.stop_task();
      showToast("正在停止任务...", "#ffb020");
    };

    // Quick sticker stepper on dashboard
    const stepSticker = async (delta) => {
      const next = Math.max(1, (parseInt($("inputStickerIdx").value, 10) || 1) + delta);
      $("inputStickerIdx").value = String(next);
      await saveSettings(true);
      showToast(`已切换为收藏第 ${next} 个表情`);
    };
    $("btnStickerDec").onclick = () => stepSticker(-1);
    $("btnStickerInc").onclick = () => stepSticker(1);

    // Open Sticker Modal
    const openStickers = () => {
      renderStickerGrid();
      openModal("stickerModal");
      if (!state.stickers.length) $("btnSyncStickers").click();
    };
    $("btnOpenStickers").onclick = openStickers;
    $("btnOpenStickers2").onclick = openStickers;
    $("dashStickerPreview").onclick = openStickers;

    $("stickerGrid").onclick = async (e) => {
      const tile = e.target.closest(".sticker-tile");
      if (!tile) return;
      const idx = parseInt(tile.dataset.idx, 10);
      const sid = tile.dataset.id || "";
      const res = await window.pywebview.api.select_sticker(idx, sid);
      if (res.ok) {
        applyState(res.state);
        renderStickerGrid();
        closeModal("stickerModal");
        showToast(`已选择收藏第 ${idx} 个表情`, "#2ed573");
      }
    };

    $("btnSyncStickers").onclick = async () => {
      $("btnSyncStickers").disabled = true;
      $("syncStickersLabel").textContent = "⏳ 同步中...";
      const res = await window.pywebview.api.refresh_stickers();
      if (!res.ok) {
        $("btnSyncStickers").disabled = false;
        $("syncStickersLabel").textContent = "🔄 同步当前账号收藏";
        showToast(res.error || "正在运行其他任务", "#ffb020");
      }
    };

    // Open Friend Modal
    const openFriends = () => {
      const current = ($("inputWhitelist").value || "")
        .replace(/，/g, ",")
        .split(",")
        .map((s) => s.trim())
        .filter(Boolean);
      state.selectedFriends = new Set(current);
      $("friendSearch").value = "";
      renderFriendList();
      openModal("friendModal");
      if (!state.friends.length) $("btnSyncFriends").click();
    };
    $("btnOpenFriends").onclick = openFriends;
    $("btnOpenFriends2").onclick = openFriends;

    $("friendSearch").oninput = () => renderFriendList();
    $("friendList").onclick = (e) => {
      const row = e.target.closest(".friend-row");
      if (!row) return;
      const name = row.dataset.name;
      if (state.selectedFriends.has(name)) state.selectedFriends.delete(name);
      else state.selectedFriends.add(name);
      renderFriendList();
    };
    $("btnSelAllSpark").onclick = () => {
      state.friends.forEach((f) => {
        if (f.hasSpark) state.selectedFriends.add(f.name);
      });
      renderFriendList();
    };
    $("btnClearFriends").onclick = () => {
      state.selectedFriends.clear();
      renderFriendList();
    };
    $("btnConfirmFriends").onclick = async () => {
      const names = Array.from(state.selectedFriends);
      $("inputWhitelist").value = names.join(", ");
      if (names.length > 0) setScopeModeUI("whitelist");
      await saveSettings(true);
      closeModal("friendModal");
      showToast(`已保存 ${names.length} 位指定好友`, "#2ed573");
    };
    $("btnSyncFriends").onclick = async () => {
      $("btnSyncFriends").disabled = true;
      $("syncFriendsLabel").textContent = "⏳ 读取中...";
      const res = await window.pywebview.api.refresh_friends();
      if (!res.ok) {
        $("btnSyncFriends").disabled = false;
        $("syncFriendsLabel").textContent = "🔄 刷新好友列表";
        showToast(res.error || "正在运行其他任务", "#ffb020");
      }
    };

    // Close modals on backdrop or X button
    document.querySelectorAll("[data-close-modal]").forEach((btn) => {
      btn.onclick = () => closeModal(btn.dataset.closeModal);
    });
    document.querySelectorAll(".modal-backdrop").forEach((bd) => {
      bd.onclick = (e) => {
        if (e.target === bd) closeModal(bd.id);
      };
    });

    // Presets, save, schedule, logs
    document.querySelectorAll("[data-preset]").forEach((btn) => {
      btn.onclick = async () => {
        const [mn, mx] = btn.dataset.preset.split(",");
        $("inputMinDelay").value = mn;
        $("inputMaxDelay").value = mx;
        await saveSettings(true);
        showToast(`发送间隔已设为 ${mn}~${mx} 秒`);
      };
    });

    $("chkLockSticker").onchange = () => saveSettings(true);
    $("chkWlSparkOnly").onchange = () => saveSettings(true);
    $("btnSaveSettings").onclick = () => saveSettings(false);

    $("btnEnableSched").onclick = async () => {
      if (!(await saveSettings(true))) return;
      const res = await window.pywebview.api.enable_schedule();
      if (res.state) applyState(res.state);
      showToast(res.message, res.ok ? "#2ed573" : "#ff5b7e");
    };
    $("btnRemoveSched").onclick = async () => {
      const res = await window.pywebview.api.remove_schedule();
      if (res.state) applyState(res.state);
      showToast(res.message, res.ok ? "#ffb020" : "#ff5b7e");
    };
    $("btnPreviewCountdown").onclick = async () => {
      if (!(await saveSettings(true))) return;
      await window.pywebview.api.preview_countdown();
    };

    $("btnClearLog").onclick = () => {
      $("logConsole").innerHTML = "";
    };
    $("btnResetToday").onclick = async () => {
      const res = await window.pywebview.api.reset_today();
      if (res.state) applyState(res.state);
      showToast(res.message, "#ffb020");
    };
    $("btnOpenData").onclick = () => window.pywebview.api.open_data_dir();

    window.addEventListener("resize", () => {
      positionSegThumb($("mainNav"), $("navThumb"));
      positionSegThumb($("scopeSegmented"), $("scopeThumb"));
    });
  }

  async function init() {
    bindGlassEffects();
    const bootstrap = await window.pywebview.api.get_bootstrap();
    if (bootstrap.mode === "countdown") {
      startCountdownMode(bootstrap);
      return;
    }
    bindMainEvents();
    applyState(bootstrap.state);
    requestAnimationFrame(() => positionSegThumb($("mainNav"), $("navThumb")));
    appendLog("✨ 欢迎使用抖音续火花助手 · 点击「立即续火花」随时触发，或在「设置与定时」里管理每日自动提醒。");

    if (bootstrap.autoStartSend) {
      setTimeout(() => triggerTask("auto_send"), 350);
    }
  }

  window.addEventListener("pywebviewready", init);
})();
