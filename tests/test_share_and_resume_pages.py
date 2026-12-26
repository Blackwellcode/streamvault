"""Share links, resume positions, chat polling and passwords in the page scripts."""

from __future__ import annotations

import json
import re
import unittest
from pathlib import Path
from unittest import mock

try:
    from test_app_api import AppApiBase
    from test_webui_frontend import require_node, run_node
except ImportError:  # run as tests.test_share_and_resume_pages
    from tests.test_app_api import AppApiBase
    from tests.test_webui_frontend import require_node, run_node

WEBUI = Path(__file__).resolve().parents[1] / "WEBUI"
TEMPLATES = WEBUI / "templates"
SHARE_PAGES = ("clip_editor.html", "files.html", "mobile_player.html", "vod.html")


def template(name: str) -> str:
    return (TEMPLATES / name).read_text(encoding="utf-8")


class ShareLinkTest(unittest.TestCase):
    def test_every_page_with_a_share_button_loads_the_helper_and_reads_link(self):
        for name in SHARE_PAGES:
            with self.subTest(template=name):
                source = template(name)
                self.assertIn("filename='share_link.js'", source)
                self.assertIn("window.svCopyLink(data.link", source)
                # /share answers with "link"; "url" never existed there.
                self.assertNotIn("data.url", source)

    def _copy(self, clipboard: str) -> dict:
        script = (WEBUI / "static" / "share_link.js").read_text(encoding="utf-8")
        return json.loads(run_node(f"""
            const shown = [], copied = [];
            const window = {{ prompt: (label, link) => shown.push([label, link]) }};
            Object.defineProperty(globalThis, 'navigator', {{ value: {clipboard}, configurable: true }});
            console.info = () => {{}};
            {script}
            window.svCopyLink('http://nas.local/s/abc', 'Copy this link:')
              .then(ok => process.stdout.write(JSON.stringify({{ ok, shown, copied }})));
        """))

    def test_link_is_copied_on_a_secure_page(self):
        require_node(self)
        result = self._copy("{ clipboard: { writeText: async text => { copied.push(text); } } }")
        self.assertEqual(result, {"ok": True, "shown": [], "copied": ["http://nas.local/s/abc"]})

    def test_link_is_shown_when_the_browser_has_no_clipboard(self):
        require_node(self)
        result = self._copy("{}")
        self.assertEqual(result, {"ok": False, "shown": [["Copy this link:", "http://nas.local/s/abc"]], "copied": []})


class PageScriptTest(unittest.TestCase):
    def test_players_resume_from_the_stored_position(self):
        self.assertIn("parseFloat(tParam || localStorage.getItem(key))", template("vod.html"))
        self.assertIn("parseFloat(localStorage.getItem(vodPositionKey)", template("mobile_player.html"))

    def test_mobile_chat_keeps_a_single_polling_chain(self):
        require_node(self)
        source = template("mobile_player.html")
        start = source.index("    let chatTimer = 0;")
        end = source.index("    async function pollChat() {")
        result = json.loads(run_node(f"""
            let polls = 0, waiting = new Map(), id = 0;
            const window = {{
              setTimeout: fn => {{ waiting.set(++id, fn); return id; }},
              clearTimeout: key => waiting.delete(key),
            }};
            const chatUrl = '/chat', isLive = false, video = {{ paused: false }};
            async function pollChat() {{ polls++; await null; }}
            {source[start:end]}
            (async () => {{
              await Promise.all([updateChat(), updateChat(), updateChat()]);
              const afterBurst = [polls, waiting.size];
              await updateChat();
              process.stdout.write(JSON.stringify([afterBurst, [polls, waiting.size]]));
            }})();
        """))
        self.assertEqual(result, [[1, 1], [2, 1]])

    def test_passwords_are_sent_as_typed(self):
        source = template("admin_users.html")
        for field in ("add-user-pass", "edit-user-pass"):
            with self.subTest(field=field):
                self.assertRegex(source, rf"getElementById\('{field}'\)\.value,")


