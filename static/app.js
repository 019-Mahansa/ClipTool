const $ = (id) => document.getElementById(id);
const t = (key, vars) => window.ClipToolI18n?.t(key, vars) || key;
if (!$("suby") && $("subx")) $("subx").id = "suby";
const history = [];
const MAX_POINTS = 180;
const COARSE_POINTER = !!(window.matchMedia && window.matchMedia("(pointer: coarse)").matches);
const CROP_HANDLE_SIZE = COARSE_POINTER ? 22 : 10;
const MIN_CROP_SIZE = 0.01;
let previewImg = null;
let cropDrag = null;
let rectDirty = false;
let clipsKey = "";
let currentChannel = "";
let lastStatus = "";
let previewRequested = false;
let subtitleOn = true;
let subtitleDraft = null;
let sensitivityDirty = false;
let clientError = "";
let isAndroid = false;
let latestState = null;
let loadedDeviceSpec = null;

function statusText(status) {
  const keys = {
    idle: "statusIdle", starting: "statusStarting", live: "statusLive",
    vod: "statusVod", done: "statusDone", error: "statusError",
  };
  return t(keys[status] || "statusIdle");
}

function refreshLocalizedDynamic() {
  if (!latestState) return;
  const state = latestState;
  $("status").textContent = statusText(state.status);
  $("meta").textContent = state.title || t("metaDefault");
  $("error").textContent = localizeError(clientError || state.error || state.chat_warning || "");
  $("subtogg").textContent = t(subtitleOn ? "subtitleOn" : "subtitleOff");
  clipsKey = "";
  renderClips(state.clips || [], isAndroid);
  if (loadedDeviceSpec) updateDeviceSpecText(loadedDeviceSpec);
  if ($("vres").options.length) {
    const resolution = $("vres").value;
    const preset = $("vpreset").value;
    populateVideoSettings(state);
    $("vres").value = resolution;
    $("vpreset").value = preset;
  }
}

$("lang-en").onclick = () => window.ClipToolI18n?.apply("en");
$("lang-id").onclick = () => window.ClipToolI18n?.apply("id");
window.addEventListener("cliptool-language-change", refreshLocalizedDynamic);

function localizeError(message) {
  const original = String(message || "");
  const normalized = original.trim().toLowerCase();
  const known = [
    [["another stream is active", "stream lain sedang aktif"], "errorAnotherStream"],
    [["empty url", "url belum diisi"], "errorEmptyUrl"],
    [["not running on android", "tidak berjalan di android"], "errorNotAndroid"],
    [["gagal membuka klip", "could not open clip", "lokasi klip tidak ditemukan"], "failedOpenClip"],
    [["gagal membuka folder", "could not open folder"], "failedOpenFolder"],
    [["tidak ada aplikasi pemutar video yang dapat membuka klip", "no video player app is available"], "noVideoPlayer"],
    [["gagal menyimpan klip ke galeri", "could not save the clip to gallery"], "failedSaveClip"],
  ];
  for (const [phrases, key] of known) {
    if (phrases.includes(normalized)) return t(key);
  }
  const http = normalized.match(/^http (\d+)$/);
  if (http) return t("httpError", { status: http[1] });
  return original;
}

function flashError(message) {
  clientError = String(message || "");
  $("error").textContent = localizeError(clientError);
  const original = clientError;
  setTimeout(() => { if (clientError === original) clientError = ""; }, 5000);
}

let copyLogTimer = null;

async function copyLogs() {
  const button = $("copylog");
  const text = $("log").textContent || "";
  let copied = false;
  try {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      await navigator.clipboard.writeText(text);
      copied = true;
    }
  } catch (_) {
    copied = false;
  }
  if (!copied) {
    const area = document.createElement("textarea");
    area.value = text;
    area.setAttribute("readonly", "");
    area.style.position = "fixed";
    area.style.top = "-1000px";
    area.style.opacity = "0";
    document.body.appendChild(area);
    area.focus();
    area.select();
    area.setSelectionRange(0, area.value.length);
    try {
      copied = document.execCommand("copy");
    } catch (_) {
      copied = false;
    }
    area.remove();
  }
  if (!button) return;
  clearTimeout(copyLogTimer);
  button.textContent = t(copied ? "logCopied" : "copyLogFailed");
  copyLogTimer = setTimeout(() => {
    button.textContent = t("copyLog");
  }, 1600);
}

