#!/usr/bin/env bash
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$HERE"
export PATH="$HERE/bin:$PATH"

PY="$HERE/python/bin/python3"
if [[ ! -x "$PY" ]]; then
  echo "Python runtime tidak ditemukan. Ekstrak ulang arsip ClipTool." >&2
  exit 1
fi

open_browser() {
  if command -v curl >/dev/null 2>&1; then
    for _ in $(seq 1 60); do
      if curl -fsS "http://127.0.0.1:8765/" >/dev/null 2>&1; then
        break
      fi
      sleep 1
    done
  else
    sleep 5
  fi
  if command -v xdg-open >/dev/null 2>&1; then
    xdg-open "http://127.0.0.1:8765" >/dev/null 2>&1 || true
  fi
}

if [[ "${1:-}" != "--no-browser" ]]; then
  open_browser &
fi

exec "$PY" -m uvicorn app:app --host 127.0.0.1 --port 8765
