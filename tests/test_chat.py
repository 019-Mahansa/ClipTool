import sys
import threading
import time
import types
from pathlib import Path

import pytest

import core.chat as chat
from core.chat import ChatWatcher, _feed, _read_from, parse_messages


def test_read_from_recovers_when_file_shrinks(tmp_path):
    path = tmp_path / "chat.live_chat.json.part"
    path.write_bytes(b"0123456789")
    chunk, offset = _read_from(path, 20)
    assert chunk == b"0123456789"
    assert offset == 10


def test_read_from_reads_only_new_bytes(tmp_path):
    path = tmp_path / "chat.live_chat.json.part"
    path.write_bytes(b"abcde")
    chunk, offset = _read_from(path, 2)
    assert chunk == b"cde"
    assert offset == 5


def test_feed_keeps_partial_line_until_complete():
    line = b'{"videoOffsetTimeMsec":"12000","addChatItemAction":{}}\n'
    offsets, buf = _feed(b"", line[:20])
    assert offsets == []
    assert buf == line[:20]
    offsets, buf = _feed(buf, line[20:])
    assert offsets == [12.0]
    assert buf == b""


def test_chat_watcher_not_alive_before_start(tmp_path):
    watcher = ChatWatcher("https://example.com", tmp_path, lambda t: None,
                          threading.Event())
    assert watcher.alive() is False


def test_parse_messages_ignores_tickers_and_viewers():
    lines = [
        b'{"videoOffsetTimeMsec":"12000","replayChatItemAction":{"actions":[{"addChatItemAction":'
        b'{"item":{"liveChatTextMessageRenderer":{}}}}]}}',
        b'{"videoOffsetTimeMsec":"13000","replayChatItemAction":{"actions":[{"addLiveChatTickerItemAction":{}}]}}',
        b'{"videoOffsetTimeMsec":"14000","replayChatItemAction":{"actions":[{"addChatItemAction":'
        b'{"item":{"liveChatPaidMessageRenderer":{}}}}]}}',
        b'',
        b'not json',
    ]
    assert parse_messages(lines) == [12.0, 14.0]


def test_parse_messages_empty():
    assert parse_messages([]) == []


def test_parse_messages_replay_nested_offset():
    lines = [
        b'{"replayChatItemAction":{"videoOffsetTimeMsec":"12345000","actions":['
        b'{"addChatItemAction":{"item":{"liveChatTextMessageRenderer":{}}}}]}}',
        b'{"replayChatItemAction":{"videoOffsetTimeMsec":"isLive","actions":['
        b'{"addChatItemAction":{"item":{"liveChatTextMessageRenderer":{}}}}]}}',
    ]
    assert parse_messages(lines) == [12345.0]


def test_file_logger_aborts_before_writing_when_cancelled(tmp_path):
    log_path = tmp_path / "chat.log"
    with log_path.open("w", encoding="utf-8") as handle:
        logger = chat._FileLogger(handle, lambda: True)
        with pytest.raises(chat._YtDlpCancelled):
            logger.debug("should not be written")
    assert log_path.read_text(encoding="utf-8") == ""


def test_chat_watcher_inprocess_uses_private_workdir(tmp_path, monkeypatch):
    monkeypatch.setenv("CLIPTOOL_YTDLP_INPROCESS", "1")
    stop = threading.Event()
    line = b'{"videoOffsetTimeMsec":"12000","addChatItemAction":{}}\n'
    observed_dirs = []

    class FakeYDL:
        def __init__(self, opts):
            self.opts = opts

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def download(self, urls):
            workdir = Path(self.opts["outtmpl"]).parent
            observed_dirs.append(workdir)
            (workdir / "chat.live_chat.json.part").write_bytes(line)
            while True:
                try:
                    self.opts["logger"].debug("poll")
                except chat._YtDlpCancelled:
                    return
                time.sleep(0.02)

    monkeypatch.setitem(sys.modules, "yt_dlp",
                        types.SimpleNamespace(YoutubeDL=FakeYDL))
    watcher = ChatWatcher("https://example.com/v", tmp_path, lambda t: None, stop)
    watcher.start()
    try:
        deadline = time.time() + 3
        while time.time() < deadline and not watcher.started:
            time.sleep(0.02)
        assert watcher.started
        assert observed_dirs and observed_dirs[0].parent == tmp_path
        assert not (tmp_path / "chat.live_chat.json").exists()
        stop.set()
        watcher.join(timeout=3)
        assert not watcher.is_alive()
        assert not list(tmp_path.glob(".chat-watch-*"))
    finally:
        stop.set()
        if watcher.is_alive():
            watcher.join(timeout=1)
