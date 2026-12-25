from __future__ import annotations

import hashlib
import io
import json
import random
import re
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Callable, Optional
import urllib.request

from PIL import Image
from playwright.sync_api import BrowserContext, Page, sync_playwright

from config import (
    AppConfig,
    DEFAULT_SYSTEM_EXCLUDES,
    LOGS_DIR,
    PROFILE_DIR,
    STICKER_CACHE_DIR,
    SentHistory,
    clear_friends_cache,
    clear_sticker_cache,
    create_run_log_path,
    load_sticker_catalog_meta,
    save_friends_cache,
)

DOUYIN_URL = "https://www.douyin.com/"

LogCallback = Callable[[str], None]
ProgressCallback = Callable[[dict[str, Any]], None]
AlertCallback = Callable[[str], None]


@dataclass
class RunResult:
    mode: str
    scanned: int = 0
    matched_spark: int = 0
    sent: int = 0
    skipped_already_sent: int = 0
    skipped_blacklist: int = 0
    skipped_no_spark: int = 0
    failed: int = 0
    stopped: bool = False
    error: str = ""
    sent_friends: list[str] = field(default_factory=list)
    matched_friends: list[dict[str, str]] = field(default_factory=list)
    log_file: str = ""


# JavaScript snippet injected into Douyin Web to locate the DM conversation list and inspect
# every visible row structurally (resilient to obfuscated CSS class name changes).
JS_SCAN_CONVERSATIONS = r"""
(opts) => {
  const customListSel = (opts && opts.conversation_list) || "";
  const customItemSel = (opts && opts.conversation_item) || "";
  const systemExcludes = new Set((opts && opts.system_excludes) || []);

  function isVisible(el) {
    if (!el) return false;
    const style = window.getComputedStyle(el);
    if (style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') < 0.05) {
      return false;
    }
    const r = el.getBoundingClientRect();
    return r.width > 1 && r.height > 1;
  }

  function isScrollableY(el) {
    const style = window.getComputedStyle(el);
    const oy = style.overflowY;
    return (oy === 'auto' || oy === 'scroll' || oy === 'overlay') && el.clientHeight >= 180;
  }

  function getImgSrc(el) {
    if (!el) return '';
    return el.currentSrc || el.getAttribute('src') || el.getAttribute('data-src') || '';
  }

  // Locate conversation list container
  let container = null;
  if (customListSel) {
    try { container = document.querySelector(customListSel); } catch (e) {}
  }

  // Find candidate conversation rows globally inside visible panels
  function looksLikeConversationRow(el) {
    if (!isVisible(el)) return false;
    const r = el.getBoundingClientRect();
    if (r.width < 170 || r.width > 560 || r.height < 44 || r.height > 125) return false;
    // Must contain an avatar image on the left side
    const imgs = Array.from(el.querySelectorAll('img')).filter(isVisible);
    const avatar = imgs.find(img => {
      const ir = img.getBoundingClientRect();
      return ir.width >= 28 && ir.width <= 72 && ir.height >= 28 && ir.height <= 72 &&
             (ir.left - r.left) < 80;
    });
    if (!avatar) return false;
    const txt = (el.innerText || '').trim();
    if (!txt || txt.length > 260) return false;
    return true;
  }

  let rows = [];
  if (customItemSel) {
    try {
      rows = Array.from(document.querySelectorAll(customItemSel)).filter(isVisible);
    } catch (e) {}
  }

  if (rows.length === 0) {
    // Find best scrollable container that holds the most conversation-like rows
    const allDivs = Array.from(document.querySelectorAll('div, ul, section'));
    let bestContainer = null;
    let bestScore = 0;
    let bestRows = [];

    for (const el of allDivs) {
      if (!isVisible(el) || !isScrollableY(el)) continue;
      const er = el.getBoundingClientRect();
      if (er.width < 180 || er.width > 580 || er.height < 200) continue;
      // Avoid picking the main video feed or chat message history pane (which has wide bubbles or input)
      if (el.querySelector('video') || el.querySelector('[contenteditable="true"]')) continue;

      // Check direct or shallow descendants that look like conversation rows
      const candidates = [];
      const stack = Array.from(el.children);
      let depthChecks = 0;
      while (stack.length > 0 && depthChecks < 250) {
        depthChecks++;
        const node = stack.shift();
        if (!isVisible(node)) continue;
        if (looksLikeConversationRow(node)) {
          candidates.push(node);
        } else if (node.children && node.children.length > 0) {
          const nr = node.getBoundingClientRect();
          if (nr.height > 120) {
            stack.push(...Array.from(node.children));
          }
        }
      }
      if (candidates.length >= 1) {
        // Prefer containers inside an IM/chat dialog or near text "私信"/"消息"
        let bonus = 0;
        let p = el.parentElement;
        for (let i = 0; i < 6 && p; i++) {
          const pt = (p.innerText || '').slice(0, 120);
          if (pt.includes('私信') || pt.includes('会话') || pt.includes('消息')) bonus += 5;
          if (p.querySelector('[contenteditable="true"]') || (p.innerText || '').includes('发送消息')) bonus += 8;
          p = p.parentElement;
        }
        const score = candidates.length * 2 + bonus;
        if (score > bestScore) {
          bestScore = score;
          bestContainer = el;
          bestRows = candidates;
        }
      }
    }
    if (!container) container = bestContainer;
    rows = bestRows;
  } else if (!container && rows.length > 0) {
    let p = rows[0].parentElement;
    while (p && p !== document.body) {
      if (isScrollableY(p)) { container = p; break; }
      p = p.parentElement;
    }
  }

  // Deduplicate nested rows (keep the outermost matching row per vertical position)
  const cleanRows = [];
  for (const row of rows) {
    if (cleanRows.some(other => other.contains(row) || row.contains(other))) continue;
    cleanRows.push(row);
  }
  cleanRows.sort((a, b) => a.getBoundingClientRect().top - b.getBoundingClientRect().top);

  const SPARK_KW = /spark|huohua|fire|flame|streak|consecutive|keep.?alive|continu|火花|续火花|重燃/i;
  const IGNORE_ICON_KW = /mute|disturb|silent|bell|pin|top|verify|auth|official|blue_v|yellow_v|group|avatar/i;
  const TIME_RE = /^(\d{1,2}:\d{2}|昨天|前天|刚刚|星期[一二三四五六日天]|周[一二三四五六日天]|\d{1,2}[-/月]\d{1,2}日?|\d{4}[-/]\d{1,2}[-/]\d{1,2})$/;

  // Tag container and rows with temporary data attributes so Python can click/scroll reliably
  document.querySelectorAll('[data-dsk-list]').forEach(e => e.removeAttribute('data-dsk-list'));
  document.querySelectorAll('[data-dsk-row]').forEach(e => e.removeAttribute('data-dsk-row'));

  if (container) {
    container.setAttribute('data-dsk-list', '1');
  }

  const items = [];
  cleanRows.forEach((row, idx) => {
    row.setAttribute('data-dsk-row', String(idx));
    const rr = row.getBoundingClientRect();

    const imgs = Array.from(row.querySelectorAll('img')).filter(isVisible);
    const avatar = imgs.find(img => {
      const ir = img.getBoundingClientRect();
      return ir.width >= 28 && ir.width <= 72 && ir.height >= 28 && ir.height <= 72 &&
             (ir.left - rr.left) < 80;
    });
    const avatarRect = avatar ? avatar.getBoundingClientRect() : { left: rr.left, right: rr.left + 48, top: rr.top, bottom: rr.bottom };
    const avatarSrc = getImgSrc(avatar);

    // Find leaf text nodes in the upper half of the row, to the right of avatar
    const walker = document.createTreeWalker(row, NodeFilter.SHOW_TEXT, null);
    const textInfos = [];
    let tnode;
    while ((tnode = walker.nextNode())) {
      const val = (tnode.nodeValue || '').trim();
      if (!val) continue;
      const parentEl = tnode.parentElement;
      if (!parentEl || !isVisible(parentEl)) continue;
      const range = document.createRange();
      range.selectNodeContents(tnode);
      const tr = range.getBoundingClientRect();
      if (tr.width < 1 || tr.height < 1) continue;
      textInfos.push({
        text: val,
        rect: tr,
        el: parentEl,
        centerY: (tr.top + tr.bottom) / 2,
      });
    }

    // Sort top-to-bottom, then left-to-right
    textInfos.sort((a, b) => {
      if (Math.abs(a.centerY - b.centerY) > 10) return a.centerY - b.centerY;
      return a.rect.left - b.rect.left;
    });

    // Primary nickname is the first text to the right of the avatar that isn't a timestamp or pure unread count
    const rightTexts = textInfos.filter(t => t.rect.left >= avatarRect.right - 6);
    const nameInfo = rightTexts.find(t => !TIME_RE.test(t.text) && !/^\d+\+?$/.test(t.text)) || rightTexts[0];
    const name = nameInfo ? nameInfo.text : ((row.innerText || '').split('\n')[0] || '').trim();

    const isSystem = systemExcludes.has(name) ||
      /^(互动消息|系统通知|陌生人消息|抖音小助手|官方|客服)/.test(name);

    let hasSpark = false;
    const sparkReasons = [];

    if (!isSystem && nameInfo) {
      const nameRect = nameInfo.rect;
      const nameMidY = nameInfo.centerY;

      // 1) Explicit spark keyword anywhere in row attributes/classes/image URLs
      const allEls = Array.from(row.querySelectorAll('*'));
      for (const el of allEls) {
        if (!isVisible(el)) continue;
        if (el === avatar) continue;
        const attrs = [
          el.className && typeof el.className === 'string' ? el.className : '',
          el.getAttribute('alt') || '',
          el.getAttribute('title') || '',
          el.getAttribute('aria-label') || '',
          el.getAttribute('data-e2e') || '',
          el.tagName === 'IMG' ? getImgSrc(el) : '',
        ].join(' ');
        if (SPARK_KW.test(attrs)) {
          hasSpark = true;
          sparkReasons.push(`attr_match:${el.tagName}`);
          break;
        }
      }

      // 2) Structural check: icon (img / svg / canvas / css-bg) sitting next to the nickname on the SAME top row
      if (!hasSpark) {
        const iconCandidates = Array.from(row.querySelectorAll('img, svg, canvas, i, span'));
        for (const el of iconCandidates) {
          if (el === avatar || !isVisible(el)) continue;
          const tag = el.tagName.toUpperCase();
          const er = el.getBoundingClientRect();

          // Ignore elements that overlap the avatar (e.g. avatar badge / online dot)
          const overlapsAvatar = !(er.right < avatarRect.left + 4 || er.left > avatarRect.right + 4 ||
                                   er.bottom < avatarRect.top + 4 || er.top > avatarRect.bottom + 4);
          if (overlapsAvatar) continue;

          // Must be small icon-sized
          if (er.width < 8 || er.width > 42 || er.height < 8 || er.height > 36) continue;

          // Must be aligned with the nickname row vertically
          const elMidY = (er.top + er.bottom) / 2;
          if (Math.abs(elMidY - nameMidY) > 14) continue;

          // Must be to the right of nickname start (right next to nickname, not far-right edge mute icon)
          const gapFromNameEnd = er.left - nameRect.right;
          if (er.left < nameRect.left || gapFromNameEnd > 95) continue;

          // Skip known non-spark icons
          const meta = [
            typeof el.className === 'string' ? el.className : (el.getAttribute('class') || ''),
            el.getAttribute('alt') || '',
            el.getAttribute('title') || '',
            el.getAttribute('aria-label') || '',
            tag === 'IMG' ? getImgSrc(el) : '',
          ].join(' ');
          if (IGNORE_ICON_KW.test(meta)) continue;

          if (tag === 'IMG' || tag === 'SVG' || tag === 'CANVAS') {
            hasSpark = true;
            sparkReasons.push(`inline_${tag.toLowerCase()}_${Math.round(er.width)}x${Math.round(er.height)}`);
            break;
          } else {
            const bg = window.getComputedStyle(el).backgroundImage || '';
            if (bg && bg !== 'none' && bg.includes('url(')) {
              hasSpark = true;
              sparkReasons.push(`inline_bg_${Math.round(er.width)}x${Math.round(er.height)}`);
              break;
            }
          }
        }
      }

      // 3) Text check on the same top row right beside nickname (e.g. "重燃", "续火花", "火花")
      if (!hasSpark) {
        const sameRowTexts = rightTexts.filter(t =>
          t !== nameInfo &&
          Math.abs(t.centerY - nameMidY) <= 12 &&
          t.rect.left >= nameRect.right - 2 &&
          !TIME_RE.test(t.text)
        );
        for (const st of sameRowTexts) {
          if (/火花|重燃|续火|🔥/.test(st.text)) {
            hasSpark = true;
            sparkReasons.push(`inline_text:${st.text}`);
            break;
          }
        }
      }
    }

    // Build stable dedup key
    const avatarKey = avatarSrc ? avatarSrc.split('?')[0].slice(-48) : '';
    const key = `${name}::${avatarKey}`;

    items.push({
      rowIndex: idx,
      key,
      name,
      isSystem,
      hasSpark,
      sparkReason: sparkReasons.join(', '),
      top: Math.round(rr.top),
      bottom: Math.round(rr.bottom),
      rawText: (row.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 80),
    });
  });

  const containerInfo = container ? {
    scrollTop: container.scrollTop,
    scrollHeight: container.scrollHeight,
    clientHeight: container.clientHeight,
    found: true,
  } : { found: false, scrollTop: 0, scrollHeight: 0, clientHeight: 0 };

  return { containerInfo, items };
}
"""