function escapeHtml(value) {
  return String(value ?? "").replace(/[&<>"']/g, (ch) => ({
    "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
  })[ch]);
}

function setSharedUrl(url) {
  if (!url) return;
  const match = String(url).match(/https?:\/\/\S+/);
  $("url").value = match ? match[0].replace(/[),.;]+$/, "") : String(url).trim();
  $("url").focus();
}
window.setSharedUrl = setSharedUrl;
if (window.__clipToolSharedUrl) {
  setSharedUrl(window.__clipToolSharedUrl);
  window.__clipToolSharedUrl = null;
}

function fmtUptime(sec) {
  const h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
  return [h, m, s].map((v) => String(v).padStart(2, "0")).join(":");
}

function formatSensitivity(value) {
  return (Math.round((+value || 5) * 10) / 10).toFixed(1);
}

function setSensitivityControls(value) {
  const slider = $("spikeSensitivity");
  slider.value = String(value);
  $("spikeSensitivityValue").textContent = formatSensitivity(value);
}

async function saveSensitivity(value) {
  try {
    await post("/api/config", { spike_sensitivity: value });
    clientError = "";
    sensitivityDirty = false;
  } catch (e) {
    sensitivityDirty = false;
    const current = latestState?.spike_sensitivity ?? 5;
    setSensitivityControls(current);
    flashError(e.message);
  }
}

function drawSpark(state) {
  const c = $("spark");
  const ctx = c.getContext("2d");
  const w = c.width, h = c.height;
  ctx.clearRect(0, 0, w, h);

  const max = Math.max(10, state.threshold * 1.4, ...history, 1);
  const x = (i) => (history.length <= 1 ? 0 : (i / (history.length - 1)) * w);
  const y = (v) => h - (v / max) * (h - 8) - 4;

  ctx.strokeStyle = "#242a32";
  ctx.beginPath();
  ctx.moveTo(0, y(state.baseline));
  ctx.lineTo(w, y(state.baseline));
  ctx.stroke();

  ctx.strokeStyle = "#ffc857";
  ctx.setLineDash([6, 6]);
  ctx.beginPath();
  ctx.moveTo(0, y(state.threshold));
  ctx.lineTo(w, y(state.threshold));
  ctx.stroke();
  ctx.setLineDash([]);

  if (history.length > 1) {
    ctx.strokeStyle = "#6ee7a8";
    ctx.lineWidth = 2;
    ctx.beginPath();
    history.forEach((v, i) => (i ? ctx.lineTo(x(i), y(v)) : ctx.moveTo(x(i), y(v))));
    ctx.stroke();
  }
}

function drawBox(ctx, rect, w, h, color, label) {
  const x = rect.x * w, y = rect.y * h, bw = rect.w * w, bh = rect.h * h;
  ctx.strokeStyle = color;
  ctx.lineWidth = 2;
  ctx.strokeRect(x, y, bw, bh);
  ctx.fillStyle = color;
  ctx.font = "bold 12px Segoe UI, sans-serif";
  ctx.fillText(label, x + 4, y + 14);

  const halfHandle = CROP_HANDLE_SIZE / 2;
  const corners = [
    [x, y], [x + bw, y], [x, y + bh], [x + bw, y + bh],
  ];
  ctx.fillStyle = "#0d0f12";
  ctx.lineWidth = 1;
  for (const [cornerX, cornerY] of corners) {
    const handleX = cornerX - halfHandle;
    const handleY = cornerY - halfHandle;
    ctx.fillRect(handleX, handleY, CROP_HANDLE_SIZE, CROP_HANDLE_SIZE);
    ctx.strokeRect(handleX, handleY, CROP_HANDLE_SIZE, CROP_HANDLE_SIZE);
  }
}

