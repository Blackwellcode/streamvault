<div align="center">

# StreamVault

**Self-hosted recorder and archive for Twitch and YouTube live streams, with chat replay.**

[![CI](https://github.com/Blackwellcode/streamvault/actions/workflows/ci.yml/badge.svg)](https://github.com/Blackwellcode/streamvault/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Python 3.10+](https://img.shields.io/badge/python-3.10%2B-blue.svg)](pyproject.toml)
[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20me%20a%20coffee-blackwellcode-FFDD00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/blackwellcode)

![VOD player with chat replay](docs/screenshots/vod_player.png)

</div>

StreamVault watches the channels you choose, records every broadcast with
Streamlink and FFmpeg, archives the chat alongside it, and serves both through
a web interface where you can replay a stream with its chat, cut clips and
manage who may watch what. It runs on a single Linux server; video delivery is
handed to Nginx so the Python process stays small.

Watch in any browser, in the **Android app** or in the **Windows app**.

| | Get it |
| :--- | :--- |
| **Server** (Linux or Docker) | [Install in a few minutes](#quick-start) |
| **Android app** (Android 10+) | [`StreamVault-Android.apk`](https://github.com/Blackwellcode/streamvault/releases/latest) · [Guide](docs/APPS.md#android-app) |
| **Windows app** (Windows 10/11) | [`StreamVault-Windows-Setup.exe`](https://github.com/Blackwellcode/streamvault/releases/latest) · [Guide](docs/APPS.md#windows-app) |
| **iPhone / iPad** | No app: use the web interface, [added to the Home Screen](docs/APPS.md#iphone-and-ipad) |

## Quick start

### Try the demo locally

You can look around without recording anything. `scripts/demo_seed.py`
renders a few short sample recordings with chat (FFmpeg test sources, no
third-party content) into an empty directory:

```bash
git clone https://github.com/Blackwellcode/streamvault.git && cd streamvault
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements.txt
python scripts/demo_seed.py --base-dir ./demo-data
VOD_BASE_DIR=./demo-data VOD_USE_X_ACCEL=false VOD_SECURE_COOKIES=false \
VOD_USER=demo VOD_PASS='choose-a-password' \
VOD_SECRET_KEY="$(python3 -c 'import secrets; print(secrets.token_hex(32))')" \
python -m WEBUI.webui --host 127.0.0.1 --port 8080
```

Requires FFmpeg on the `PATH`. Open `http://127.0.0.1:8080` and sign in with
the `VOD_USER` and `VOD_PASS` values from the command.

### Install on a server (Ubuntu 22.04+ / Debian 12+)

```bash
git clone https://github.com/Blackwellcode/streamvault.git /tmp/streamvault
cd /tmp/streamvault && sudo ./install.sh
```

The installer sets up FFmpeg, Nginx and a Python environment, creates the
`streamvault` service user, registers the systemd services and generates an
admin password (user `vaultadmin`; read it with
`sudo grep '^VOD_PASS=' /etc/streamvault/env`). Afterwards manage the
installation with:

```bash
streamvault status         # services, health, RAM disk
streamvault logs all       # follow all service logs
sudo streamvault restart   # restart services
sudo streamvault update    # pull updates, upgrade dependencies, restart
sudo streamvault config    # edit /etc/streamvault/env
```

### Docker, one command

```bash
curl -fsSLO https://raw.githubusercontent.com/Blackwellcode/streamvault/main/install-docker.sh
bash install-docker.sh
```

The script uses the published image, creates `~/streamvault` with a random
password and secret key, starts the container and prints the address and how to
read the password. Running it again keeps your data.

### Docker image without the script

No clone and no configuration needed (Docker Compose 2.24 or newer):

```bash
curl -fsSLO https://raw.githubusercontent.com/Blackwellcode/streamvault/main/docker-compose.image.yml
docker compose -f docker-compose.image.yml up -d
docker exec streamvault cat /app/config/password
```

Open `http://localhost:8090` and sign in as `vaultadmin` with the password from
the last command. Recordings are stored in `./data`, which must belong to user
ID 1000 or the ID set as `APP_UID`. Settings go into a `.env` file next to the
compose file. Backup, moving existing data, a reverse proxy and resetting a
lost password: [INSTALL.md](INSTALL.md#published-image-without-the-script).

### Docker Compose, built from source

```bash
git clone https://github.com/Blackwellcode/streamvault.git
cd streamvault
cp .env.example .env
python3 -c "import secrets; print('VOD_PASS=' + secrets.token_urlsafe(24))"
python3 -c "import secrets; print('VOD_SECRET_KEY=' + secrets.token_hex(32))"
# put both values and VOD_USER (not "admin") into .env, then:
docker compose up -d --build
```

The UI is served on `http://localhost:8090`. Recordings, the database and
caches are stored in `./data`.

Manual installation, systemd units and the Nginx site:
[INSTALL.md](INSTALL.md). **Put StreamVault behind HTTPS before exposing it to
the internet** and set `VOD_SECURE_COOKIES=true` once it is; the steps for
[install.sh and manual installations](INSTALL.md#https) and for
[Docker](INSTALL.md#https-with-docker) differ.

## Apps

**The mobile app is a native Android app and runs on Android only.** There is
no app for iPhone or iPad: open the web interface in the browser there. You can
[add it to the Home Screen](docs/APPS.md#iphone-and-ipad), where it opens like
an app.

<p align="center">
<img src="docs/screenshots/desktop_home.png" alt="Windows app" width="620">
<img src="docs/screenshots/android_player.png" alt="Android app: player with chat replay" width="173">
</p>

The Android and the Windows app are native, open source ([apps/](apps)) and
connect to your own server: you enter its address on first start.

- **Android:** chat replay in sync, live streams, picture-in-picture,
  background audio, clips to the gallery, notifications when a channel goes
  live.
- **Windows:** chat replay in sync, live streams, clips, mini player, tray
  icon, notifications, playback of local recordings. The setup needs no
  administrator rights and includes everything. An optional browser extension
  opens Twitch channels in the app.
- **For administrators, in both apps:** favorites, a Twitch browser and the
  administration of channels, users, recordings, clips and backups.

Step-by-step installation, updates and troubleshooting:
[docs/APPS.md](docs/APPS.md).

## Features

### Recording

- Automatic recording of Twitch and YouTube channels (Streamlink, yt-dlp,
  FFmpeg), with reconnects, segment salvage and a disk-space guard that pauses
  new recordings before the disk fills up.
- Chat is archived next to each recording.
- `streamvault stop|restart|update` refuse to interrupt running recordings
  unless you pass `--force`.

### Watching

- VOD player with chat replay in sync with the video, including badges and
  emotes.
- Live viewing through your server: the `livebot` service fetches a Twitch
  stream once while someone watches and serves it as real-time MPEG-TS with an
  HLS fallback from a RAM disk. Streamlink filters Twitch ad segments, so
  viewers get no player ads; during an ad break the picture can pause. The
  Twitch player embed is optional (`LIVE_TWITCH_EMBED`) and off by default.
- Lossless clips cut in the browser (keyframe-aligned `-c copy`).
- OBS overlays for chat and alert sounds.

### Archive and storage

- Cloud archive: offload recordings to S3-compatible storage (AWS, R2, B2,
  Wasabi, MinIO, Hetzner), Google Drive, Dropbox, OneDrive or WebDAV.
  Credentials are encrypted with AES-GCM; uploads and local deletion are off
  until you enable them.
- `scripts/vod_retention.py` deletes local VODs older than N days (dry run
  unless `--enforce`). Channels that another job copies elsewhere are only
  deleted once they are listed in an offload manifest. See
  [INSTALL.md](INSTALL.md), "VOD retention".

### Access and privacy

- Roles (Admin, Member, Viewer, Live-only), groups and per-channel
  allowlists, login rate limits and temporary IP bans.
- Sessions expire after 30 days by default; "log out everywhere" and every
  password change sign the account out on all devices.
- Direct live routes (MPEG-TS stream, LL-HLS playlist and segments) are only
  served after Nginx `auth_request` confirms the session and the channel's
  visibility.
- Self-hosted fonts and access logs without query strings; see
  [Privacy by default](#privacy-by-default).

### Operations

- Nginx serves video files via `X-Accel-Redirect` with byte ranges; SQLite in
  WAL mode, optional Redis cache.
- `/metrics` for admins or a `METRICS_TOKEN`; optional error reporting with
  `sentry-sdk` (`pip install "sentry-sdk[flask]"`, `SENTRY_DSN=...`).

## How it works

```mermaid
flowchart LR
    P["Twitch / YouTube"] -->|Streamlink, yt-dlp| R["Recorder"]
    P -->|IRC| C["Chat archiver"]
    R -->|MP4| D[("Archive")]
    P -->|Streamlink| L["Livebot"]
    L -->|HLS| M[("RAM disk")]
    C --> D
    W["Worker: remux, thumbnails,<br/>cloud sync"] <--> D
    U["Web UI (Flask)"] <--> S[("SQLite")]
    N["Nginx"] <-->|auth| U
    N -->|X-Accel-Redirect| D
    N --> M
    N --> L
    B["Browser"] <--> N
```

Four services run side by side: `recorder`, `worker`, `livebot` and `webui`.

## Screenshots

| Dashboard | Channel archive |
| :---: | :---: |
| ![Dashboard](docs/screenshots/dashboard.png) | ![Channel archive](docs/screenshots/streamer_hub.png) |

| Cloud storage | System status |
| :---: | :---: |
| ![Cloud storage](docs/screenshots/cloud_storage.png) | ![System status](docs/screenshots/admin_panel.png) |

| Web interface on a phone | Android app | Android app, channel |
| :---: | :---: | :---: |
| <img src="docs/screenshots/mobile_view.png" alt="Web interface on a phone" width="250"> | <img src="docs/screenshots/android_home.png" alt="Android app, start page" width="250"> | <img src="docs/screenshots/android_channel.png" alt="Android app, channel page" width="250"> |

## Privacy by default

- **No third-party fonts.** Inter and IBM Plex Mono are served by StreamVault
  itself; browsers make no request to Google Fonts.
- **No Twitch embed by default.** Every device plays the server stream, so the
  Twitch player never runs in the viewer's browser and the video comes from
  your server. `LIVE_TWITCH_EMBED=true` turns the embed on.
- **Tokens stay out of logs.** The Nginx and gunicorn access logs record the
  path without the query string, and overlay tokens go in the URL fragment
  (`#token=`), which browsers never send to the server.
- **Exceptions.** The chat view loads emote lists and images from 7TV,
  BetterTTV, FrankerFaceZ, ivr.fi and the Twitch CDN, the live overview loads
  preview images from the Twitch CDN, and the live player and the clip editor
  load scripts from jsDelivr and cdnjs. Viewers' browsers contact those hosts.

## Updating

Read [CHANGELOG.md](CHANGELOG.md) first. Settings and recordings are kept. The
command depends on how you installed StreamVault:

| Installation | Update |
| :--- | :--- |
| `install.sh` | `sudo streamvault update`, or `sudo ./install.sh` from a fresh clone (also updates the systemd units and the Nginx site) |
| Docker, published image | `cd ~/streamvault && docker compose pull && docker compose up -d` |
| Docker Compose, built from source | in the clone: `git pull && docker compose up -d --build --force-recreate` |

The Docker commands restart the recorder at once; run them while nothing is
being recorded. `streamvault update` checks this itself.

## Requirements

- Linux server (Ubuntu 22.04+ or Debian 12+ for the installer), or Docker.
- Apps: Android 10+, or Windows 10/11 (64-bit).
- Python 3.10+, FFmpeg, Nginx; Redis is optional.
- Sizing and versions: [INSTALL.md](INSTALL.md), section 1.

## Configuration

All settings are environment variables (`/etc/streamvault/env`, or `.env` for
Docker). The most important ones:

| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `VOD_USER`, `VOD_PASS` | *required* | Initial administrator account. The published Docker image generates a missing password. |
| `VOD_SECRET_KEY` | *required* | Signs session cookies. Weak values are rejected. The published Docker image generates a missing key. |
| `VOD_BASE_DIR` | `./data` if present, else the app directory | Archives, database and caches. |
| `VOD_PUBLIC_BASE` | *empty* | Public origin for share links and OAuth callbacks. |
| `VOD_SECURE_COOKIES` | `true` | The installer, `.env.example` and the Docker files set `false` for plain HTTP; set it to `true` once HTTPS is in place. |
| `VOD_TRUSTED_PROXIES` | `127.0.0.1,::1` | Proxies (IPs or CIDR) whose `X-Real-IP` is trusted for rate limits. |
| `TRUSTED_PROXY` | *empty* | Published Docker image only: reverse proxy (IPs or CIDR) in front of the container that may report the client address. Bind the port to `127.0.0.1` first, see [INSTALL.md](INSTALL.md#https-with-docker). |
| `LIVE_HLS_DIR` | `/dev/shm/streamvault_hls` | RAM disk for live HLS segments. |
| `LIVE_TWITCH_EMBED` | `false` | Twitch player embed on the live page. Off: server stream only. |
| `VOD_USE_X_ACCEL` | auto-detected | Let Nginx serve video files. `true` in `.env.example`, `install.sh` and Docker. Set it to `false` when no Nginx runs in front, otherwise videos do not play. |
| `STORAGE_ENCRYPTION_KEY` | `VOD_SECRET_KEY` | Key for stored cloud credentials. Keep it stable. |
| `REDIS_HOST`, `REDIS_PORT` | `127.0.0.1`, `6379` | Optional Redis cache, used when it answers there. Also `REDIS_DB` (`0`) and `REDIS_PASSWORD` (*none*). |
| `TZ` | system time zone | Time zone for daily statistics, for example `America/New_York`. |

More settings with explanations are in [.env.example](.env.example).

### Cloud storage

Add providers in the web UI (**Options → Cloud storage**) or on the
command line:

```bash
sudo streamvault storage add --type s3 --name "R2" \
  --set bucket=streamvault --set access_key=... --set secret_key=... \
  --set endpoint_url=https://<account>.r2.cloudflarestorage.com
sudo streamvault storage test 1
sudo streamvault storage settings --set auto_upload=true
```

The local copy stays authoritative: files are only removed locally after a
successful upload and an optional size check, and only if you enable it. OAuth
providers (Google Drive, Dropbox, OneDrive) need the callback URL
`https://<your-host>/admin/storage/oauth/callback`.

## Languages

English, Deutsch, Français, Español, Italiano, Português (Brasil), Nederlands,
Polski, Türkçe, 日本語, 简体中文 and 한국어. The interface follows the browser
language and can be switched on the login page and in the sidebar.
Translations other than English and German were produced without
native-speaker review; corrections are very welcome (see
[CONTRIBUTING.md](CONTRIBUTING.md#translations)).

## Legal notice

StreamVault is a tool for archiving streams you are allowed to archive, such
as your own channel or content whose rights holder agreed. Recording,
storing or redistributing other people's streams can violate copyright and the
platforms' terms of service. You are responsible for how you use it.

## Contributing

Bug reports, fixes and improvements are welcome. Read
[CONTRIBUTING.md](CONTRIBUTING.md) first. Changes are listed in
[CHANGELOG.md](CHANGELOG.md).

The test suite uses the standard library runner; ruff is the only extra tool
(development only, the version CI uses):

```bash
python -m unittest discover -s tests -p "test_*.py"
pip install ruff==0.17.3 && ruff check .
```

Tests that need POSIX process groups, `flock` or symlinks skip themselves on
Windows and run in CI on Linux.

## Security

Report security issues privately as described in [SECURITY.md](SECURITY.md),
not in public issues.

## Support the project

StreamVault is free and developed in spare time. If it is useful to you, you
can support further development:

<a href="https://buymeacoffee.com/blackwellcode"><img src="https://img.shields.io/badge/Buy%20me%20a%20coffee-blackwellcode-FFDD00?style=for-the-badge&logo=buymeacoffee&logoColor=black" alt="Buy me a coffee" height="40"></a>

## License

[MIT](LICENSE)

The finished Windows app package contains vlcj 4 and is distributed as a whole
under the GNU GPL version 3, whose text it includes as `COPYING-GPLv3.txt`; the
app's source code here stays MIT
([NOTICE.txt](apps/desktop/packaging/NOTICE.txt)).

The bundled UI fonts Inter and IBM Plex Mono (`WEBUI/static/fonts/`) are
licensed under the SIL Open Font License 1.1; see
[LICENSE-Inter.txt](WEBUI/static/fonts/LICENSE-Inter.txt) and
[LICENSE-IBM-Plex-Mono.txt](WEBUI/static/fonts/LICENSE-IBM-Plex-Mono.txt).
They are served by StreamVault itself; browsers make no request to Google
Fonts.
