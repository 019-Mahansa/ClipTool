"""Local ClipTool dashboard for YouTube live clipping."""
from __future__ import annotations

import asyncio
import json
import subprocess
import urllib.request
from pathlib import Path

from fastapi import FastAPI, HTTPException
from fastapi.responses import FileResponse, Response, StreamingResponse
from fastapi.staticfiles import StaticFiles

from core.manager import Manager

ROOT = Path(__file__).resolve().parent
STATIC = ROOT / "static"
manager = Manager(ROOT)

app = FastAPI(title="ClipTool")
app.mount("/static", StaticFiles(directory=STATIC), name="static")


@app.get("/")
def index():
    return FileResponse(STATIC / "index.html", headers={"Cache-Control": "no-store"})


@app.get("/api/state")
def state():
    return manager.state()


@app.get("/api/events")
async def events():
    async def gen():
        while True:
            yield f"data: {json.dumps(manager.state())}\n\n"
            await asyncio.sleep(1)

    return StreamingResponse(gen(), media_type="text/event-stream")


@app.post("/api/start")
def start(body: dict):
    result = manager.start(str(body.get("url", "")))
    if not result.get("ok"):
        raise HTTPException(400, result.get("error", "cannot start"))
    return result


@app.post("/api/stop")
def stop():
    return manager.stop()


@app.post("/api/rect")
def save_rect(body: dict):
    try:
        manager.save_rects(str(body.get("channel", "")), body.get("webcam", {}),
                           body.get("gameplay", {}))
    except (TypeError, ValueError) as exc:
        raise HTTPException(400, f"invalid crop: {exc}")
    return {"ok": True}


@app.post("/api/config")
def save_config(body: dict):
    try:
        manager.save_config(body)
    except (TypeError, ValueError) as exc:
        raise HTTPException(400, f"invalid config: {exc}")
    return {"ok": True}


@app.get("/api/preview")
def preview():
    segment = manager.recorder.latest_segment()
    if segment:
        try:
            res = subprocess.run(
                ["ffmpeg", "-hide_banner", "-loglevel", "error", "-i", str(segment),
                 "-frames:v", "1", "-vf", "scale=640:-2", "-f", "image2pipe",
                 "-vcodec", "mjpeg", "-"],
                capture_output=True, timeout=30)
        except (OSError, subprocess.TimeoutExpired):
            res = None
        if res and res.stdout:
            return Response(res.stdout, media_type="image/jpeg",
                            headers={"Cache-Control": "no-store"})
    if manager.thumbnail:
        # shortcut: replay preview is the video thumbnail, not a frame at a chosen time
        try:
            with urllib.request.urlopen(manager.thumbnail, timeout=15) as resp:
                data = resp.read()
            if data:
                return Response(data, media_type="image/jpeg",
                                headers={"Cache-Control": "no-store"})
        except OSError:
            pass
    if segment:
        raise HTTPException(500, "failed to grab frame")
    raise HTTPException(404, "no frame yet")


@app.get("/clips/{name}")
def clip(name: str):
    path = (manager.clips_dir / name).resolve()
    if path.parent != manager.clips_dir.resolve() or not path.exists():
        raise HTTPException(404, "clip not found")
    return FileResponse(path, media_type="video/mp4")