function drawPreview() {
  const c = $("preview");
  const ctx = c.getContext("2d");
  ctx.clearRect(0, 0, c.width, c.height);
  if (previewImg) {
    ctx.drawImage(previewImg, 0, 0, c.width, c.height);
  } else {
    ctx.fillStyle = "#000";
    ctx.fillRect(0, 0, c.width, c.height);
  }
  $("nopreview").style.display = previewImg ? "none" : "grid";

  const rects = readRects();
  drawBox(ctx, rects.gameplay, c.width, c.height, "#5aa9ff", "gameplay");
  drawBox(ctx, rects.webcam, c.width, c.height, "#6ee7a8", "webcam");
  drawSubtitle(ctx, c.width, c.height);
}

function drawSubtitle(ctx, w, h) {
  if (isAndroid) return;
  const y = Math.min(Math.max((+$("suby").value || 0) / 100, 0), 1) * h;
  const size = Math.max(9, (+$("subsize").value || 76) * h / 1920);
  ctx.save();
  ctx.strokeStyle = "#ffc857";
  ctx.setLineDash([4, 4]);
  ctx.beginPath();
  ctx.moveTo(0, y);
  ctx.lineTo(w, y);
  ctx.stroke();
  ctx.setLineDash([]);
  ctx.fillStyle = "#ffc857";
  ctx.font = `bold ${size}px Arial, sans-serif`;
  ctx.textAlign = "center";
  ctx.fillText(t("subtitleCanvas"), w / 2, y + size / 3);
  ctx.restore();
}

function readSubtitle() {
  return {
    subtitle_language: $("sublang").value || null,
    subtitle_y: (+$("suby").value || 0) / 100,
    subtitle_size: +$("subsize").value || 76,
  };
}

function readRects() {
  const read = (p) => ({
    x: (+$(p + "x").value || 0) / 100,
    y: (+$(p + "y").value || 0) / 100,
    w: (+$(p + "w").value || 1) / 100,
    h: (+$(p + "h").value || 1) / 100,
  });
  return { webcam: read("w"), gameplay: read("g") };
}

function writeRects(rects) {
  const write = (p, r) => {
    const x = Math.round(r.x * 100);
    const y = Math.round(r.y * 100);
    $(p + "x").value = x;
    $(p + "y").value = y;
    $(p + "w").value = Math.min(Math.round(r.w * 100), 100 - x);
    $(p + "h").value = Math.min(Math.round(r.h * 100), 100 - y);
  };
  write("w", rects.webcam);
  write("g", rects.gameplay);
}

function canvasPoint(event, canvas) {
  const bounds = canvas.getBoundingClientRect();
  if (!bounds.width || !bounds.height) return null;
  return {
    x: (event.clientX - bounds.left) * canvas.width / bounds.width,
    y: (event.clientY - bounds.top) * canvas.height / bounds.height,
  };
}

function clamp(value, min, max) {
  return Math.min(Math.max(value, min), max);
}

function fitCropRect(rect) {
  const w = clamp(rect.w, MIN_CROP_SIZE, 1);
  const h = clamp(rect.h, MIN_CROP_SIZE, 1);
  return {
    x: clamp(rect.x, 0, 1 - w),
    y: clamp(rect.y, 0, 1 - h),
    w,
    h,
  };
}

function cropTargetAt(point, rects, canvas) {
  const boxes = [
    { name: "webcam", rect: rects.webcam },
    { name: "gameplay", rect: rects.gameplay },
  ];

  for (const box of boxes) {
    const { x, y, w, h } = box.rect;
    const handles = [
      { name: "top-left", x, y, cursor: "nwse-resize" },
      { name: "top-right", x: x + w, y, cursor: "nesw-resize" },
      { name: "bottom-left", x, y: y + h, cursor: "nesw-resize" },
      { name: "bottom-right", x: x + w, y: y + h, cursor: "nwse-resize" },
    ];

    for (const handle of handles) {
      const handleX = handle.x * canvas.width;
      const handleY = handle.y * canvas.height;
      if (Math.hypot(point.x - handleX, point.y - handleY) <= CROP_HANDLE_SIZE) {
        return {
          rectName: box.name,
          mode: "resize",
          handle: handle.name,
          cursor: handle.cursor,
        };
      }
    }
  }

  for (const box of boxes) {
    const { x, y, w, h } = box.rect;
    const insideX = point.x >= x * canvas.width && point.x <= (x + w) * canvas.width;
    const insideY = point.y >= y * canvas.height && point.y <= (y + h) * canvas.height;
    if (insideX && insideY) {
      return { rectName: box.name, mode: "move", cursor: "move" };
    }
  }

  return null;
}