# JavaScript to open the emoji picker, switch to Favorites (❤️) tab, and list stickers in visual order.
JS_FIND_EMOJI_BUTTON = r"""
(customSel) => {
  function isVisible(el) {
    if (!el) return false;
    const s = window.getComputedStyle(el);
    if (s.display === 'none' || s.visibility === 'hidden' || parseFloat(s.opacity || '1') < 0.05) return false;
    const r = el.getBoundingClientRect();
    return r.width > 4 && r.height > 4;
  }

  document.querySelectorAll('[data-dsk-emoji-btn]').forEach(e => e.removeAttribute('data-dsk-emoji-btn'));

  if (customSel) {
    try {
      const el = document.querySelector(customSel);
      if (isVisible(el)) {
        el.setAttribute('data-dsk-emoji-btn', '1');
        return { found: true, method: 'custom' };
      }
    } catch (e) {}
  }

  // Locate the chat input bar (contains "发送消息" placeholder or contenteditable)
  let inputEl = document.querySelector('[placeholder*="发送消息"], [data-placeholder*="发送消息"]');
  if (!isVisible(inputEl)) {
    const editables = Array.from(document.querySelectorAll('[contenteditable="true"], textarea, input[type="text"]')).filter(isVisible);
    // Pick the lowest visible editable near the bottom of the IM panel
    editables.sort((a, b) => b.getBoundingClientRect().bottom - a.getBoundingClientRect().bottom);
    inputEl = editables[0] || null;
  }

  if (!inputEl) return { found: false, reason: 'no_input_bar' };

  const ir = inputEl.getBoundingClientRect();

  // Walk up to find the input toolbar container (height ~36-160px)
  let bar = inputEl.parentElement;
  for (let i = 0; i < 6 && bar; i++) {
    const br = bar.getBoundingClientRect();
    const svgs = Array.from(bar.querySelectorAll('svg, img, button, [role="button"]')).filter(isVisible);
    if (br.height >= 34 && br.height <= 180 && svgs.length >= 2) {
      break;
    }
    bar = bar.parentElement;
  }
  if (!bar) bar = inputEl.parentElement;

  // 1) Try explicit aria-label / title / data-e2e matching 表情
  const labeled = Array.from(bar.querySelectorAll('*')).find(el => {
    if (!isVisible(el)) return false;
    const meta = [
      el.getAttribute('aria-label') || '',
      el.getAttribute('title') || '',
      el.getAttribute('data-e2e') || '',
      typeof el.className === 'string' ? el.className : '',
    ].join(' ');
    return /表情|emoji|sticker/i.test(meta) && el.getBoundingClientRect().width <= 64;
  });
  if (labeled) {
    labeled.setAttribute('data-dsk-emoji-btn', '1');
    return { found: true, method: 'labeled' };
  }

  // 2) Structural match matching screenshot 1:
  // Inside the input bar, to the right of the text area, icons are: [Folder] [Smiley] [Send]
  const barRect = bar.getBoundingClientRect();
  const iconNodes = Array.from(bar.querySelectorAll('svg, img')).filter(el => {
    if (!isVisible(el)) return false;
    const r = el.getBoundingClientRect();
    return r.width >= 14 && r.width <= 44 && r.height >= 14 && r.height <= 44 &&
           r.left >= barRect.left + barRect.width * 0.45;
  });

  // Sort left to right, deduplicate close icons
  iconNodes.sort((a, b) => a.getBoundingClientRect().left - b.getBoundingClientRect().left);
  const icons = [];
  for (const node of iconNodes) {
    const nr = node.getBoundingClientRect();
    if (icons.length === 0 || Math.abs(nr.left - icons[icons.length - 1].getBoundingClientRect().left) > 10) {
      icons.push(node);
    }
  }

  if (icons.length >= 3) {
    // Second-to-last icon is the Smiley button (between Folder and Send arrow)
    const target = icons[icons.length - 2];
    const clickable = target.closest('button, [role="button"], span, div') || target;
    clickable.setAttribute('data-dsk-emoji-btn', '1');
    return { found: true, method: 'positional_3plus', count: icons.length };
  } else if (icons.length === 2) {
    // [Smiley] [Send]
    const target = icons[0];
    const clickable = target.closest('button, [role="button"], span, div') || target;
    clickable.setAttribute('data-dsk-emoji-btn', '1');
    return { found: true, method: 'positional_2', count: icons.length };
  }

  return { found: false, reason: 'no_emoji_icon_found', iconCount: icons.length, inputBottom: ir.bottom };
}
"""


