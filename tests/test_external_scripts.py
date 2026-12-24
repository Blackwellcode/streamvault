"""Scripts and styles from a CDN are pinned to one version and hash."""

import re
import unittest
from pathlib import Path

TEMPLATES = Path(__file__).resolve().parents[1] / "WEBUI" / "templates"
TAG = re.compile(r"<(?:script|link)\b[^>]*\b(?:src|href)=\"(https://(?:cdn\.jsdelivr\.net|cdnjs\.cloudflare\.com)[^\"]*)\"[^>]*>")
DYNAMIC = re.compile(r"(\w+)\.src = '(https://[^']+)'")
EXACT_VERSION = re.compile(r"[@/]\d+\.\d+\.\d+/")


class ExternalScriptTests(unittest.TestCase):
    def test_cdn_tags_are_pinned_and_hashed(self):
        found = 0
        for path in sorted(TEMPLATES.rglob("*.html")):
            for match in TAG.finditer(path.read_text(encoding="utf-8")):
                found += 1
                with self.subTest(template=path.name, url=match.group(1)):
                    self.assertRegex(match.group(1), EXACT_VERSION)
                    self.assertRegex(match.group(0), r'integrity="sha384-[A-Za-z0-9+/]{64}"')
                    self.assertIn('crossorigin="anonymous"', match.group(0))
        self.assertGreater(found, 0)

    def test_scripts_added_by_javascript_are_pinned_and_hashed(self):
        for path in sorted(TEMPLATES.rglob("*.html")):
            text = path.read_text(encoding="utf-8")
            for name, url in DYNAMIC.findall(text):
                with self.subTest(template=path.name, url=url):
                    self.assertRegex(url, EXACT_VERSION)
                    self.assertIn(f"{name}.integrity = 'sha384-", text)
                    self.assertIn(f"{name}.crossOrigin = 'anonymous'", text)


if __name__ == "__main__":
    unittest.main()