function draggedCropRect(drag, point, canvas) {
  const deltaX = (point.x - drag.startPoint.x) / canvas.width;
  const deltaY = (point.y - drag.startPoint.y) / canvas.height;
  const rect = drag.originalRect;

  if (drag.mode === "move") {
    return {
      ...rect,
      x: clamp(rect.x + deltaX, 0, 1 - rect.w),
      y: clamp(rect.y + deltaY, 0, 1 - rect.h),
    };
  }

  const movesLeft = drag.handle.includes("left");
  const movesRight = drag.handle.includes("right");
  const movesTop = drag.handle.includes("top");
  const movesBottom = drag.handle.includes("bottom");
  const right = rect.x + rect.w;
  const bottom = rect.y + rect.h;
  const x = movesLeft
    ? clamp(rect.x + deltaX, 0, right - MIN_CROP_SIZE)
    : rect.x;
  const y = movesTop
    ? clamp(rect.y + deltaY, 0, bottom - MIN_CROP_SIZE)
    : rect.y;
  const newRight = movesRight
    ? clamp(right + deltaX, x + MIN_CROP_SIZE, 1)
    : right;
  const newBottom = movesBottom
    ? clamp(bottom + deltaY, y + MIN_CROP_SIZE, 1)
    : bottom;

  return { x, y, w: newRight - x, h: newBottom - y };
}

async function openClip(clip) {
  try {
    const res = await post("/api/open-clip", {
      file: clip.file,
      content_uri: clip.content_uri || "",
      display_path: clip.display_path || "",
    });
    if (res && res.ok === false) throw new Error(res.error || t("failedOpenClip"));
    clientError = "";
  } catch (e) {
    flashError(e.message);
  }
}

async function openClipsFolder(displayPath) {
  try {
    const res = await post("/api/open-folder", {
      display_path: displayPath || "Movies/ClipTool",
    });
    if (res && res.ok === false) throw new Error(res.error || t("failedOpenFolder"));
    clientError = "";
  } catch (e) {
    flashError(e.message);
  }
}

function renderClips(clips, androidMode) {
  const fileList = (androidMode ? "a:" : "d:") + clips.map((clip) =>
    [clip.file, clip.content_uri || "", clip.display_path || ""].join("|")).join(",");
  if (fileList === clipsKey) return;
  clipsKey = fileList;

  const clipsContainer = $("clips");
  clipsContainer.innerHTML = "";
  $("clipcount").textContent = clips.length ? `(${clips.length})` : "";
  if (!clips.length) {
    clipsContainer.innerHTML = `<div class="empty">${escapeHtml(t("noClips"))}</div>`;
    return;
  }

  clips.slice().reverse().forEach((clip) => {
    const clipElement = document.createElement("div");
    clipElement.className = "clip";
    if (androidMode) {
      clipElement.classList.add("androidclip");
      clipElement.setAttribute("role", "button");
      clipElement.setAttribute("tabindex", "0");
      const title = escapeHtml(clip.title || t("clipTitle"));
      const displayPath = escapeHtml(clip.display_path || "");
      clipElement.innerHTML = `<div class="clipthumb">
          <span class="playicon">&#9654;</span>
          <span class="thumbtitle">${title}</span>
        </div>
        <div class="cap"><b>${escapeHtml(t("score"))} ${escapeHtml(clip.score)}</b> &middot; ${escapeHtml(clip.rate)} msg/s<br>${escapeHtml(clip.at)}
          ${displayPath ? `<br><span class="clippath">${displayPath}</span>` : ""}</div>
        <div class="clipactions">
          <button type="button" class="smallbtn playbtn">${escapeHtml(t("playInGallery"))}</button>
          <button type="button" class="smallbtn locbtn">${escapeHtml(t("openLocation"))}</button>
        </div>`;
      clipElement.addEventListener("click", (event) => {
        if (event.target.closest(".locbtn")) {
          openClipsFolder(clip.display_path || "Movies/ClipTool");
        } else {
          openClip(clip);
        }
      });
      clipElement.addEventListener("keydown", (event) => {
        if (event.key === "Enter" || event.key === " ") {
          event.preventDefault();
          openClip(clip);
        }
      });
    } else {
      clipElement.innerHTML = `<video src="/clips/${encodeURIComponent(clip.file)}" controls preload="metadata"></video>
      <div class="cap"><b>${escapeHtml(t("score"))} ${escapeHtml(clip.score)}</b> &middot; ${escapeHtml(clip.rate)} msg/s<br>${escapeHtml(clip.at)}</div>`;
    }
    clipsContainer.appendChild(clipElement);
  });
}

