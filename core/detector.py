"""Detect live chat rate spikes. No I/O so it is easy to test."""
from __future__ import annotations

import statistics
from collections import Counter, deque


class SpikeDetector:
    def __init__(self, window: float = 10.0, baseline_window: float = 300.0,
                 k: float = 3.0, min_rate: float = 8.0, cooldown: float = 60.0):
        self.window = window
        self.baseline_window = baseline_window
        self.k = k
        self.min_rate = min_rate
        self.cooldown = cooldown
        self._ticks: deque[tuple[float, int]] = deque()
        self.last_spike: float | None = None

    def add(self, now: float, count: int = 1) -> None:
        self._ticks.append((now, count))
        cutoff = now - self.baseline_window
        while self._ticks and self._ticks[0][0] < cutoff:
            self._ticks.popleft()

    def rate(self, now: float) -> float:
        window_start = now - self.window
        total = sum(
            count
            for timestamp, count in self._ticks
            if timestamp >= window_start
        )
        return total / self.window

    def baseline(self, now: float) -> float:
        baseline_start = now - self.baseline_window
        baseline_end = now - self.window
        bucket_count = max(int((baseline_end - baseline_start) // self.window), 0)
        if bucket_count < 6:
            return 0.0

        bucket_counts = [0] * bucket_count
        for timestamp, message_count in self._ticks:
            if baseline_start <= timestamp < baseline_end:
                bucket_index = int((timestamp - baseline_start) // self.window)
                bucket_index = min(bucket_index, bucket_count - 1)
                bucket_counts[bucket_index] += message_count

        return statistics.median(count / self.window for count in bucket_counts)

    def threshold(self, baseline: float) -> float:
        return max(self.k * baseline, self.min_rate)

    def check(self, now: float) -> tuple[float, float] | None:
        rate = self.rate(now)
        base = self.baseline(now)
        if rate < self.threshold(base):
            return None
        if self.last_spike is not None and now - self.last_spike < self.cooldown:
            return None
        self.last_spike = now
        return rate, base

    def snapshot(self, now: float) -> dict:
        base = self.baseline(now)
        return {
            "rate": round(self.rate(now), 2),
            "baseline": round(base, 2),
            "threshold": round(self.threshold(base), 2),
            "last_spike": self.last_spike,
        }


def find_spikes(
    offsets: list[float], **detector_options
) -> list[tuple[float, float, float]]:
    """Return replay spikes as (video second, message rate, baseline rate)."""
    detector = SpikeDetector(**detector_options)
    messages_by_second = Counter(int(offset) for offset in offsets)
    spikes = []

    for video_second in sorted(messages_by_second):
        detector.add(video_second, messages_by_second[video_second])
        spike = detector.check(video_second)
        if spike:
            spikes.append((float(video_second), *spike))

    return spikes
