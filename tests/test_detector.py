from core.detector import SpikeDetector, find_spikes


def test_spike_triggers_above_threshold_and_respects_cooldown():
    detector = SpikeDetector(min_rate=5.0, cooldown=60.0)
    for i in range(100):
        for _ in range(5):
            detector.add(100.0 + i)
    for i in range(10):
        for _ in range(30):
            detector.add(200.0 + i)
    assert detector.check(210.0) is not None
    assert detector.check(211.0) is None


def test_no_spike_on_flat_chat():
    detector = SpikeDetector(min_rate=8.0)
    for i in range(100):
        for _ in range(3):
            detector.add(100.0 + i)
    assert detector.check(200.0) is None


def test_short_history_does_not_fake_baseline():
    detector = SpikeDetector(min_rate=8.0)
    for _ in range(10):
        detector.add(100.0)
    assert detector.snapshot(100.0)["baseline"] == 0.0


def test_baseline_adapts_to_naturally_fast_chat():
    detector = SpikeDetector(min_rate=8.0, k=3.0)
    for i in range(200):
        for _ in range(20):
            detector.add(100.0 + i)
    assert detector.check(300.0) is None
    assert detector.snapshot(300.0)["threshold"] == 60.0


def test_find_spikes_from_video_offsets():
    offsets = []
    for i in range(100):
        offsets += [float(100 + i)] * 3
    for i in range(10):
        offsets += [float(200 + i)] * 30
    hits = find_spikes(offsets, min_rate=5.0, cooldown=60.0)
    assert len(hits) == 1
    assert 200.0 <= hits[0][0] <= 210.0
    assert hits[0][1] > 5.0


def test_sensitivity_mapping_scales_threshold_and_keeps_default():
    from core.detector import (
        DEFAULT_SENSITIVITY, parse_sensitivity, sensitivity_params,
    )

    assert sensitivity_params(DEFAULT_SENSITIVITY) == (3.0, 8.0)
    low_k, low_min = sensitivity_params(2.0)
    high_k, high_min = sensitivity_params(9.0)
    assert low_k > 3.0 and low_min > 8.0
    assert high_k < 3.0 and high_min < 8.0
    assert max(low_k * 20, low_min) > max(3.0 * 20, 8.0)
    assert max(high_k * 20, high_min) < max(3.0 * 20, 8.0)


def test_parse_sensitivity_clamps_and_rejects_invalid():
    import math
    import pytest
    from core.detector import parse_sensitivity

    assert parse_sensitivity(0) == 1.0
    assert parse_sensitivity(99) == 10.0
    assert parse_sensitivity("6.5") == 6.5
    for bad in (True, "abc", None, math.nan, math.inf):
        with pytest.raises(ValueError, match="invalid spike sensitivity"):
            parse_sensitivity(bad)