function applyPlatformMode(androidMode) {
  isAndroid = androidMode;
  $("subtitlefield").hidden = androidMode;
  $("subtitlelocked").hidden = !androidMode;
  $("openfolder").hidden = !androidMode;
}

function render(state) {
  latestState = state;
  if (state.status === "starting") history.length = 0;
  $("status").textContent = statusText(state.status);
  $("status").className = `pill ${state.status}`;
  $("meta").textContent = state.title || t("metaDefault");
  $("uptime").textContent = state.uptime ? fmtUptime(state.uptime) : "";
  $("error").textContent = clientError || localizeError(state.error || state.chat_warning || "");
  $("rate").textContent = state.rate.toFixed(1);
  $("baseline").textContent = state.baseline.toFixed(1);
  $("threshold").textContent = state.threshold.toFixed(1);
  if (!sensitivityDirty && document.activeElement !== $("spikeSensitivity")) {
    setSensitivityControls(state.spike_sensitivity ?? 5);
  } else if (!sensitivityDirty) {
    $("spikeSensitivityValue").textContent = formatSensitivity($("spikeSensitivity").value);
  }
  $("messages").textContent = state.messages;
  $("scheduled").textContent = state.clips_scheduled;
  const log = $("log");
  const atBottom = log.scrollHeight - log.scrollTop - log.clientHeight < 20;
  log.textContent = state.logs.join("\n");
  if (atBottom) log.scrollTop = log.scrollHeight;
  $("copylog").disabled = !state.logs.length;
  $("start").disabled = ["starting", "live", "vod"].includes(state.status);
  $("stop").disabled = ["idle", "error", "done"].includes(state.status);

  if (state.vod_curve && state.vod_curve.length) {
    history.length = 0;
    history.push(...state.vod_curve);
  } else {
    history.push(state.rate);
    if (history.length > MAX_POINTS) history.shift();
  }
  drawSpark(state);

  applyPlatformMode(Boolean(state.android));
  renderClips(state.clips, isAndroid);

  const entered = (state.status === "live" || state.status === "vod") &&
                  state.status !== lastStatus;
  lastStatus = state.status;
  if (state.channel !== currentChannel || entered) {
    currentChannel = state.channel;
    rectDirty = false;
    previewRequested = false;
    previewImg = null;
    $("ch").textContent = state.channel || "-";
    writeRects(state.rects);
    drawPreview();
  }
  if (!rectDirty && document.activeElement?.tagName !== "INPUT") {
    writeRects(state.rects);
    if (!isAndroid && !subtitleDraft) {
      $("sublang").value = state.subtitle.language || "";
      $("suby").value = Math.round(state.subtitle.y * 100);
      $("subsize").value = state.subtitle.size;
    } else if (!isAndroid && subtitleDraft &&
               subtitleDraft.subtitle_language === (state.subtitle.language || null) &&
               subtitleDraft.subtitle_y === state.subtitle.y &&
               subtitleDraft.subtitle_size === state.subtitle.size) {
      subtitleDraft = null;
    }
    drawPreview();
  }
  subtitleOn = state.subtitle.enabled;
  $("subtogg").textContent = t(subtitleOn ? "subtitleOn" : "subtitleOff");

  if ((state.status === "live" || state.status === "vod") && !previewRequested) {
    previewRequested = true;
    loadPreview();
  }
}

async function loadPreview() {
  try {
    const res = await fetch("/api/preview", { cache: "no-store" });
    if (!res.ok) {
      previewRequested = false;
      return;
    }
    const blob = await res.blob();
    const url = URL.createObjectURL(blob);
    const img = new Image();
    img.onload = () => {
      previewImg = img;
      URL.revokeObjectURL(url);
      drawPreview();
    };
    img.onerror = () => {
      previewRequested = false;
      URL.revokeObjectURL(url);
    };
    img.src = url;
  } catch {
    previewRequested = false;
  }
}

