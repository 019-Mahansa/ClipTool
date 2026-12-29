package io.github.mahansa.cliptool

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FfmpegRunnerArgsTest {

    @Test
    fun stripsExecutableAndResolvesRecorderPathsAgainstCwd() {
        val args = arrayOf(
            "ffmpeg", "-hide_banner", "-loglevel", "warning", "-nostdin",
            "-copyts", "-i", "https://example.com/video.m3u8",
            "-i", "https://example.com/audio.m3u8",
            "-map", "0:v:0", "-map", "1:a:0", "-c", "copy",
            "-f", "segment", "-segment_time", "2", "-reset_timestamps", "1",
            "-segment_list", "list.csv", "-segment_list_type", "csv",
            "seg_%06d.ts",
        )
        val resolved = FfmpegRunner.resolveArgs(args, "/data/cache/buffer")
        assertArrayEquals(
            arrayOf(
                "-hide_banner", "-loglevel", "warning", "-nostdin",
                "-copyts", "-i", "https://example.com/video.m3u8",
                "-i", "https://example.com/audio.m3u8",
                "-map", "0:v:0", "-map", "1:a:0", "-c", "copy",
                "-f", "segment", "-segment_time", "2", "-reset_timestamps", "1",
                "-segment_list", "/data/cache/buffer/list.csv",
                "-segment_list_type", "csv",
                "/data/cache/buffer/seg_%06d.ts",
            ),
            resolved,
        )
    }

    @Test
    fun leavesRawvideoProbeAndAbsolutePathsAlone() {
        val args = arrayOf(
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", "64x64",
            "-r", "1", "-i", "/cache/probe.yuv", "-frames:v", "1",
            "-c:v", "libx264", "-f", "null", "-",
        )
        assertArrayEquals(
            arrayOf(
                "-y", "-hide_banner", "-loglevel", "error",
                "-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", "64x64",
                "-r", "1", "-i", "/cache/probe.yuv", "-frames:v", "1",
                "-c:v", "libx264", "-f", "null", "-",
            ),
            FfmpegRunner.resolveArgs(args, "/work"),
        )

        val probe = arrayOf(
            "ffprobe", "-v", "error", "-select_streams", "v:0",
            "-show_entries", "stream=width,height", "-of", "csv=p=0",
            "/abs/seg.ts",
        )
        assertArrayEquals(
            arrayOf(
                "-v", "error", "-select_streams", "v:0",
                "-show_entries", "stream=width,height", "-of", "csv=p=0",
                "/abs/seg.ts",
            ),
            FfmpegRunner.resolveArgs(probe, "/work"),
        )
    }

    @Test
    fun resolvesRelativeFfprobeAndFfmpegOutputs() {
        val probe = arrayOf(
            "ffprobe", "-v", "error", "-select_streams", "a",
            "-show_entries", "stream=index", "-of", "csv=p=0", "seg_000000.ts",
        )
        assertArrayEquals(
            arrayOf(
                "-v", "error", "-select_streams", "a",
                "-show_entries", "stream=index", "-of", "csv=p=0",
                "/work/seg_000000.ts",
            ),
            FfmpegRunner.resolveArgs(probe, "/work"),
        )

        val render = arrayOf(
            "ffmpeg", "-y", "-f", "concat", "-safe", "0",
            "-i", "/work/concat.txt", "-filter_complex", "x",
            "-map", "[v]", "-t", "50", "-movflags", "+faststart",
            "out.mp4",
        )
        assertArrayEquals(
            arrayOf(
                "-y", "-f", "concat", "-safe", "0",
                "-i", "/work/concat.txt", "-filter_complex", "x",
                "-map", "[v]", "-t", "50", "-movflags", "+faststart",
                "/work/out.mp4",
            ),
            FfmpegRunner.resolveArgs(render, "/work"),
        )
    }

    @Test
    fun formatThrowableIncludesCauseChainAndRootTrace() {
        val root = UnsatisfiedLinkError("dlopen failed: library \"libavcodec.so\" not found")
        val wrapped = Error("FFmpegKit failed to start on brand:test.", root)
        val text = FfmpegRunner.formatThrowable(wrapped)
        assertTrue(text.contains("FFmpegKit failed to start on brand:test."))
        assertTrue(text.contains("Caused by: java.lang.UnsatisfiedLinkError: dlopen failed"))
        assertTrue(text.contains("formatThrowableIncludesCauseChainAndRootTrace"))
    }
}