JS_FIND_FAVORITE_TAB = r"""
(customSel) => {
  function isVisible(el) {
    if (!el) return false;
    const s = window.getComputedStyle(el);
    if (s.display === 'none' || s.visibility === 'hidden' || parseFloat(s.opacity || '1') < 0.05) return false;
    const r = el.getBoundingClientRect();
    return r.width > 4 && r.height > 4;
  }

  document.querySelectorAll('[data-dsk-fav-tab]').forEach(e => e.removeAttribute('data-dsk-fav-tab'));
  document.querySelectorAll('[data-dsk-emoji-popup]').forEach(e => e.removeAttribute('data-dsk-emoji-popup'));

  // Helper: find the outer emoji popup container (height >= 160px) enclosing a given tabList element
  function findOuterPopup(anchorEl) {
    let p = anchorEl ? anchorEl.parentElement : null;
    let best = null;
    while (p && p !== document.body) {
      const r = p.getBoundingClientRect();
      if (r.width >= 220 && r.width <= 560 && r.height >= 160 && r.height <= 520) {
        best = p;
        if (p.classList && p.classList.contains('semi-modal')) break;
      }
      if (r.height > 560) break;
      p = p.parentElement;
    }
    return best;
  }

  if (customSel) {
    try {
      const el = document.querySelector(customSel);
      if (isVisible(el)) {
        el.setAttribute('data-dsk-fav-tab', '1');
        const pop = findOuterPopup(el);
        if (pop) pop.setAttribute('data-dsk-emoji-popup', '1');
        const r = el.getBoundingClientRect();
        return { found: true, method: 'custom', x: r.left + r.width / 2, y: r.top + r.height / 2 };
      }
    } catch (e) {}
  }

  // 1) Primary exact match for Douyin Web IM emoji tab bar:
  //    container [class*="EmojisModalTabtabList"] -> children [class*="EmojisModalTabsubTab"]
  //    Tabs order: [0: DoubleSmiley, 1: Smiley, 2: Heart(❤️ Favorites), 3: GIF]
  const tabLists = Array.from(document.querySelectorAll('[class*="EmojisModalTabtabList"]')).filter(isVisible);
  for (const tl of tabLists) {
    const subTabs = Array.from(tl.querySelectorAll('[class*="EmojisModalTabsubTab"]')).filter(isVisible);
    if (subTabs.length >= 3) {
      subTabs.sort((a, b) => a.getBoundingClientRect().left - b.getBoundingClientRect().left);
      const heart = subTabs[2];
      heart.setAttribute('data-dsk-fav-tab', '1');
      const pop = findOuterPopup(tl);
      if (pop) pop.setAttribute('data-dsk-emoji-popup', '1');
      const r = heart.getBoundingClientRect();
      return {
        found: true,
        method: 'douyin_tab_list',
        tabCount: subTabs.length,
        x: r.left + r.width / 2,
        y: r.top + r.height / 2,
      };
    }
  }

  // 2) Fallback: locate visible .semi-modal emoji popup above the emoji button and pick ONLY bottom SVG tabs (never <img> stickers!)
  const emojiBtn = document.querySelector('[data-dsk-emoji-btn]');
  const btnRect = emojiBtn ? emojiBtn.getBoundingClientRect() : null;
  const candidates = Array.from(document.querySelectorAll('.semi-modal, [role="dialog"], div')).filter(el => {
    if (!isVisible(el)) return false;
    const r = el.getBoundingClientRect();
    if (r.width < 220 || r.width > 540 || r.height < 160 || r.height > 480) return false;
    if (btnRect && (r.bottom > btnRect.bottom + 20 || r.bottom < btnRect.top - 120)) return false;
    return el.querySelectorAll('svg').length >= 3;
  });

  if (candidates.length === 0) return { found: false, reason: 'popup_not_found' };
  candidates.sort((a, b) => {
    const am = a.classList && a.classList.contains('semi-modal') ? 1 : 0;
    const bm = b.classList && b.classList.contains('semi-modal') ? 1 : 0;
    if (am !== bm) return bm - am;
    return a.getBoundingClientRect().height - b.getBoundingClientRect().height;
  });
  const popup = candidates[0];
  popup.setAttribute('data-dsk-emoji-popup', '1');
  const pr = popup.getBoundingClientRect();

  // Strictly match ONLY <svg> elements in the bottom 48px tab strip (never <img> sticker icons!)
  const svgTabs = Array.from(popup.querySelectorAll('svg')).filter(el => {
    if (!isVisible(el)) return false;
    const r = el.getBoundingClientRect();
    return r.top >= pr.bottom - 48 && r.height >= 16 && r.height <= 42 && r.width >= 16 && r.width <= 42;
  });
  svgTabs.sort((a, b) => a.getBoundingClientRect().left - b.getBoundingClientRect().left);

  if (svgTabs.length >= 3) {
    const targetSvg = svgTabs[2];
    const clickable = targetSvg.parentElement || targetSvg;
    clickable.setAttribute('data-dsk-fav-tab', '1');
    const r = clickable.getBoundingClientRect();
    return {
      found: true,
      method: 'fallback_svg_tabs',
      tabCount: svgTabs.length,
      x: r.left + r.width / 2,
      y: r.top + r.height / 2,
    };
  }

  return { found: false, reason: 'tabs_not_found', tabCount: svgTabs.length };
}
"""


JS_FIND_FAVORITE_STICKERS = r"""
(opts) => {
  const customSel = (opts && opts.sticker_item) || "";
  const urlKeyword = (opts && opts.url_keyword) || "";

  function isVisible(el) {
    if (!el) return false;
    const s = window.getComputedStyle(el);
    if (s.display === 'none' || s.visibility === 'hidden' || parseFloat(s.opacity || '1') < 0.05) return false;
    const r = el.getBoundingClientRect();
    return r.width > 4 && r.height > 4;
  }

  document.querySelectorAll('[data-dsk-sticker]').forEach(e => e.removeAttribute('data-dsk-sticker'));

  // Re-locate the true outer popup enclosing the visible tab list (height >= 160px)
  let popup = document.querySelector('[data-dsk-emoji-popup]');
  const tabList = Array.from(document.querySelectorAll('[class*="EmojisModalTabtabList"]')).find(isVisible) || null;
  if ((!popup || popup.getBoundingClientRect().height < 140) && tabList) {
    let p = tabList.parentElement;
    while (p && p !== document.body) {
      const r = p.getBoundingClientRect();
      if (r.width >= 220 && r.width <= 560 && r.height >= 160 && r.height <= 520) {
        popup = p;
        if (p.classList && p.classList.contains('semi-modal')) break;
      }
      if (r.height > 560) break;
      p = p.parentElement;
    }
  }

  if (!popup) return { count: 0, stickers: [], reason: 'no_popup' };

  const pr = popup.getBoundingClientRect();
  const tabTop = tabList ? tabList.getBoundingClientRect().top : (pr.bottom - 44);

  let imgs = [];
  if (customSel) {
    try { imgs = Array.from(popup.querySelectorAll(customSel)).filter(isVisible); } catch (e) {}
  }

  if (imgs.length === 0) {
    imgs = Array.from(popup.querySelectorAll('img')).filter(img => {
      if (!isVisible(img)) return false;
      const src = img.currentSrc || img.getAttribute('src') || '';
      // Never pick user avatars
      if (src.includes('aweme-avatar')) return false;
      const r = img.getBoundingClientRect();
      // Strictly inside the sticker grid area (above the bottom tab bar and inside popup bounds)
      if (r.bottom > tabTop + 4 || r.top < pr.top - 4) return false;
      return r.width >= 20 && r.width <= 140 && r.height >= 20 && r.height <= 140;
    });
  }

  // Sort in visual reading order: top-to-bottom (row tolerance 22px), then left-to-right
  imgs.sort((a, b) => {
    const ra = a.getBoundingClientRect();
    const rb = b.getBoundingClientRect();
    if (Math.abs(ra.top - rb.top) > 22) return ra.top - rb.top;
    return ra.left - rb.left;
  });

  const results = [];
  imgs.forEach((img, idx) => {
    img.setAttribute('data-dsk-sticker', String(idx));
    const src = img.currentSrc || img.getAttribute('src') || '';
    const r = img.getBoundingClientRect();
    results.push({
      index: idx,
      src,
      alt: img.getAttribute('alt') || '',
      width: Math.round(r.width),
      height: Math.round(r.height),
      x: Math.round(r.left + r.width / 2),
      y: Math.round(r.top + r.height / 2),
      matchesKeyword: Boolean(urlKeyword && src.includes(urlKeyword)),
    });
  });

  return { count: results.length, stickers: results };
}
"""


