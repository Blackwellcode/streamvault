"""The version is written in four places; a release must not leave one behind."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def first_match(path, pattern):
    match = re.search(pattern, (ROOT / path).read_text(encoding="utf-8"), re.MULTILINE)
    return match.group(1) if match else None


class VersionTests(unittest.TestCase):
    def test_every_version_matches_the_changelog(self):
        released = first_match("CHANGELOG.md", r"^## \[(\d+\.\d+\.\d+)\]")
        self.assertIsNotNone(released)
        gradle = r'gradleProperty\("appVersion"\)\.getOrElse\("([^"]+)"\)'
        for path, pattern in (
            ("pyproject.toml", r'^version = "([^"]+)"'),
            ("apps/android/app/build.gradle.kts", gradle),
            ("apps/desktop/build.gradle.kts", gradle),
        ):
            with self.subTest(file=path):
                self.assertEqual(first_match(path, pattern), released)


if __name__ == "__main__":
    unittest.main()
