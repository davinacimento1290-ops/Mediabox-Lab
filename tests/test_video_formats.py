import unittest

from mediabox_video_formats import build_filter_complex, resolve_format


class VideoFormatTests(unittest.TestCase):
    def test_platform_dimensions_at_full_hd(self):
        expected = {
            "shorts": (1080, 1920, "9:16"),
            "reels": (1080, 1920, "9:16"),
            "tiktok": (1080, 1920, "9:16"),
            "instagram_feed": (1080, 1350, "4:5"),
            "instagram_square": (1080, 1080, "1:1"),
            "youtube": (1920, 1080, "16:9"),
        }
        for preset, dimensions in expected.items():
            with self.subTest(preset=preset):
                profile = resolve_format(preset, "auto", "fit", "1080")
                self.assertEqual((profile.width, profile.height, profile.ratio), dimensions)

    def test_fit_mode_preserves_full_frame_without_crop(self):
        profile = resolve_format("shorts", "auto", "fit", "1080")
        graph = build_filter_complex(profile, ["eq=contrast=1.1"])
        self.assertIn("force_original_aspect_ratio=decrease", graph)
        self.assertIn("pad=1080:1920", graph)
        self.assertNotIn("crop=", graph)

    def test_blurred_background_uses_full_frame_foreground(self):
        profile = resolve_format("reels", "auto", "blur", "1080")
        graph = build_filter_complex(profile, [])
        self.assertIn("split=2", graph)
        self.assertIn("gblur=sigma=24", graph)
        self.assertIn("force_original_aspect_ratio=decrease", graph)
        self.assertIn("overlay=", graph)

    def test_fill_mode_is_the_only_crop_mode(self):
        profile = resolve_format("tiktok", "auto", "fill", "1080")
        graph = build_filter_complex(profile, [])
        self.assertIn("force_original_aspect_ratio=increase", graph)
        self.assertIn("crop=1080:1920", graph)

    def test_feed_ratio_override_and_720p(self):
        profile = resolve_format("instagram_feed", "1:1", "fit", "720")
        self.assertEqual((profile.width, profile.height), (720, 720))


    def test_ffmpeg_accepts_each_framing_graph(self):
        import shutil
        import subprocess

        ffmpeg = shutil.which("ffmpeg")
        if not ffmpeg:
            self.skipTest("FFmpeg is not installed in this runner.")
        for mode in ("fit", "blur", "fill"):
            with self.subTest(mode=mode):
                profile = resolve_format("shorts", "auto", mode, "480")
                graph = build_filter_complex(profile, ["eq=contrast=1.0"])
                command = [
                    ffmpeg, "-hide_banner", "-loglevel", "error",
                    "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24:duration=0.2",
                    "-filter_complex_threads", "1",
                    "-filter_complex", graph, "-map", "[vout]",
                    "-frames:v", "1", "-f", "null", "-"
                ]
                result = subprocess.run(command, capture_output=True, text=True, timeout=30)
                self.assertEqual(result.returncode, 0, result.stderr)

    def test_invalid_preset_or_framing_is_rejected(self):
        with self.assertRaises(ValueError):
            resolve_format("unknown", "auto", "fit", "1080")
        with self.assertRaises(ValueError):
            resolve_format("shorts", "auto", "stretch", "1080")


if __name__ == "__main__":
    unittest.main()
