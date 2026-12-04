#!/usr/bin/env bash
set -euo pipefail

REPO="019-Mahansa/ClipTool"
ASSET="ClipTool-linux-x64.tar.gz"
BASE="https://github.com/${REPO}/releases/latest/download"
INSTALL_DIR="${CLIPTOOL_HOME:-$HOME/.local/share/cliptool}"
BIN_DIR="$HOME/.local/bin"

say() {
  printf '%s\n' "$*"
}

fail() {
  printf 'Error: %s\n' "$*" >&2
  exit 1
}

validate_install_dir() {
  [[ "$INSTALL_DIR" == "/" ]] && INSTALL_DIR=""
  INSTALL_DIR="${INSTALL_DIR%/}"
  local home="${HOME%/}"
  [[ -n "$INSTALL_DIR" && "$INSTALL_DIR" == /* ]] \
    || fail "CLIPTOOL_HOME harus path absolut."
  # never delete or replace the user's home (or an ancestor of it)
  case "$home" in
    "$INSTALL_DIR" | "$INSTALL_DIR"/*) fail "CLIPTOOL_HOME tidak boleh $INSTALL_DIR." ;;
  esac
  # only manage a directory that is (or will become) a ClipTool install
  if [[ -e "$INSTALL_DIR" && ! -f "$INSTALL_DIR/run.sh" ]]; then
    fail "$INSTALL_DIR bukan instalasi ClipTool."
  fi
}

validate_install_dir

if [[ "${1:-}" == "--uninstall" ]]; then
  rm -rf "$INSTALL_DIR"
  rm -f "$BIN_DIR/cliptool"
  say "ClipTool dihapus dari $INSTALL_DIR"
  exit 0
fi

[[ "$(uname -s)" == "Linux" ]] || fail "Installer ini hanya untuk Linux."
[[ "$(uname -m)" == "x86_64" ]] || fail "Build saat ini hanya untuk Linux x64."
command -v curl >/dev/null 2>&1 || fail "curl tidak ditemukan."
command -v tar >/dev/null 2>&1 || fail "tar tidak ditemukan."
command -v sha256sum >/dev/null 2>&1 || fail "sha256sum tidak ditemukan."

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

say "Mengunduh ClipTool..."
curl -fL --retry 3 --retry-delay 2 -o "$TMP/$ASSET" "$BASE/$ASSET" \
  || fail "Gagal mengunduh $ASSET. Pastikan release terbaru sudah tersedia."
curl -fL --retry 3 --retry-delay 2 -o "$TMP/SHA256SUMS" "$BASE/SHA256SUMS" \
  || fail "Gagal mengunduh SHA256SUMS."

(
  cd "$TMP"
  awk -v name="$ASSET" '{ file=$2; sub(/^\*/, "", file); if (file == name) print }' SHA256SUMS \
    | sha256sum -c - >/dev/null
) || fail "Checksum $ASSET tidak cocok."

mkdir -p "$TMP/extract"
tar -xzf "$TMP/$ASSET" -C "$TMP/extract"
[[ -x "$TMP/extract/ClipTool/run.sh" ]] || fail "Struktur arsip tidak dikenal."

OLD=""
if [[ -d "$INSTALL_DIR" ]]; then
  OLD="${INSTALL_DIR}.old.$$"
  mv "$INSTALL_DIR" "$OLD"
fi

mkdir -p "$(dirname "$INSTALL_DIR")"
mv "$TMP/extract/ClipTool" "$INSTALL_DIR"

if [[ -n "$OLD" ]]; then
  for item in config.json channels.json clips buffer; do
    if [[ -e "$OLD/$item" ]]; then
      mv "$OLD/$item" "$INSTALL_DIR/"
    fi
  done
  rm -rf "$OLD"
fi

chmod +x "$INSTALL_DIR/run.sh"
mkdir -p "$BIN_DIR"
cat > "$BIN_DIR/cliptool" <<EOF
#!/usr/bin/env bash
exec "$INSTALL_DIR/run.sh" "\$@"
EOF
chmod +x "$BIN_DIR/cliptool"

say ""
say "ClipTool terpasang di $INSTALL_DIR"
say "Jalankan: cliptool"

if [[ ":$PATH:" != *":$BIN_DIR:"* ]]; then
  say ""
  say "$BIN_DIR belum ada di PATH. Tambahkan baris ini ke ~/.bashrc:"
  say "  export PATH=\"\$HOME/.local/bin:\$PATH\""
fi