async function post(path, body) {
  const res = await fetch(path, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body || {}),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.detail || `HTTP ${res.status}`);
  return data;
}

function updateDeviceSpecText(spec) {
  $("devicespec").textContent = isAndroid && spec
    ? t("deviceSpec", {
      ram: spec.ram_gb, version: spec.android_version, api: spec.sdk_int,
      cores: spec.cores, abi: spec.abi,
    })
    : t("deviceSpecNext");
}

function populateVideoSettings(state) {
  if (!state) return;
  const resSelect = $("vres");
  const presetSelect = $("vpreset");
  resSelect.innerHTML = "";
  presetSelect.innerHTML = "";
  const profiles = state.video_profiles || {};
  const presets = state.encoder_presets || {};
  const profileLabels = {
    "540x960": "profile540", "720x1280": "profile720", "1080x1920": "profile1080",
  };
  const presetLabels = {
    auto_mediacodec: "presetAuto", ultrafast: "presetUltra",
    veryfast: "presetVery", faster: "presetFaster",
  };
  Object.entries(profiles).forEach(([key, profile]) => {
    const option = document.createElement("option");
    option.value = key;
    option.textContent = t(profileLabels[key]) || profile.label || key;
    resSelect.appendChild(option);
  });
  Object.entries(presets).forEach(([key, preset]) => {
    const option = document.createElement("option");
    option.value = key;
    option.textContent = t(presetLabels[key]) || preset.label || key;
    presetSelect.appendChild(option);
  });
  resSelect.value = state.video_resolution || Object.keys(profiles)[0] || "";
  presetSelect.value = state.video_preset || Object.keys(presets)[0] || "";
  if (loadedDeviceSpec) updateDeviceSpecText(loadedDeviceSpec);
  else updateDeviceSpecText(null);
}

async function loadDeviceSpecIntoDialog() {
  try {
    const res = await fetch("/api/device-spec", { cache: "no-store" });
    if (!res.ok) return;
    const spec = await res.json();
    loadedDeviceSpec = spec;
    updateDeviceSpecText(spec);
    $("devicespec").dataset.loaded = "1";
  } catch {
    // /api/device-spec only exists in the Android app
  }
}

async function openVideoSettings() {
  populateVideoSettings(latestState);
  $("videoSubtitleNote").hidden = !isAndroid;
  $("sysreq").hidden = true;
  $("sysreqlink").setAttribute("aria-expanded", "false");
  if (isAndroid) {
    await loadDeviceSpecIntoDialog();
  }
  $("videosettings").showModal();
}

$("settings").onclick = () => {
  if (isAndroid && window.ClipToolAndroid && typeof window.ClipToolAndroid.openSettings === "function") {
    window.ClipToolAndroid.openSettings();
    return;
  }
  openVideoSettings();
};
$("savevideo").onclick = async () => {
  try {
    await post("/api/config", {
      video_resolution: $("vres").value,
      video_preset: $("vpreset").value,
    });
    $("videosettings").close();
    clientError = "";
  } catch (e) {
    flashError(e.message);
  }
};
$("cancelvideo").onclick = () => $("videosettings").close();
$("sysreqlink").onclick = (e) => {
  e.preventDefault();
  const panel = $("sysreq");
  const show = panel.hidden;
  panel.hidden = !show;
  $("sysreqlink").setAttribute("aria-expanded", String(show));
  if (show) panel.scrollIntoView({ block: "nearest" });
};
$("videosettings").onclick = (e) => {
  if (e.target === $("videosettings")) $("videosettings").close();
};
$("openfolder").onclick = () => openClipsFolder("Movies/ClipTool");

$("start").onclick = async () => {
  try {
    await post("/api/start", { url: $("url").value });
    clientError = "";
  } catch (e) {
    flashError(e.message);
  }
};
$("stop").onclick = () => post("/api/stop").catch((e) => flashError(e.message));
$("refresh").onclick = loadPreview;
async function saveSubtitle() {
  if (isAndroid) return;
  subtitleDraft = readSubtitle();
  try {
    await post("/api/config", subtitleDraft);
    clientError = "";
  } catch (e) {
    flashError(e.message);
  }
}