class DouyinSparkBot:
    def __init__(
        self,
        config: AppConfig,
        on_log: Optional[LogCallback] = None,
        on_progress: Optional[ProgressCallback] = None,
        on_alert: Optional[AlertCallback] = None,
        stop_event: Optional[threading.Event] = None,
    ) -> None:
        self.config = config
        self.on_log = on_log or (lambda msg: print(msg))
        self.on_progress = on_progress or (lambda data: None)
        self.on_alert = on_alert or (lambda msg: None)
        self.stop_event = stop_event or threading.Event()
        self.history = SentHistory()
        self._log_file: Optional[Path] = None

    def _log(self, msg: str) -> None:
        ts = time.strftime("%H:%M:%S")
        line = f"[{ts}] {msg}"
        try:
            self.on_log(line)
        except Exception:
            pass
        if self._log_file:
            try:
                with self._log_file.open("a", encoding="utf-8") as f:
                    f.write(line + "\n")
            except Exception:
                pass

    def _is_stopped(self) -> bool:
        return self.stop_event.is_set()

    def _sleep_interruptible(self, seconds: float) -> bool:
        """Sleep up to `seconds`, returning True if interrupted by stop_event."""
        end = time.time() + seconds
        while time.time() < end:
            if self._is_stopped():
                return True
            time.sleep(min(0.2, max(0.02, end - time.time())))
        return False

    def _launch_context(self, p) -> BrowserContext:
        PROFILE_DIR.mkdir(parents=True, exist_ok=True)
        launch_args = [
            "--disable-blink-features=AutomationControlled",
            "--no-first-run",
            "--no-default-browser-check",
        ]
        last_err: Exception | None = None
        for channel in ("msedge", "chrome"):
            try:
                return p.chromium.launch_persistent_context(
                    user_data_dir=str(PROFILE_DIR),
                    channel=channel,
                    headless=False,
                    viewport={"width": 1366, "height": 860},
                    args=launch_args,
                )
            except Exception as exc:
                last_err = exc
                # If Edge is installed but profile is locked, don't mask with Chrome fallback
                if "ProcessSingleton" in str(exc) or "user data directory" in str(exc).lower():
                    break
        raise RuntimeError(
            f"启动浏览器失败（请确认电脑已安装 Edge 或 Chrome，且没有另一个续火花窗口未关闭）：{last_err}"
        ) from last_err

    def _detect_account_id(self, page: Page) -> str:
        """Identify the currently logged-in Douyin account so stickers & settings follow the account."""
        try:
            raw = page.evaluate(
                """() => {
                  // 1) Look for user profile link in top-right header
                  const links = Array.from(document.querySelectorAll('a[href*="/user/"]'));
                  for (const a of links) {
                    const r = a.getBoundingClientRect();
                    if (r.top < 110 && r.left > window.innerWidth * 0.65 && r.width > 12) {
                      const href = a.getAttribute('href') || '';
                      if (href && !href.includes('/user/self')) return 'user:' + href.split('?')[0];
                    }
                  }
                  // 2) Top-right logged-in user avatar image path (excluding query signature)
                  const imgs = Array.from(document.querySelectorAll('img')).filter(img => {
                    const r = img.getBoundingClientRect();
                    return r.top < 100 && r.left > window.innerWidth * 0.75 && r.width >= 20 && r.width <= 56;
                  });
                  imgs.sort((a, b) => b.getBoundingClientRect().right - a.getBoundingClientRect().right);
                  if (imgs.length > 0) {
                    const src = (imgs[0].currentSrc || imgs[0].getAttribute('src') || '').split('?')[0];
                    if (src) return 'avatar:' + src.slice(-80);
                  }
                  return '';
                }"""
            )
            if raw:
                return hashlib.sha1(str(raw).encode("utf-8")).hexdigest()[:16]
        except Exception:
            pass
        return ""

    def _handle_account_switch(self, current_acc: str) -> bool:
        """
        Check if the logged-in Douyin account changed compared to saved config/cache.
        Returns True if the account switched (and old account's cache/lock were cleared).
        """
        if not current_acc:
            return False
        cached_acc, _ = load_sticker_catalog_meta()
        prev_acc = self.config.account_id or cached_acc
        if prev_acc and prev_acc != current_acc:
            self._log("🔄 检测到已切换抖音账号，正在清除旧账号的表情/好友缓存并同步当前账号...")
            clear_sticker_cache()
            clear_friends_cache()
            self.config.account_id = current_acc
            self.config.sticker_url_keyword = ""
            self.config.lock_sticker_by_id = False
            self.config.save()
            return True
        if self.config.account_id != current_acc:
            self.config.account_id = current_acc
            self.config.save()
        return False

    def _check_login_or_captcha(self, page: Page) -> tuple[bool, str]:
        """Return (needs_manual_action, reason). Strictly checks VISIBLE blocking overlays only."""
        try:
            state = page.evaluate(
                r"""() => {
                  function isReallyVisible(el) {
                    if (!el) return false;
                    const s = window.getComputedStyle(el);
                    if (s.display === 'none' || s.visibility === 'hidden' || parseFloat(s.opacity || '1') < 0.1) {
                      return false;
                    }
                    const r = el.getBoundingClientRect();
                    return r.width >= 80 && r.height >= 80 &&
                           r.bottom > 0 && r.right > 0 &&
                           r.top < window.innerHeight && r.left < window.innerWidth;
                  }

                  // 1) Check for an actually VISIBLE captcha / verification overlay or iframe
                  const captchaEls = Array.from(document.querySelectorAll(
                    'iframe[src*="captcha"], iframe[src*="verify"], #captcha_container, [class*="captcha-verify"], [id*="secsdk"]'
                  ));
                  for (const el of captchaEls) {
                    if (isReallyVisible(el)) {
                      // Make sure container itself actually has visible content or is an iframe
                      if (el.tagName === 'IFRAME' || (el.innerText || '').trim().length > 0 || el.querySelector('iframe, canvas, img')) {
                        return { need: true, reason: 'captcha' };
                      }
                    }
                  }

                  // Check visible modal dialogs specifically asking to drag slider / verify
                  const modals = Array.from(document.querySelectorAll('[role="dialog"], [class*="modal"], [class*="verify"], [class*="captcha"]'));
                  for (const m of modals) {
                    if (!isReallyVisible(m)) continue;
                    const t = (m.innerText || '').trim();
                    if (t.length < 400 && /请完成下列验证|拖动滑块|安全验证|旋转图片|点击图中/.test(t)) {
                      return { need: true, reason: 'captcha' };
                    }
                  }

                  // 2) Check positive logged-in indicator in top header: 通知 / 消息 / 私信 / 投稿 without red 登录 button
                  const topEls = Array.from(document.querySelectorAll('header *, nav *, div, span, a, button'));
                  let hasLoginBtn = false;
                  let hasMsgOrNotice = false;
                  for (const el of topEls) {
                    const r = el.getBoundingClientRect();
                    if (r.width < 12 || r.height < 12 || r.top > 110 || r.left < window.innerWidth * 0.45) continue;
                    const s = window.getComputedStyle(el);
                    if (s.display === 'none' || s.visibility === 'hidden') continue;
                    const t = (el.innerText || '').trim();
                    if (t === '登录' || t === '登录/注册') {
                      hasLoginBtn = true;
                    }
                    if (/^(?:\d+\+?\s*)?(消息|私信|通知|投稿)(?:\s*\d+\+?)?$/.test(t)) {
                      hasMsgOrNotice = true;
                    }
                  }

                  // Check if a visible QR login modal is open
                  let hasVisibleLoginModal = false;
                  for (const m of modals) {
                    if (!isReallyVisible(m)) continue;
                    const t = (m.innerText || '').trim();
                    if (t.length < 500 && /扫码登录|验证码登录|登录后即可/.test(t)) {
                      hasVisibleLoginModal = true;
                      break;
                    }
                  }

                  if (hasLoginBtn || hasVisibleLoginModal) {
                    return { need: true, reason: 'login' };
                  }
                  if (hasMsgOrNotice) {
                    return { need: false, reason: 'logged_in' };
                  }
                  return { need: false, reason: 'ok' };
                }"""
            )
            return bool(state.get("need")), str(state.get("reason", ""))
        except Exception:
            return False, "unknown"

    def _wait_for_ready_session(self, page: Page, max_wait_sec: int = 180) -> bool:
        """Ensure user is logged in and no captcha is blocking. Never attempts to bypass captcha."""
        need, reason = self._check_login_or_captcha(page)
        if not need:
            return True

        if reason == "captcha":
            msg = "检测到抖音安全验证/人机校验，请在 Edge 窗口中手动完成验证（脚本不会自动绕过验证码）..."
        else:
            msg = "检测到抖音尚未登录，请在打开的 Edge 窗口中扫码登录，登录成功后将自动继续..."

        self._log(f"⚠️ {msg}")
        self.on_alert(msg)

        deadline = time.time() + max_wait_sec
        while time.time() < deadline:
            if self._is_stopped():
                return False
            time.sleep(2.0)
            need, _ = self._check_login_or_captcha(page)
            if not need:
                self._log("✅ 检测到登录/验证已完成，继续执行...")
                time.sleep(1.5)
                return True
        self._log("❌ 等待登录/验证超时。")
        return False

    def _open_dm_panel(self, page: Page) -> bool:
        """Open the 私信 (Direct Messages) panel on Douyin Web."""
        # Check if already visible
        scan = self._scan_visible_rows(page)
        if scan["containerInfo"].get("found") and len(scan["items"]) > 0:
            self._log("私信列表已处于打开状态。")
            return True

        custom_dm = self.config.selectors.get("dm_entry", "").strip()
        clicked = False

        if custom_dm:
            try:
                loc = page.locator(custom_dm).first
                if loc.is_visible(timeout=2000):
                    loc.click()
                    clicked = True
            except Exception:
                pass

        if not clicked:
            # Find the "消息" or "私信" button in top-right navigation bar via JS
            found_info = page.evaluate(
                r"""() => {
                  document.querySelectorAll('[data-dsk-dm-entry]').forEach(e => e.removeAttribute('data-dsk-dm-entry'));
                  const all = Array.from(document.querySelectorAll('div, span, a, button, li'));
                  const candidates = [];
                  for (const el of all) {
                    const s = window.getComputedStyle(el);
                    if (s.display === 'none' || s.visibility === 'hidden') continue;
                    const r = el.getBoundingClientRect();
                    if (r.width < 16 || r.width > 120 || r.height < 16 || r.height > 80) continue;
                    if (r.top > 120 || r.left < window.innerWidth * 0.5) continue;

                    const t = (el.innerText || '').replace(/\s+/g, ' ').trim();
                    const aria = (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || '');
                    const isExact = /^(?:\d+\+?\s*)?(私信|消息)(?:\s*\d+\+?)?$/.test(t) || /私信|消息/.test(aria);
                    if (!isExact) continue;

                    // Prefer compact clickable header items (smaller area = more specific)
                    const priority = (t.includes('私信') ? 100 : 80) - (r.width * r.height) * 0.001;
                    candidates.push({ el, text: t, priority, x: r.left + r.width / 2, y: r.top + r.height / 2 });
                  }
                  if (candidates.length === 0) return { found: false };
                  candidates.sort((a, b) => b.priority - a.priority);
                  const best = candidates[0];
                  best.el.setAttribute('data-dsk-dm-entry', '1');
                  return { found: true, text: best.text, x: best.x, y: best.y };
                }"""
            )
            if found_info.get("found"):
                try:
                    x, y = float(found_info["x"]), float(found_info["y"])
                    page.mouse.click(x, y)
                    clicked = True
                    self._log(f"已点击顶部「{found_info.get('text')}」入口，正在等待会话列表加载...")
                except Exception as exc:
                    self._log(f"打开消息入口异常: {exc}")

        if not clicked:
            self._log("⚠️ 未能自动定位顶部「消息/私信」按钮，请在 Edge 窗口中手动点击右上角「消息」...")
            self.on_alert("未自动找到「消息/私信」入口，请在 Edge 窗口中手动点开右上角「消息」面板（等待 30 秒）")

        # Wait up to 12s (or 30s if manual) for conversation list to appear (fast 0.25s polling)
        wait_sec = 12 if clicked else 30
        deadline = time.time() + wait_sec
        retried_click = False
        while time.time() < deadline:
            if self._is_stopped():
                return False
            scan = self._scan_visible_rows(page)
            if scan["containerInfo"].get("found") and len(scan["items"]) > 0:
                # Smart-wait up to 1.2s for spark badges to hydrate (exits early as soon as any spark appears)
                hydrate_deadline = time.time() + 1.2
                while time.time() < hydrate_deadline:
                    if any(item.get("hasSpark") for item in scan["items"]):
                        # Give a tiny 0.25s buffer so sibling rows finish hydrating together
                        time.sleep(0.25)
                        scan = self._scan_visible_rows(page)
                        break
                    time.sleep(0.2)
                    scan = self._scan_visible_rows(page)
                self._log(f"✅ 私信会话列表已加载（当前可见 {len(scan['items'])} 条会话）。")
                return True
            if clicked and not retried_click and (deadline - time.time()) < (wait_sec - 2.8):
                retried_click = True
                try:
                    if found_info.get("found"):
                        page.mouse.click(float(found_info["x"]), float(found_info["y"]))
                except Exception:
                    pass
            time.sleep(0.25)

        return False

    def _wait_chat_ready(self, page: Page, timeout: float = 3.5) -> bool:
        """Wait quickly until the stacked chat layer and message input bar are ready."""
        deadline = time.time() + timeout
        while time.time() < deadline:
            ready = page.evaluate(
                """() => {
                  const layer = document.querySelector('[data-stack-layer="chat"]');
                  if (!layer) return false;
                  return Boolean(layer.querySelector('[contenteditable="true"], [placeholder*="发送消息"], [data-placeholder*="发送消息"]'));
                }"""
            )
            if ready:
                time.sleep(0.12)
                return True
            time.sleep(0.08)
        return False

    def _close_chat_layer(self, page: Page) -> bool:
        """Close the stacked chat drawer ([data-stack-layer="chat"]) to return to the DM conversation list."""
        for _ in range(3):
            has_chat = page.evaluate(
                """() => Boolean(document.querySelector('[data-stack-layer="chat"]'))"""
            )
            if not has_chat:
                return True

            clicked_back = False
            try:
                back_loc = page.locator(
                    '[data-stack-layer="chat"] [class*="backBtn"], [data-stack-layer="chat"] [class*="leftArea"]'
                ).first
                if back_loc.is_visible(timeout=800):
                    back_loc.click(timeout=2000)
                    clicked_back = True
            except Exception:
                pass

            if not clicked_back:
                pos = page.evaluate(
                    """() => {
                      const layer = document.querySelector('[data-stack-layer="chat"]');
                      if (!layer) return null;
                      const r = layer.getBoundingClientRect();
                      return { x: r.left + 24, y: r.top + 24 };
                    }"""
                )
                if pos:
                    page.mouse.click(float(pos["x"]), float(pos["y"]))

            # Fast poll up to 1.6s for chat layer to animate away
            for _w in range(20):
                time.sleep(0.08)
                still_open = page.evaluate(
                    """() => Boolean(document.querySelector('[data-stack-layer="chat"]'))"""
                )
                if not still_open:
                    time.sleep(0.12)
                    return True

        return not page.evaluate(
            """() => Boolean(document.querySelector('[data-stack-layer="chat"]'))"""
        )

    def _scan_visible_rows(self, page: Page) -> dict[str, Any]:
        return page.evaluate(
            JS_SCAN_CONVERSATIONS,
            {
                "conversation_list": self.config.selectors.get("conversation_list", ""),
                "conversation_item": self.config.selectors.get("conversation_item", ""),
                "system_excludes": DEFAULT_SYSTEM_EXCLUDES,
            },
        )

    def _scroll_dm_list(self, page: Page, delta_ratio: float = 0.5) -> tuple[bool, float]:
        """Scroll the DM list down by `delta_ratio` of its visible height. Returns (moved, new_scroll_top)."""
        res = page.evaluate(
            """(ratio) => {
              const list = document.querySelector('[data-dsk-list="1"]');
              if (!list) return { moved: false, scrollTop: 0 };
              const before = list.scrollTop;
              const step = Math.max(120, Math.round(list.clientHeight * ratio));
              list.scrollTop = before + step;
              const after = list.scrollTop;
              return { moved: after > before + 2, scrollTop: after, maxScroll: list.scrollHeight - list.clientHeight };
            }""",
            delta_ratio,
        )
        return bool(res.get("moved")), float(res.get("scrollTop", 0))

    def _scroll_dm_list_top(self, page: Page) -> None:
        page.evaluate(
            """() => {
              const list = document.querySelector('[data-dsk-list="1"]');
              if (list) list.scrollTop = 0;
            }"""
        )

    def _matches_list(self, name: str, patterns: list[str]) -> bool:
        for pat in patterns:
            p = pat.strip()
            if p and (p == name or p in name):
                return True
        return False

    @staticmethod
    def _extract_sticker_id(url: str) -> str:
        """Extract the unique sticker filename/hash from the LAST path segment of the CDN URL."""
        if not url:
            return ""
        path_only = url.split("?")[0].rstrip("/")
        last_seg = path_only.rsplit("/", 1)[-1]
        sticker_id = last_seg.split("~", 1)[0].split(".", 1)[0]
        return sticker_id or last_seg[:48]

    def _open_favorites_panel(self, page: Page) -> tuple[bool, str]:
        """Open emoji picker and switch to the ❤️ Favorites tab with fast polling."""
        btn_res = page.evaluate(
            JS_FIND_EMOJI_BUTTON, self.config.selectors.get("emoji_button", "")
        )
        if not btn_res.get("found"):
            return False, f"未找到表情按钮 ({btn_res})"

        page.locator('[data-dsk-emoji-btn="1"]').first.click(timeout=3000)

        # Poll quickly (up to 2.5s) for emoji tab bar to appear
        tab_res: dict[str, Any] = {"found": False}
        deadline = time.time() + 2.5
        while time.time() < deadline:
            tab_res = page.evaluate(
                JS_FIND_FAVORITE_TAB, self.config.selectors.get("favorite_tab", "")
            )
            if tab_res.get("found"):
                break
            time.sleep(0.08)

        if not tab_res.get("found"):
            return False, f"未找到收藏表情(❤️)标签页 ({tab_res})"

        if "x" in tab_res and "y" in tab_res:
            page.mouse.click(float(tab_res["x"]), float(tab_res["y"]))
        else:
            page.locator('[data-dsk-fav-tab="1"]').first.click(timeout=3000)

        # Wait quickly until the Favorites tab activates and its sticker images render
        deadline = time.time() + 3.0
        while time.time() < deadline:
            ready = page.evaluate(
                """() => {
                  const tabLists = Array.from(document.querySelectorAll('[class*="EmojisModalTabtabList"]'));
                  const activeFav = tabLists.some(tl => {
                    const subs = tl.querySelectorAll('[class*="EmojisModalTabsubTab"]');
                    return subs.length >= 3 && /active/i.test(subs[2].className || '');
                  });
                  const pop = document.querySelector('[data-dsk-emoji-popup]');
                  const imgs = pop ? Array.from(pop.querySelectorAll('img')).filter(i => {
                    const s = i.currentSrc || i.getAttribute('src') || '';
                    return s && !s.includes('aweme-avatar') && i.complete && i.naturalWidth > 0;
                  }) : [];
                  return { activeFav, imgCount: imgs.length };
                }"""
            )
            if ready.get("activeFav") and ready.get("imgCount", 0) > 0:
                time.sleep(0.15)
                return True, "ok"
            time.sleep(0.08)

        return True, "ok_fallback"

    def _scroll_favorites_grid(self, page: Page, to_top: bool = False) -> bool:
        """Scroll inside the Favorites sticker grid container. Returns True if moved."""
        return bool(
            page.evaluate(
                """(toTop) => {
                  const pop = document.querySelector('[data-dsk-emoji-popup]');
                  if (!pop) return false;
                  const scrollables = Array.from(pop.querySelectorAll('div')).filter(el => {
                    const s = window.getComputedStyle(el);
                    return (s.overflowY === 'auto' || s.overflowY === 'scroll' || s.overflowY === 'overlay') &&
                           el.scrollHeight > el.clientHeight + 10 && el.clientHeight >= 100;
                  });
                  const target = scrollables[0];
                  if (!target) return false;
                  if (toTop) {
                    target.scrollTop = 0;
                    return true;
                  }
                  const before = target.scrollTop;
                  target.scrollTop = before + Math.max(100, Math.round(target.clientHeight * 0.7));
                  return target.scrollTop > before + 2;
                }""",
                to_top,
            )
        )

    def _send_favorite_sticker(self, page: Page, friend_name: str) -> tuple[bool, str]:
        """Open emoji panel -> Favorites tab -> click chosen sticker (supports scrolling past row 3!)."""
        ok_open, err_open = self._open_favorites_panel(page)
        if not ok_open:
            return False, err_open

        use_lock = bool(self.config.lock_sticker_by_id and self.config.sticker_url_keyword.strip())
        lock_kw = self.config.sticker_url_keyword.strip() if use_lock else ""
        wanted_1based = max(1, int(self.config.sticker_index))

        # Collect stickers across scroll steps if the user chose a sticker beyond the first screen (unlimited)
        seen_ids: list[str] = []
        chosen_sticker: Optional[dict[str, Any]] = None
        stalled_rounds = 0

        for step in range(180):
            if self._is_stopped():
                break
            st_res = page.evaluate(
                JS_FIND_FAVORITE_STICKERS,
                {
                    "sticker_item": self.config.selectors.get("sticker_item", ""),
                    "url_keyword": lock_kw,
                },
            )
            stickers = st_res.get("stickers", [])
            if not stickers:
                if step == 0:
                    return False, f"收藏表情面板中未检测到表情图片 ({st_res})"
                break

            # Priority 1: locked sticker ID match (only when lock_sticker_by_id is enabled)
            if use_lock:
                for st in stickers:
                    if st.get("matchesKeyword"):
                        chosen_sticker = st
                        break
                if chosen_sticker:
                    break

            # Track global 1-based order across scrolls
            before_cnt = len(seen_ids)
            for st in stickers:
                sid = self._extract_sticker_id(st.get("src", "")) or f"pos_{st['index']}"
                if sid not in seen_ids:
                    seen_ids.append(sid)
                    if not use_lock and len(seen_ids) == wanted_1based:
                        chosen_sticker = st
                        break

            if chosen_sticker:
                break

            # Need to scroll further down inside Favorites popup (handle lazy-loaded pages!)
            moved = self._scroll_favorites_grid(page, to_top=False)
            if not moved:
                time.sleep(0.55)
                moved = self._scroll_favorites_grid(page, to_top=False)
            if len(seen_ids) == before_cnt and not moved:
                stalled_rounds += 1
                if stalled_rounds >= 2:
                    break
            else:
                stalled_rounds = 0
            time.sleep(0.20)

        # Fallback: if locked sticker was not found, scroll back to top and pick by index
        if chosen_sticker is None and use_lock:
            self._log(
                f"⚠️ 未找到锁定的表情，回退使用收藏第 {wanted_1based} 个表情。"
            )
            self._scroll_favorites_grid(page, to_top=True)
            time.sleep(0.2)
            st_res = page.evaluate(
                JS_FIND_FAVORITE_STICKERS,
                {"sticker_item": self.config.selectors.get("sticker_item", ""), "url_keyword": ""},
            )
            stickers = st_res.get("stickers", [])
            if stickers and (wanted_1based - 1) < len(stickers):
                chosen_sticker = stickers[wanted_1based - 1]

        if chosen_sticker is None:
            return (
                False,
                f"收藏表情数量不足（共检测到 {len(seen_ids)} 个，需要第 {wanted_1based} 个）",
            )

        target_idx = chosen_sticker["index"]
        self._log(
            f"   → 发送收藏第 {wanted_1based} 个表情 ({chosen_sticker.get('width')}x{chosen_sticker.get('height')})"
        )
        page.locator(f'[data-dsk-sticker="{target_idx}"]').first.click(timeout=3000)
        time.sleep(0.32)
        return True, chosen_sticker.get("src", "")

    def _scan_all_friends_on_page(self, page: Page, acc_id: str = "") -> list[dict[str, Any]]:
        """Scroll through the DM list (read-only) and cache all non-system friends with spark status."""
        self._scroll_dm_list_top(page)
        time.sleep(0.2)
        seen_keys: set[str] = set()
        friends: list[dict[str, Any]] = []
        at_bottom = 0

        for _ in range(self.config.max_scroll_rounds):
            if self._is_stopped():
                break
            scan = self._scan_visible_rows(page)
            for item in scan.get("items", []):
                key = item["key"]
                if key in seen_keys:
                    continue
                seen_keys.add(key)
                name = (item.get("name") or "").strip()
                if not name or item.get("isSystem"):
                    continue
                friends.append(
                    {
                        "name": name,
                        "hasSpark": bool(item.get("hasSpark")),
                        "sparkReason": item.get("sparkReason", ""),
                    }
                )
            moved, _ = self._scroll_dm_list(page, delta_ratio=0.75)
            if not moved:
                at_bottom += 1
                if at_bottom >= 2:
                    break
            else:
                at_bottom = 0
            time.sleep(0.22)

        self._scroll_dm_list_top(page)
        time.sleep(0.15)
        # Put spark friends first for easier selection in the picker
        friends.sort(key=lambda x: (0 if x.get("hasSpark") else 1))
        save_friends_cache(acc_id, friends)
        return friends

    def fetch_friends_list(self) -> tuple[list[dict[str, Any]], str]:
        """Open browser -> scan DM list -> cache friends list for visual whitelist selection."""
        self._log_file = create_run_log_path("friends")
        self._log("👥 正在读取当前登录账号的私信好友列表（不会发送任何消息）...")
        try:
            with sync_playwright() as p:
                context = self._launch_context(p)
                try:
                    page = context.pages[0] if context.pages else context.new_page()
                    page.goto(DOUYIN_URL, wait_until="domcontentloaded", timeout=30000)
                    self._wait_header_ready(page)
                    if not self._wait_for_ready_session(page):
                        return [], "未完成登录或已停止"
                    acc_id = self._detect_account_id(page)
                    self._handle_account_switch(acc_id)
                    if not self._open_dm_panel(page):
                        return [], "未能打开私信会话列表"
                    friends = self._scan_all_friends_on_page(page, acc_id=acc_id)
                    spark_cnt = sum(1 for f in friends if f.get("hasSpark"))
                    self._log(
                        f"✅ 已读取 {len(friends)} 位好友/群聊（其中 {spark_cnt} 位有火花），现在可以直接勾选！"
                    )
                    return friends, ""
                finally:
                    context.close()
        except Exception as exc:
            self._log(f"❌ 读取好友列表出错：{exc}")
            return [], str(exc)

    def _sync_stickers_on_page(self, page: Page, max_count: int = 0) -> tuple[list[dict[str, Any]], str]:
        """Collect ALL favorite stickers of the currently logged-in account (max_count=0 means unlimited)."""
        STICKER_CACHE_DIR.mkdir(parents=True, exist_ok=True)
        catalog_path = STICKER_CACHE_DIR / "catalog.json"
        collected: list[dict[str, Any]] = []

        acc_id = self._detect_account_id(page)
        self._handle_account_switch(acc_id)

        if not self._open_dm_panel(page):
            return [], "未能打开私信会话列表"

        # Also refresh friends cache while DM panel is open so friend picker works immediately
        try:
            self._scan_all_friends_on_page(page, acc_id=acc_id)
        except Exception:
            pass

        scan = self._scan_visible_rows(page)
        row = next((x for x in scan["items"] if not x.get("isSystem")), None)
        if not row:
            return [], "私信列表中未找到可进入的聊天窗口"

        page.locator(f'[data-dsk-row="{row["rowIndex"]}"]').first.click(timeout=5000)
        self._wait_chat_ready(page)

        ok_open, err = self._open_favorites_panel(page)
        if not ok_open:
            self._close_chat_layer(page)
            return [], err

        clear_sticker_cache()
        seen_ids: set[str] = set()
        raw_entries: list[dict[str, Any]] = []
        stalled_rounds = 0

        # Phase 1: Scroll through the entire Favorites grid and collect all sticker URLs quickly
        for _step in range(180):
            if self._is_stopped():
                break
            st_res = page.evaluate(
                JS_FIND_FAVORITE_STICKERS,
                {
                    "sticker_item": self.config.selectors.get("sticker_item", ""),
                    "url_keyword": "",
                },
            )
            before_cnt = len(raw_entries)
            for st in st_res.get("stickers", []):
                src = st.get("src", "")
                sid = self._extract_sticker_id(src)
                if not sid or sid in seen_ids:
                    continue
                seen_ids.add(sid)
                raw_entries.append(
                    {
                        "index": len(raw_entries) + 1,
                        "id": sid,
                        "src": src,
                    }
                )
                if max_count > 0 and len(raw_entries) >= max_count:
                    break

            if max_count > 0 and len(raw_entries) >= max_count:
                break

            moved = self._scroll_favorites_grid(page, to_top=False)
            if not moved:
                # Give Douyin Web lazy-loading a brief moment to fetch the next page of stickers
                time.sleep(0.55)
                moved = self._scroll_favorites_grid(page, to_top=False)
            if len(raw_entries) == before_cnt and not moved:
                stalled_rounds += 1
                if stalled_rounds >= 2:
                    break
            else:
                stalled_rounds = 0
            time.sleep(0.16)

        self._log(f"🖼️ 已扫描到全部 {len(raw_entries)} 个收藏表情，正在并发下载缩略图...")

        # Phase 2: Download & compress thumbnails concurrently in 16 threads (blazing fast for 300+ stickers!)
        ua = ""
        try:
            ua = str(page.evaluate("() => navigator.userAgent") or "")
        except Exception:
            pass
        if not ua:
            ua = (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0"
            )

        def _download_one(entry: dict[str, Any]) -> Optional[dict[str, Any]]:
            if self._is_stopped():
                return None
            idx_1 = entry["index"]
            src = entry["src"]
            thumb_file = STICKER_CACHE_DIR / f"sticker_{idx_1:03d}.webp"
            if not src:
                return None
            try:
                req = urllib.request.Request(
                    src,
                    headers={
                        "Referer": "https://www.douyin.com/",
                        "User-Agent": ua,
                    },
                )
                with urllib.request.urlopen(req, timeout=5) as resp:
                    raw = resp.read()
                img = Image.open(io.BytesIO(raw))
                try:
                    img.seek(0)
                except Exception:
                    pass
                img = img.convert("RGBA")
                img.thumbnail((96, 96))
                img.save(thumb_file, format="WEBP", quality=78, method=0)
                if thumb_file.exists():
                    return {"index": idx_1, "id": entry["id"], "file": str(thumb_file)}
            except Exception:
                return None
            return None

        by_idx: dict[int, dict[str, Any]] = {}
        failed_entries: list[dict[str, Any]] = []
        with ThreadPoolExecutor(max_workers=16) as pool:
            fut_map = {pool.submit(_download_one, e): e for e in raw_entries}
            done_cnt = 0
            for fut in as_completed(fut_map):
                e = fut_map[fut]
                res = fut.result()
                if res:
                    by_idx[res["index"]] = res
                else:
                    failed_entries.append(e)
                done_cnt += 1
                if done_cnt % 60 == 0:
                    self._log(f"🖼️ 缩略图下载进度：{done_cnt}/{len(raw_entries)}")

        # Fallback via browser request context for any few CDN URLs requiring cookies
        for e in failed_entries:
            if self._is_stopped():
                break
            idx_1 = e["index"]
            src = e["src"]
            thumb_file = STICKER_CACHE_DIR / f"sticker_{idx_1:03d}.webp"
            try:
                resp = page.request.get(src, timeout=3000)
                if resp.ok:
                    img = Image.open(io.BytesIO(resp.body()))
                    try:
                        img.seek(0)
                    except Exception:
                        pass
                    img = img.convert("RGBA")
                    img.thumbnail((96, 96))
                    img.save(thumb_file, format="WEBP", quality=78, method=0)
                    if thumb_file.exists():
                        by_idx[idx_1] = {"index": idx_1, "id": e["id"], "file": str(thumb_file)}
            except Exception:
                pass

        collected = [by_idx[k] for k in sorted(by_idx.keys())]
        self._close_chat_layer(page)

        payload = {
            "account_id": acc_id,
            "stickers": collected,
        }
        catalog_path.write_text(
            json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        # Ensure sticker_index is within available count
        if collected and self.config.sticker_index > len(collected):
            self.config.sticker_index = 1
        if acc_id:
            self.config.account_id = acc_id
        self.config.save()

        self._log(f"✅ 已同步当前账号的全部 {len(collected)} 个收藏表情包，现在可以在界面里直接点选！")
        return collected, ""

    def fetch_favorite_stickers(self, max_count: int = 0) -> tuple[list[dict[str, Any]], str]:
        """
        Open browser -> detect logged-in Douyin account -> cache ALL favorite stickers locally.
        """
        self._log_file = create_run_log_path("stickers")
        self._log("🖼️ 正在读取当前登录抖音账号的全部收藏表情包（不会发送任何消息）...")
        try:
            with sync_playwright() as p:
                context = self._launch_context(p)
                try:
                    page = context.pages[0] if context.pages else context.new_page()
                    page.goto(DOUYIN_URL, wait_until="domcontentloaded", timeout=30000)
                    self._wait_header_ready(page)
                    if not self._wait_for_ready_session(page):
                        return [], "未完成登录或已停止"
                    return self._sync_stickers_on_page(page, max_count=max_count)
                finally:
                    context.close()
        except Exception as exc:
            self._log(f"❌ 拉取收藏表情出错：{exc}")
            return [], str(exc)

    def _wait_header_ready(self, page: Page, timeout: float = 5.0) -> None:
        """Wait quickly until Douyin top header renders instead of a long blind sleep."""
        deadline = time.time() + timeout
        while time.time() < deadline:
            ready = page.evaluate(
                """() => {
                  const t = (document.body && document.body.innerText) || '';
                  return t.includes('消息') || t.includes('私信') || t.includes('登录');
                }"""
            )
            if ready:
                time.sleep(0.35)
                return
            time.sleep(0.15)

    def run_login_only(self) -> RunResult:
        """Open browser to Douyin for QR login, then automatically sync that account's favorite stickers."""
        self._log_file = create_run_log_path("login")
        result = RunResult(mode="login", log_file=str(self._log_file))
        self._log("正在启动浏览器打开抖音网页版（用于登录或切换账号，并自动读取当前账号收藏表情）...")
        try:
            with sync_playwright() as p:
                context = self._launch_context(p)
                try:
                    page = context.pages[0] if context.pages else context.new_page()
                    page.goto(DOUYIN_URL, wait_until="domcontentloaded", timeout=30000)
                    self._wait_header_ready(page)
                    need, _ = self._check_login_or_captcha(page)
                    if not need:
                        self._log("✅ 当前已登录，正在核对并同步当前账号的收藏表情包...")
                        ok = True
                    else:
                        self._log("📱 请在弹出的浏览器窗口中扫码登录抖音（登录成功后将自动读取你的收藏表情包）。")
                        ok = self._wait_for_ready_session(page, max_wait_sec=300)

                    if ok:
                        acc_id = self._detect_account_id(page)
                        switched = self._handle_account_switch(acc_id)
                        cached_acc, cached_items = load_sticker_catalog_meta()
                        if switched or not cached_items or (acc_id and cached_acc != acc_id):
                            items, err = self._sync_stickers_on_page(page, max_count=0)
                            if err:
                                self._log(f"⚠️ 登录已保存，但自动读取收藏表情时提示：{err}（可稍后点「浏览/自选收藏表情」刷新）")
                            elif not items:
                                self._log("⚠️ 当前抖音账号的收藏表情列表为空，请先在抖音里收藏至少 1 个表情。")
                        else:
                            self._log(f"✅ 登录状态正常，已匹配当前账号缓存的 {len(cached_items)} 个收藏表情。")
                    else:
                        result.error = "未在规定时间内完成登录或已手动取消。"
                finally:
                    context.close()
        except Exception as exc:
            result.error = str(exc)
            self._log(f"❌ 出错：{exc}")
        return result

    def run_inspect(self) -> RunResult:
        """Capture DOM diagnostics of the DM list and favorite stickers to help calibrate selectors."""
        self._log_file = create_run_log_path("inspect")
        result = RunResult(mode="inspect", log_file=str(self._log_file))
        diag_path = LOGS_DIR / "dom_diagnostics.json"
        shot_path = LOGS_DIR / "dm_panel_snapshot.png"

        self._log("正在启动页面诊断/校准模式（不会发送任何消息）...")
        try:
            with sync_playwright() as p:
                context = self._launch_context(p)
                try:
                    page = context.pages[0] if context.pages else context.new_page()
                    page.goto(DOUYIN_URL, wait_until="domcontentloaded", timeout=30000)
                    time.sleep(2.5)
                    if not self._wait_for_ready_session(page):
                        result.error = "未完成登录或已停止"
                        return result

                    if not self._open_dm_panel(page):
                        result.error = "未能打开私信列表"
                        return result

                    scan = self._scan_visible_rows(page)
                    row_snippets = page.evaluate(
                        """() => {
                          const rows = Array.from(document.querySelectorAll('[data-dsk-row]')).slice(0, 15);
                          return rows.map((row, i) => ({
                            index: i,
                            text: (row.innerText || '').trim(),
                            html: row.outerHTML.slice(0, 2200),
                          }));
                        }"""
                    )

                    page.screenshot(path=str(shot_path))

                    diag = {
                        "url": page.url,
                        "containerInfo": scan["containerInfo"],
                        "detectedItems": scan["items"],
                        "sampleRowsHtml": row_snippets,
                    }
                    diag_path.write_text(
                        json.dumps(diag, ensure_ascii=False, indent=2), encoding="utf-8"
                    )

                    spark_cnt = sum(1 for x in scan["items"] if x["hasSpark"])
                    self._log(
                        f"✅ 诊断完成！可见会话 {len(scan['items'])} 条，识别出有火花 {spark_cnt} 位。"
                    )
                    for item in scan["items"]:
                        tag = "🔥有火花" if item["hasSpark"] else "  无火花"
                        reason = f" ({item['sparkReason']})" if item["sparkReason"] else ""
                        self._log(f"   {tag} | {item['name']}{reason}")
                    self._log(f"📄 诊断报告已保存到：{diag_path}")
                    self._log(f"🖼️ 页面截图已保存到：{shot_path}")
                finally:
                    context.close()
        except Exception as exc:
            result.error = str(exc)
            self._log(f"❌ 诊断出错：{exc}")
        return result

    def run_keep_spark(self, dry_run: bool = False, skip_sent_today: bool = False) -> RunResult:
        """
        Scan all DM conversations and send the configured favorite sticker to friends with any spark.
        - skip_sent_today=False (default for manual trigger): always sends to every spark friend even if already sent today,
          while still recording today's send so the automatic scheduled task won't repeat today.
        - skip_sent_today=True (automatic scheduled trigger): skips friends already sent today.
        """
        mode = "dry_run" if dry_run else ("auto_send" if skip_sent_today else "send")
        self._log_file = create_run_log_path(mode)
        result = RunResult(mode=mode, log_file=str(self._log_file))

        if dry_run:
            mode_label = "演习模式-仅扫描不发送"
        elif skip_sent_today:
            mode_label = "定时自动发送（今日已发自动跳过）"
        else:
            mode_label = "手动立即发送（不限次数）"

        is_whitelist_mode = self.config.send_mode == "whitelist"
        whitelist_patterns = [x.strip() for x in self.config.whitelist if x.strip()]
        if is_whitelist_mode and not whitelist_patterns:
            result.error = "当前为「仅指定部分好友」模式，但尚未选择任何好友，请先勾选或输入指定好友。"
            self._log(f"⚠️ {result.error}")
            return result

        scope_label = (
            f"仅指定 {len(whitelist_patterns)} 位好友"
            + ("（有火花才发）" if self.config.whitelist_require_spark else "（不管有无火花都发）")
            if is_whitelist_mode
            else "全部有火花好友"
        )
        self._log(
            f"🚀 开始执行抖音自动续火花（模式：{mode_label} | 范围：{scope_label} | 收藏第 {self.config.sticker_index} 个表情）"
        )
        try:
            with sync_playwright() as p:
                context = self._launch_context(p)
                try:
                    page = context.pages[0] if context.pages else context.new_page()
                    self._log("正在打开抖音网页版...")
                    page.goto(DOUYIN_URL, wait_until="domcontentloaded", timeout=35000)
                    self._wait_header_ready(page)
                    if self._is_stopped():
                        result.stopped = True
                        return result

                    if not self._wait_for_ready_session(page):
                        result.stopped = self._is_stopped()
                        if not result.stopped:
                            result.error = "未登录或安全验证超时"
                        return result

                    # Detect if Douyin account changed so sticker cache/locks stay in sync with active account
                    self._handle_account_switch(self._detect_account_id(page))

                    if not self._open_dm_panel(page):
                        result.error = "未能打开私信会话列表，请尝试先运行一次「页面诊断」检查。"
                        self._log(f"❌ {result.error}")
                        return result

                    self._scroll_dm_list_top(page)
                    time.sleep(0.25)

                    seen_keys: set[str] = set()
                    matched_wl_patterns: set[str] = set()
                    at_bottom_rounds = 0

                    for scroll_round in range(self.config.max_scroll_rounds):
                        if self._is_stopped():
                            result.stopped = True
                            self._log("⏹️ 已收到停止指令，任务中止。")
                            break

                        # Keep processing visible items in this viewport until none unprocessed remain
                        # (because sending a message moves the friend to the top of the list!)
                        while True:
                            if self._is_stopped():
                                result.stopped = True
                                break

                            scan = self._scan_visible_rows(page)
                            items = scan.get("items", [])
                            next_target = None

                            for item in items:
                                key = item["key"]
                                if key in seen_keys:
                                    continue
                                seen_keys.add(key)
                                result.scanned += 1

                                name = item["name"] or "(未命名)"
                                if item.get("isSystem"):
                                    result.skipped_no_spark += 1
                                    continue

                                has_spark = bool(item.get("hasSpark"))
                                reason = item.get("sparkReason", "")

                                if is_whitelist_mode:
                                    if not self._matches_list(name, whitelist_patterns):
                                        result.skipped_blacklist += 1
                                        continue
                                    for pat in whitelist_patterns:
                                        if pat == name or pat in name:
                                            matched_wl_patterns.add(pat)
                                    if self.config.whitelist_require_spark and not has_spark:
                                        result.skipped_no_spark += 1
                                        self._log(f"⏭️ [指定好友无火花跳过] {name}")
                                        continue
                                    if not has_spark:
                                        reason = "指定好友"
                                else:
                                    if not has_spark:
                                        result.skipped_no_spark += 1
                                        self._log(f"⏭️ [无火花跳过] {name}")
                                        continue
                                    if self._matches_list(name, self.config.blacklist):
                                        result.skipped_blacklist += 1
                                        self._log(f"🚫 [黑名单跳过] {name}")
                                        continue

                                # Qualified target!
                                result.matched_spark += 1
                                result.matched_friends.append(
                                    {"name": name, "reason": reason}
                                )

                                if not dry_run and skip_sent_today and self.history.has_sent_today(key, name):
                                    result.skipped_already_sent += 1
                                    self._log(f"✅ [今日已发跳过] {name}")
                                    continue

                                if dry_run:
                                    self._log(
                                        f"🔥 [演习命中] {name} — 将发送收藏第 {self.config.sticker_index} 个表情 (依据: {reason})"
                                    )
                                    self.on_progress(
                                        {
                                            "scanned": result.scanned,
                                            "matched": result.matched_spark,
                                            "sent": result.sent,
                                        }
                                    )
                                    continue

                                # Formal send: process immediately while this row is mounted in DOM!
                                next_target = item
                                break

                            if result.stopped:
                                break

                            if next_target is None:
                                # Finished all currently visible unseen rows
                                break

                            # Click this friend and send the sticker
                            t_name = next_target["name"]
                            t_key = next_target["key"]
                            t_idx = next_target["rowIndex"]
                            t_reason = next_target.get("sparkReason", "")
                            saved_scroll_top = scan.get("containerInfo", {}).get("scrollTop", 0)

                            self._log(
                                f"🔥 [准备发送] {t_name} (检测依据: {t_reason})"
                            )
                            try:
                                # Ensure no previous stacked chat layer is covering the list
                                self._close_chat_layer(page)

                                row_loc = page.locator(f'[data-dsk-row="{t_idx}"]').first
                                row_loc.scroll_into_view_if_needed(timeout=2500)
                                row_loc.click(timeout=4000)
                                self._wait_chat_ready(page)

                                ok, detail = self._send_favorite_sticker(page, t_name)
                                if ok:
                                    result.sent += 1
                                    result.sent_friends.append(t_name)
                                    self.history.mark_sent(t_key, t_name, t_reason)
                                    self._log(f"✅ [发送成功] {t_name}")
                                else:
                                    result.failed += 1
                                    self._log(f"❌ [发送失败] {t_name}：{detail}")
                            except Exception as exc:
                                result.failed += 1
                                self._log(f"❌ [发送异常] {t_name}：{exc}")
                            finally:
                                # ALWAYS return from the stacked chat layer back to the conversation list!
                                if not self._close_chat_layer(page):
                                    self._log("⚠️ 返回会话列表时未检测到聊天层关闭，重试中...")
                                    time.sleep(0.35)
                                    self._close_chat_layer(page)
                                # Restore scroll position in case returning reset list scrollTop
                                if saved_scroll_top and saved_scroll_top > 0:
                                    try:
                                        self._scan_visible_rows(page)
                                        page.evaluate(
                                            """(topVal) => {
                                              const list = document.querySelector('[data-dsk-list="1"]');
                                              if (list && Math.abs(list.scrollTop - topVal) > 40) {
                                                list.scrollTop = topVal;
                                              }
                                            }""",
                                            saved_scroll_top,
                                        )
                                        time.sleep(0.18)
                                    except Exception:
                                        pass

                            self.on_progress(
                                {
                                    "scanned": result.scanned,
                                    "matched": result.matched_spark,
                                    "sent": result.sent,
                                }
                            )

                            # Configurable fast delay between friends (can be 0 for max speed)
                            min_d = max(0.0, float(self.config.min_delay_sec))
                            max_d = max(min_d, float(self.config.max_delay_sec))
                            if max_d > 0.05:
                                delay = random.uniform(min_d, max_d)
                                self._log(f"⏳ 等待 {delay:.1f} 秒后继续...")
                                if self._sleep_interruptible(delay):
                                    result.stopped = True
                                    break

                        if result.stopped:
                            break

                        # In whitelist mode, stop early once every specified friend has been found & handled!
                        if is_whitelist_mode and len(matched_wl_patterns) >= len(set(whitelist_patterns)):
                            self._log("✅ 指定的全部好友均已处理完成，提前结束扫描。")
                            break

                        moved, _ = self._scroll_dm_list(page, delta_ratio=0.6)
                        if not moved:
                            at_bottom_rounds += 1
                            if at_bottom_rounds >= 2:
                                self._log("已到达私信列表末尾，扫描完成。")
                                break
                        else:
                            at_bottom_rounds = 0
                        time.sleep(0.28)

                    # Final summary
                    self._log("=" * 42)
                    if dry_run:
                        self._log(
                            f"🧪 演习完成！共扫描 {result.scanned} 位好友，检测到 {result.matched_spark} 位有火花，{result.skipped_no_spark} 位无火花。"
                        )
                    else:
                        self._log(
                            f"🎉 执行完成！扫描 {result.scanned} 人 | 有火花 {result.matched_spark} 人 | 本次成功发送 {result.sent} 人 | 今日已发跳过 {result.skipped_already_sent} 人 | 失败 {result.failed} 人"
                        )
                    self._log(f"📄 本次日志：{self._log_file}")

                    if not result.stopped and self.config.keep_open_after_done_sec > 0:
                        self._sleep_interruptible(self.config.keep_open_after_done_sec)
                finally:
                    context.close()
        except Exception as exc:
            result.error = str(exc)
            self._log(f"❌ 运行出错：{exc}")

        return result
