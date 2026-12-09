const $ = (id) => document.getElementById(id);
if (!$("suby") && $("subx")) $("subx").id = "suby";
const history = [];
const MAX_POINTS = 180;
const CROP_HANDLE_SIZE = 10;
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
let clientError = "";

function flashError(message) {
  clientError = message;
  $("error").textContent = message;
  setTimeout(() => { if (clientError === message) clientError = ""; }, 5000);
}

function fmtUptime(sec) {
  const h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
  return [h, m, s].map((v) => String(v).padStart(2, "0")).join(":");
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
  ctx.fillText("Subtitle", w / 2, y + size / 3);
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

function renderClips(clips) {
  const fileList = clips.map((clip) => clip.file).join("|");
  if (fileList === clipsKey) return;
  clipsKey = fileList;

  const clipsContainer = $("clips");
  clipsContainer.innerHTML = "";
  $("clipcount").textContent = clips.length ? `(${clips.length})` : "";
  if (!clips.length) {
    clipsContainer.innerHTML = '<div class="empty">No clips yet.</div>';
    return;
  }

  clips.slice().reverse().forEach((clip) => {
    const clipElement = document.createElement("div");
    clipElement.className = "clip";
    clipElement.innerHTML = `<video src="/clips/${encodeURIComponent(clip.file)}" controls preload="metadata"></video>
      <div class="cap"><b>score ${clip.score}</b> &middot; ${clip.rate} msg/s<br>${clip.at}</div>`;
    clipsContainer.appendChild(clipElement);
  });
}

function render(state) {
  if (state.status === "starting") history.length = 0;
  $("status").textContent = state.status;
  $("status").className = `pill ${state.status}`;
  $("meta").textContent = state.title || "Paste a YouTube live URL then Start";
  $("uptime").textContent = state.uptime ? fmtUptime(state.uptime) : "";
  $("error").textContent = clientError || state.error || state.chat_warning || "";
  $("rate").textContent = state.rate.toFixed(1);
  $("baseline").textContent = state.baseline.toFixed(1);
  $("threshold").textContent = state.threshold.toFixed(1);
  $("messages").textContent = state.messages;
  $("scheduled").textContent = state.clips_scheduled;
  const log = $("log");
  const atBottom = log.scrollHeight - log.scrollTop - log.clientHeight < 20;
  log.textContent = state.logs.join("\n");
  if (atBottom) log.scrollTop = log.scrollHeight;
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

  renderClips(state.clips);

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
    if (!subtitleDraft) {
      $("sublang").value = state.subtitle.language || "";
      $("suby").value = Math.round(state.subtitle.y * 100);
      $("subsize").value = state.subtitle.size;
    } else if (subtitleDraft.subtitle_language === (state.subtitle.language || null) &&
               subtitleDraft.subtitle_y === state.subtitle.y &&
               subtitleDraft.subtitle_size === state.subtitle.size) {
      subtitleDraft = null;
    }
    drawPreview();
  }
  subtitleOn = state.subtitle.enabled;
  $("subtogg").textContent = `Subtitle: ${subtitleOn ? "ON" : "OFF"}`;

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
  if (subtitleDraft) await saveSubtitle();
};
$("savesub").onclick = saveSubtitle;
$("subtogg").onclick = async () => {
  const next = !subtitleOn;
  subtitleOn = next;
  $("subtogg").textContent = `Subtitle: ${subtitleOn ? "ON" : "OFF"}`;
  try {
    await post("/api/config", { subtitles: subtitleOn });
  } catch (e) {
    subtitleOn = !next;
    $("subtogg").textContent = `Subtitle: ${subtitleOn ? "ON" : "OFF"}`;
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

const es = new EventSource("/api/events");
es.onmessage = (ev) => render(JSON.parse(ev.data));