class RenderedPageTest(AppApiBase):
    def test_mobile_channel_tabs_keep_a_search_with_special_characters(self):
        (self.base / "lunarlab" / "lunarlab_yt_2026-01-02_20-00-00.mp4").write_bytes(b"\0" * 64)
        page = self.admin().get(
            "/streamer/lunarlab?q=rock%26roll%231",
            headers={"User-Agent": "Mozilla/5.0 (Linux; Android 14; Pixel 8) Mobile Safari/537.36"},
        ).get_data(as_text=True)
        links = re.findall(r'href="\?type=(?:vod|clip)&(?:amp;)?q=([^&"]*)&', page)
        self.assertEqual(links, ["rock%26roll%231"] * 2)

    def test_a_live_channel_is_not_shown_as_offline(self):
        for live, label, other in ((True, "ON AIR", "OFFLINE"), (False, "OFFLINE", "ON AIR")):
            with self.subTest(live=live), \
                    mock.patch.object(self.webui, "twitch_login_from_sources", return_value="lunarlab"), \
                    mock.patch.object(self.webui.twitch_api, "get_stream", return_value={"is_live": live}):
                page = self.admin().get("/streamer/lunarlab").get_data(as_text=True)
                self.assertIn(label, page)
                self.assertNotIn(other, page)

    def test_a_clip_does_not_wait_for_chat(self):
        (self.base / "lunarlab" / "clips" / "clip.mp4").write_bytes(b"\0" * 64)
        page = self.admin().get(
            "/clip/lunarlab/clip.mp4",
            headers={"User-Agent": "Mozilla/5.0 (Linux; Android 14; Pixel 8) Mobile Safari/537.36"},
        ).get_data(as_text=True)
        self.assertIn('const chatUrl = "";', page)
        self.assertNotIn("Loading chat", page)

    def test_only_administrators_open_internal_folders(self):
        """BASE_DIR also holds "files", "data" and others; they are not channels."""
        for folder in ("files", "data"):
            (self.base / folder).mkdir(exist_ok=True)
            (self.base / folder / "internal.mp4").write_bytes(b"\0" * 64)
        for folder in ("files", "data", "Files"):
            for url in (f"/api/app/channels/{folder}/vods", f"/media/{folder}/internal.mp4",
                        f"/vod/{folder}/internal.mp4", f"/streamer/{folder}"):
                with self.subTest(url=url):
                    response = self.client("anna").get(url)
                    self.addCleanup(response.close)
                    self.assertIn(response.status_code, (403, 404))
        self.assertEqual(self.client("anna").get("/api/app/channels/lunarlab/vods").status_code, 200)

    def test_other_spellings_do_not_open_internal_folders(self):
        """The archive lookup also tries a name without its trailing underscore."""
        for folder in ("files", "data"):
            (self.base / folder).mkdir(exist_ok=True)
            (self.base / folder / "internal.mp4").write_bytes(b"\0" * 64)
            thumbs = Path(self.webui.config.THUMB_ROOT) / folder
            thumbs.mkdir(parents=True, exist_ok=True)
            (thumbs / "internal.jpg").write_bytes(b"internal picture")
        for name in ("files_", "files__", "Files_", "@files_", "data_"):
            for url in (f"/media/{name}/internal.mp4", f"/vod/{name}/internal.mp4",
                        f"/download/{name}/internal.mp4", f"/thumb/{name}/internal.mp4"):
                with self.subTest(url=url):
                    response = self.client("anna").get(url)
                    self.addCleanup(response.close)
                    if url.startswith("/thumb/"):  # the same placeholder as for any unknown name
                        self.assertEqual(response.mimetype, "image/svg+xml")
                    else:
                        self.assertNotIn(response.status_code, (200, 206))
                    self.assertNotIn(b"internal picture", response.get_data())
                    self.assertNotIn("X-Accel-Redirect", response.headers)

    def test_a_channel_named_like_an_internal_folder_opens_only_its_own_files(self):
        for folder, name in (("data", "internal.mp4"), ("data_", "own.mp4")):
            (self.base / folder).mkdir(exist_ok=True)
            (self.base / folder / name).write_bytes(b"\0" * 64)
        conf = {"name": "data_", "archive_name": "data_"}
        with self.webui.app.test_request_context("/"), \
                mock.patch.object(self.webui.database, "get_channel_config",
                                  side_effect=lambda name: conf if name == "data_" else None), \
                mock.patch.object(self.webui.database, "channels_for_archive",
                                  side_effect=lambda name: [conf] if name == "data_" else []):
            for name in ("data", "data_"):
                with self.subTest(name=name):
                    self.assertIsNone(self.webui.resolve_media_path(name, "internal.mp4", "vod"))
                    self.assertIsNotNone(self.webui.resolve_media_path(name, "own.mp4", "vod"))

    def test_a_channel_may_share_its_name_with_an_internal_folder(self):
        with self.webui.app.test_request_context("/"), \
                mock.patch.object(self.webui.database, "channels_for_archive", return_value=[{"name": "docs"}]):
            self.assertFalse(self.webui._is_internal_folder("docs"))

    def test_login_log_offers_unban_for_a_banned_network(self):
        # IPv6 addresses are banned as a /64 network, the log shows the single address.
        address = "2001:db8:1:2::5"
        key = self.webui.login_rate_key(address)
        self.assertNotEqual(key, address)
        with self.webui.app.test_request_context("/"):
            source = template("admin.html")
            start = source.index("{% set ban_key")
            end = source.index("{% endif %}", start) + len("{% endif %}")
            snippet = self.webui.app.jinja_env.from_string(source[start:end])
            context = {"log": {"ip": address}, "login_rate_key": self.webui.login_rate_key,
                       "csrf_token": lambda: "t"}
            banned = snippet.render(bans={key: {}}, **context)
            free = snippet.render(bans={}, **context)
        self.assertIn("/unban", banned)
        self.assertNotIn("data-confirm", banned)
        self.assertIn("data-confirm=", free)
        self.assertNotIn("/unban", free)


if __name__ == "__main__":
    unittest.main()