$("save").onclick = async () => {
  const rects = readRects();
  try {
    await post("/api/rect", { channel: currentChannel || "default", ...rects });
  } catch (e) {
    flashError(e.message);
    return;
  }
  rectDirty = false;
  if (subtitleDraft && !isAndroid) await saveSubtitle();
};
$("savesub").onclick = saveSubtitle;
$("spikeSensitivity").addEventListener("input", () => {
  sensitivityDirty = true;
  $("spikeSensitivityValue").textContent = formatSensitivity($("spikeSensitivity").value);
});
$("spikeSensitivity").addEventListener("change", () => {
  saveSensitivity(Number($("spikeSensitivity").value));
});
$("spikeSensitivityReset").onclick = () => {
  sensitivityDirty = true;
  setSensitivityControls(5);
  saveSensitivity(5);
};
$("subtogg").onclick = async () => {
  if (isAndroid) return;
  const next = !subtitleOn;
  subtitleOn = next;
  $("subtogg").textContent = t(subtitleOn ? "subtitleOn" : "subtitleOff");
  try {
    await post("/api/config", { subtitles: subtitleOn });
  } catch (e) {
    subtitleOn = !next;
    $("subtogg").textContent = t(subtitleOn ? "subtitleOn" : "subtitleOff");
    flashError(e.message);
  }
};
["suby", "subsize"].forEach((id) => $(id).addEventListener("input", () => {
  subtitleDraft = readSubtitle();
  drawPreview();
}));
$("sublang").addEventListener("change", () => { subtitleDraft = readSubtitle(); });
["wx", "wy", "ww", "wh", "gx", "gy", "gw", "gh"].forEach((id) => {
  $(id).addEventListener("input", () => {
    rectDirty = true;
    drawPreview();
  });
});

const previewCanvas = $("preview");
previewCanvas.addEventListener("pointerdown", (event) => {
  if (event.button !== 0) return;

  const point = canvasPoint(event, previewCanvas);
  if (!point) return;
  const rects = readRects();
  const target = cropTargetAt(point, rects, previewCanvas);
  if (!target) return;

  cropDrag = {
    ...target,
    pointerId: event.pointerId,
    startPoint: point,
    originalRect: fitCropRect(rects[target.rectName]),
  };
  previewCanvas.setPointerCapture(event.pointerId);
  previewCanvas.style.cursor = target.cursor;
  event.preventDefault();
});

previewCanvas.addEventListener("pointermove", (event) => {
  const point = canvasPoint(event, previewCanvas);
  if (!point) return;

  if (cropDrag && cropDrag.pointerId === event.pointerId) {
    const rects = readRects();
    rects[cropDrag.rectName] = draggedCropRect(cropDrag, point, previewCanvas);
    writeRects(rects);
    rectDirty = true;
    drawPreview();
    return;
  }

  const target = cropTargetAt(point, readRects(), previewCanvas);
  previewCanvas.style.cursor = target?.cursor || "default";
});

function endCropDrag(event) {
  if (!cropDrag || cropDrag.pointerId !== event.pointerId) return;
  cropDrag = null;
  previewCanvas.style.cursor = "default";
}

previewCanvas.addEventListener("pointerup", endCropDrag);
previewCanvas.addEventListener("pointercancel", endCropDrag);

const guide = $("guide");
document.querySelectorAll("[data-guide]").forEach((btn) => {
  btn.onclick = () => {
    guide.querySelectorAll("[data-panel]").forEach((panel) => {
      panel.hidden = panel.dataset.panel !== btn.dataset.guide;
    });
    guide.showModal();
  };
});
// click on the backdrop (outside the dialog box) closes it
guide.onclick = (e) => { if (e.target === guide) guide.close(); };

try {
  const shared = new URLSearchParams(window.location.search).get("share");
  if (shared) {
    setSharedUrl(shared);
    if (window.history && window.history.replaceState) {
      window.history.replaceState({}, "", window.location.pathname);
    }
  }
} catch {
  // ignore invalid share query
}

$("copylog").onclick = copyLogs;

const es = new EventSource("/api/events");
es.onmessage = (ev) => render(JSON.parse(ev.data));
