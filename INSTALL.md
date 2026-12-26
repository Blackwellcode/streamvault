# StreamVault — Installation & Deployment Guide

This document provides a comprehensive, production-tested deployment guide for **StreamVault** on Linux (Ubuntu/Debian) and Docker, as well as instructions for local developer setups.

---

## 1. System Requirements & Architecture

| Component | Minimum | Recommended |
| :--- | :--- | :--- |
| **Operating System** | Ubuntu 22.04+ / Debian 12+ / Windows 10+ (Dev) | Ubuntu 24.04 LTS (x86_64) |
| **CPU** | 2 vCPUs | 4+ vCPUs |
| **RAM** | 2 GB RAM | 4+ GB RAM (allows 1 GB RAM-Disk for live HLS) |
| **Storage** | 20 GB (App + DB) | Fast NVMe / SSD for VOD cache & recordings |
| **Software** | Python 3.10+, FFmpeg 4.4+, Nginx 1.18+, SQLite 3.37+ | Redis 7+ (optional high-concurrency caching) |

---

## 2. Option A: Automated 1-Command Production Installer (Recommended)

On any clean Ubuntu 22.04+ or Debian 12+ VPS:

```bash
git clone https://github.com/Blackwellcode/streamvault.git /tmp/streamvault
cd /tmp/streamvault
sudo ./install.sh
```

### What the installer handles automatically:
- Installs all apt dependencies (`ffmpeg`, `python3-venv`, `nginx`, `sqlite3`).
- Sets up system user `streamvault` and directories (`/opt/streamvault`, `/var/lib/streamvault`).
- Generates cryptographically secure secrets in `/etc/streamvault/env`.
- Deploys and enables systemd daemons (`streamvault-webui.service`, `streamvault-recorder.service`, `streamvault-worker.service`, `streamvault-livebot.service`).
- Configures Nginx with `X-Accel-Redirect` byte-range media offloading.
- **Registers the global Linux management command** `/usr/local/bin/streamvault` (a root-owned copy; `streamvault update` renews it):

```bash
streamvault status       # Check daemons and live health
streamvault logs webui   # View WebUI log stream
streamvault logs recorder # View Stream Recorder log stream
streamvault logs worker  # View background task worker log stream
streamvault logs livebot # View live restream log stream
sudo streamvault restart # Restart application daemons
sudo streamvault update  # Pull updates, upgrade dependencies, and restart
sudo streamvault config  # Edit /etc/streamvault/env
sudo streamvault check   # Validate Python syntax & Nginx configuration
```

---

## 3. Option B: Docker

### One command, published image

```bash
curl -fsSLO https://raw.githubusercontent.com/Blackwellcode/streamvault/main/install-docker.sh
bash install-docker.sh            # or: bash install-docker.sh /path/to/folder
```

Needs Docker with the Compose plugin. The script writes `docker-compose.yml`
and `.env` (user `vaultadmin`, random password and secret key) into
`~/streamvault`, starts the container and waits until it answers on
`http://localhost:8090`. At the end it prints how to read the password. An
existing `.env` and `data` folder are kept.

```bash
cd ~/streamvault
docker compose pull && docker compose up -d         # update
docker compose down                                 # stop
```

### Published image without the script

`docker-compose.image.yml` starts without any configuration (Docker Compose
2.24 or newer):

```bash
curl -fsSLO https://raw.githubusercontent.com/Blackwellcode/streamvault/main/docker-compose.image.yml
docker compose -f docker-compose.image.yml up -d
docker exec streamvault cat /app/config/password
```

Sign in as `vaultadmin`. The container generates the password and the session
key on the first start and keeps them in the `config` volume, readable by root
only. Values for `VOD_PASS` and `VOD_SECRET_KEY` in `.env` win over them. The
commands below are for the folder of `install-docker.sh`; add
`-f docker-compose.image.yml` if you start that file directly.

- **Backup:** save `./data`, `.env` and the `config` volume together. Without
  the secret key, stored cloud credentials cannot be decrypted (unless you set
  `STORAGE_ENCRYPTION_KEY` yourself).
- **Move an existing `./data` here:** set `VOD_SECRET_KEY` (or
  `STORAGE_ENCRYPTION_KEY`) to the value of the old installation before the
  first start. With a new key, stored cloud credentials must be entered again.
  Sign in with the accounts stored in the database; no new password is
  generated. A database named `streamrecorder.db` (up to version 0.3.0) is
  renamed to `streamvault.db` on the start. Back up `./data` before that. To go
  back to 0.3.0, stop the container and rename the file to `streamrecorder.db`
  again, together with `streamvault.db-wal` and `streamvault.db-shm` if they
  exist; otherwise 0.3.0 starts with an empty database.
- **Reset a lost password:** put `VOD_ALLOW_ENV_LOGIN=true`, a `VOD_USER` name
  that does not exist yet (for example `rescue`) and a `VOD_PASS` into `.env`
  and run `docker compose up -d`. Sign in with that name, set a new password
  for your account in the user management, then restore the previous lines and
  run the command again. An existing name does not work: its stored password
  always wins.

### Build from source

The steps below build the image from source instead.

### Step 1: Clone Repository & Prepare Environment
```bash
git clone https://github.com/Blackwellcode/streamvault.git
cd streamvault
cp .env.example .env
```

### Step 2: Configure Secrets
Edit `.env` and set strong credentials:
```bash
nano .env
# Set VOD_USER (not "admin"), VOD_PASS, and VOD_SECRET_KEY
```

### Step 3: Launch Containers
```bash
docker compose up -d --build
```
Access the application at `http://localhost:8090` (proxied by Nginx). The
Compose stack runs WebUI, recorder, worker and livebot under supervisord; the `hls_live`
volume is shared between the app and Nginx containers.

### Update a source build
```bash
git pull && docker compose up -d --build --force-recreate
```
The code is mounted from the clone, so pulling an image does not update it.
`--force-recreate` restarts the containers even when the image itself did not
change; without it the old code would keep running. Running recordings are cut,
so update while nothing is being recorded.

From version 0.3.0 this does not work, because the repository has a new history.
Update once with a fresh clone. The old containers must be gone first: they have
the same names as the new ones.

1. In the old folder: `docker compose down`, then back up `.env` and `data/`.
2. Clone the repository into a new folder and move `.env` and `data/` there.
3. In the new folder: `docker compose up -d --build`.

Before the server is reachable from the internet, set up
[HTTPS](#https-with-docker).

---

## 4. Option C: Manual Bare-Metal Deployment (Ubuntu/Debian)

### Step 1: Install System Dependencies
```bash
sudo apt update && sudo apt install -y \
    python3 \
    python3-venv \
    python3-pip \
    ffmpeg \
    nginx \
    sqlite3 \
    redis-server \
    git \
    curl
```

### Step 2: Create Dedicated Service User & Directories
```bash
sudo useradd -r -s /bin/bash -d /opt/streamvault streamvault
sudo mkdir -p /opt/streamvault/app /opt/streamvault/venv /opt/streamvault/.cache /opt/streamvault/.gunicorn /var/log/streamvault /var/lib/streamvault/data /dev/shm/streamvault_hls
# /opt/streamvault and /var/lib/streamvault stay with root, only the folders in them belong to the service user.
sudo chown -R streamvault:streamvault /opt/streamvault/app /opt/streamvault/venv /opt/streamvault/.cache /opt/streamvault/.gunicorn /var/log/streamvault /var/lib/streamvault/data /dev/shm/streamvault_hls
sudo chmod 755 /opt/streamvault
```

### Step 3: Deploy Application Code
```bash
sudo -u streamvault git clone https://github.com/Blackwellcode/streamvault.git /opt/streamvault/app
cd /opt/streamvault/app
sudo -u streamvault python3 -m venv /opt/streamvault/venv
sudo -u streamvault /opt/streamvault/venv/bin/pip install --upgrade pip
sudo -u streamvault /opt/streamvault/venv/bin/pip install -r requirements.txt
```

### Step 4: Environment Configuration
Create `/etc/streamvault/env`:
```bash
sudo mkdir -p /etc/streamvault
sudo cp .env.example /etc/streamvault/env
sudo chown -R root:streamvault /etc/streamvault
sudo chmod 640 /etc/streamvault/env
```
Ensure `/etc/streamvault/env` contains:
```ini
VOD_HOST=127.0.0.1
VOD_PORT=8080
# Leave empty to derive from the request, or set the public HTTPS origin.
VOD_PUBLIC_BASE=
VOD_BASE_DIR=/var/lib/streamvault/data
LIVE_HLS_DIR=/dev/shm/streamvault_hls
VOD_USER=vaultadmin
VOD_PASS=
VOD_SECRET_KEY=
# The bundled Nginx site listens on HTTP port 80. Keep secure-only cookies
# disabled until HTTPS is enabled, otherwise login redirects loop.
VOD_SECURE_COOKIES=false
VOD_USE_X_ACCEL=true
# Optional dedicated key for cloud credentials (falls back to VOD_SECRET_KEY).
# STORAGE_ENCRYPTION_KEY=
```

Fill the two empty secret values with freshly generated ones:
```bash
python3 -c "import secrets; print('VOD_PASS=' + secrets.token_urlsafe(24))"
python3 -c "import secrets; print('VOD_SECRET_KEY=' + secrets.token_hex(32))"
```

---

## 5. Systemd Daemon Units

### WebUI Service (`/etc/systemd/system/streamvault-webui.service`)
```ini
[Unit]
Description=StreamVault - WebUI Daemon
After=network.target redis.service

[Service]
Type=simple
User=streamvault
Group=streamvault
WorkingDirectory=/opt/streamvault/app
EnvironmentFile=/etc/streamvault/env
Environment="PYTHONPATH=/opt/streamvault/app:/opt/streamvault/app/WEBUI"
ExecStart=/opt/streamvault/venv/bin/gunicorn \
    --workers 4 \
    --worker-class gthread \
    --threads 4 \
    --bind 127.0.0.1:8080 \
    --timeout 120 \
    --logger-class WEBUI.gunicorn_logging.EscapedPathLogger \
    --access-logfile /var/log/streamvault/access.log \
    --access-logformat '%%(h)s %%(l)s %%(u)s %%(t)s "%%(m)s %%(U)s %%(H)s" %%(s)s %%(b)s "%%(f)s" "%%(a)s"' \
    --error-logfile /var/log/streamvault/error.log \
    WEBUI.webui:app
Restart=always
RestartSec=5s

[Install]
WantedBy=multi-user.target
```

`--access-logformat` logs the path without query string (`%(U)s` instead of
the default request line `%(r)s`), so `?token=` values stay out of the access
log. The logger class escapes control characters in the decoded path and drops
the query string of the referer. systemd expands `%` itself, hence `%%` in the unit.

### Stream Recorder Daemon (`/etc/systemd/system/streamvault-recorder.service`)
```ini
[Unit]
Description=StreamVault - Stream Recorder Daemon
After=network.target streamvault-webui.service

[Service]
Type=simple
User=streamvault
Group=streamvault
WorkingDirectory=/opt/streamvault/app
EnvironmentFile=/etc/streamvault/env
Environment="PYTHONPATH=/opt/streamvault/app"
ExecStart=/opt/streamvault/venv/bin/python3 recorder/stream_recorder.py
Restart=always
RestartSec=10s

[Install]
WantedBy=multi-user.target
```

### Live Restream Daemon (`/etc/systemd/system/streamvault-livebot.service`)
```ini
[Unit]
Description=StreamVault - Live Restream Daemon
After=network.target streamvault-webui.service

[Service]
Type=simple
User=streamvault
Group=streamvault
WorkingDirectory=/opt/streamvault/app
EnvironmentFile=/etc/streamvault/env
Environment="PYTHONPATH=/opt/streamvault/app"
ExecStart=/opt/streamvault/venv/bin/python3 -m recorder.livebot
# Stops its streamlink/ffmpeg children first.
TimeoutStopSec=30s
Restart=always
RestartSec=10s

[Install]
WantedBy=multi-user.target
```

### Background Task Worker (`/etc/systemd/system/streamvault-worker.service`)
```ini
[Unit]
Description=StreamVault - Background Task Worker
After=network.target streamvault-webui.service streamvault-recorder.service

[Service]
Type=simple
User=streamvault
Group=streamvault
WorkingDirectory=/opt/streamvault/app
EnvironmentFile=/etc/streamvault/env
Environment="PYTHONPATH=/opt/streamvault/app"
ExecStart=/opt/streamvault/venv/bin/python3 recorder/worker.py
Restart=always
RestartSec=10s

[Install]
WantedBy=multi-user.target
```

Enable and start services:
```bash
sudo systemctl daemon-reload
sudo systemctl enable --now streamvault-webui
sudo systemctl enable --now streamvault-recorder
sudo systemctl enable --now streamvault-worker
sudo systemctl enable --now streamvault-livebot
```

### VOD retention (optional)

`scripts/vod_retention.py` deletes local archive VODs older than a number of
days. It is independent of the cloud storage retention in section 7 and only
touches the local disk.

- **Dry run by default.** Without `--enforce` it only prints what it would
  delete. Check the report before you enable deletion.
- Deletion works like deleting a VOD in the WebUI: the VOD gets a
  `deleted_media` tombstone before its file is removed. Cloud sync only uploads
  and never brings a file back; restoring a VOD from the storage page removes
  its tombstone, so it is visible again. Thumbnail, HLS cache, chapters, share
  links, metadata JSON, chat log and chat chunks are removed. Clips are never
  touched.
- A VOD is kept while somebody watches it (admins and setups with
  `VOD_MAX_CONCURRENT_WATCHERS=0` are not tracked), while a cloud task still
  needs it and, with cloud auto-upload on, until a current remote copy is
  confirmed (checked with the provider right before deletion unless
  `verify_before_local_delete` is off). Folders with an unreadable
  `.current_recording*.json` are skipped; a file changed since the scan is kept.
- Each real archive folder is handled once; links are aliases and share its
  offload protection. Links to other drives or nested folders, and the
  configured files/metadata/thumbnail/HLS/cache folders, are skipped.
- Offload slugs may contain letters, digits, `_`, `-` and `.`; anything else
  exits with 2, as does a slug without an archive folder with `--enforce`
  (dry run: warning).
- A failure affects one VOD only; the run continues and exits with 1.
- `--enforce` exits with 2 and deletes nothing when the database is missing,
  unreadable or incomplete; a dry run without a database only warns that uploads
  and playback are not checked.
- Folders with an active recording or a running remux are skipped and retried
  on the next run. Files with a `.part` or `.remux.lock` sibling and the file an
  active recording points to are always kept.
- Offload channels: `--offload-slugs a,b` (env `VOD_RETENTION_OFFLOAD_SLUGS`)
  marks channels whose VODs another job copies elsewhere. Their VODs are only
  deleted when they are listed in the offload manifest
  (`--offload-manifest`, env `VOD_RETENTION_OFFLOAD_MANIFEST`, default
  `<VOD_META_DIR>/offload_manifest.txt`), one `<channel>/<file>` entry per
  line, for example `somechannel/somechannel_2024-01-01.mp4` (channel compared
  case-insensitively, trailing `_` ignored). A bare file name is ignored with
  a warning, so a same-named file of another offload channel is never
  released. Let the offload job append an entry only after it verified the
  copy (for example by checksum). Without a manifest nothing of these channels
  is deleted.
- If another media file with the same name stem stays (an expired `x.mkv`
  next to a kept `x.mp4`, or the other way round), only the expired file is
  deleted, with a tombstone and its share links and chapters; chat log,
  metadata, thumbnail and HLS cache belong to the kept file.
- Extensions are matched case-sensitively like the WebUI: `X.MP4` is not a
  VOD there and is skipped with a warning.

```bash
# Report only, as the service user (the script reads /etc/streamvault/env itself):
sudo -u streamvault /opt/streamvault/venv/bin/python3     /opt/streamvault/app/scripts/vod_retention.py --days 30
# Delete:
#   ... scripts/vod_retention.py --days 30 --enforce
```

Daily run with systemd: example units are in `scripts/systemd/`
(`streamvault-vod-retention.service` runs a dry run, the timer starts it at
04:30). Copy both to `/etc/systemd/system/`, adjust the paths, set
`VOD_RETENTION_DAYS` in `/etc/streamvault/env` (default 90) and add
`--enforce` to `ExecStart` once the dry-run report looks right, then:
```bash
sudo systemctl daemon-reload
sudo systemctl enable --now streamvault-vod-retention.timer
journalctl -u streamvault-vod-retention   # report of the last runs
```

---

## 6. Nginx Reverse Proxy with X-Accel-Redirect

Nginx performs direct kernel-level offloading (`sendfile`) for video Range requests, preventing Python worker starvation during scrubbing:

Save to `/etc/nginx/sites-available/streamvault.conf`:
```nginx
# WebSocket upgrades only when the client asks for one.
map $http_upgrade $streamvault_connection_upgrade {
    default upgrade;
    ''      close;
}

# Access log without cookies and query strings (no ?token= in the log);
# rt/urt show slow requests and upstreams.
map $http_referer $streamvault_referer {
    default "-";
    "~^(?<sv_referer_path>[^?#]+)" $sv_referer_path;
}
log_format streamvault_timed '$remote_addr - $remote_user [$time_local] "$request_method $uri $server_protocol" $status $body_bytes_sent "$streamvault_referer" "$http_user_agent" rt=$request_time urt=$upstream_response_time';

server {
    listen 80;
    server_name vault.your-domain.example;
    access_log /var/log/nginx/streamvault.access.log streamvault_timed;

    sendfile on;
    tcp_nopush on;
    tcp_nodelay on;
    keepalive_timeout 65;
    # Uploads have their own location below.
    client_max_body_size 2m;

    gzip on;
    # Everything goes through the proxy; without gzip_proxied nothing is compressed.
    gzip_proxied any;
    gzip_vary on;
    gzip_types text/plain text/css application/json application/javascript text/javascript text/xml;

    add_header X-Content-Type-Options "nosniff" always;
    add_header X-Frame-Options "SAMEORIGIN" always;
    add_header Referrer-Policy "strict-origin-when-cross-origin" always;

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection $streamvault_connection_upgrade;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        # Only the /_live_auth subrequest may carry this marker.
        proxy_set_header X-StreamVault-Live-Auth "";
    }

    # Only these admin uploads may be large. Request buffering stays on: without it
    # a slow client would hold a worker thread of the app.
    location ~ ^/(files/upload|admin/banner/update|streamer/[^/]+/(banner|avatar)/update)$ {
        client_max_body_size 4G;
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header X-StreamVault-Live-Auth "";
        proxy_connect_timeout 600;
        proxy_send_timeout 600;
        proxy_read_timeout 600;
    }

    location /_protected/ {
        internal;
        alias /var/lib/streamvault/data/;
        mp4;
        mp4_buffer_size 1m;
        mp4_max_buffer_size 10m;
    }

    location /_protected_files/ {
        internal;
        alias /var/lib/streamvault/data/files/;
        mp4;
        mp4_buffer_size 1m;
        mp4_max_buffer_size 10m;
    }

    location /_protected_vodcache/ {
        internal;
        alias /var/lib/streamvault/data/.vodcache/;
    }

    # A location with its own add_header drops the server-level ones, so the
    # security headers are repeated wherever add_header is used.
    location /_protected_thumbs/ {
        internal;
        alias /var/lib/streamvault/data/.thumbs/;
        # Thumbnails sit behind login: never in shared caches.
        add_header Cache-Control "private, max-age=86400" always;
        add_header X-Content-Type-Options "nosniff" always;
        add_header X-Frame-Options "SAMEORIGIN" always;
        add_header Referrer-Policy "strict-origin-when-cross-origin" always;
    }

    location /_protected_hls/ {
        internal;
        alias /var/lib/streamvault/data/.hls/;
        types {
            application/vnd.apple.mpegurl m3u8;
            video/mp2t ts;
            video/mp4 m4s mp4;
        }
        default_type application/octet-stream;
        add_header Cache-Control "no-cache" always;
        add_header X-Content-Type-Options "nosniff" always;
        add_header X-Frame-Options "SAMEORIGIN" always;
        add_header Referrer-Policy "strict-origin-when-cross-origin" always;
    }

    location /_protected_hls_live/ {
        internal;
        alias /dev/shm/streamvault_hls/;
        open_file_cache off;
        types {
            application/vnd.apple.mpegurl m3u8;
            video/mp2t ts;
            video/mp4 m4s mp4;
        }
        default_type application/octet-stream;
        add_header Cache-Control "no-cache, no-store, must-revalidate" always;
        add_header X-Content-Type-Options "nosniff" always;
        add_header X-Frame-Options "SAMEORIGIN" always;
        add_header Referrer-Policy "strict-origin-when-cross-origin" always;
    }

    # Direct live routes: the WebUI checks session and channel visibility
    # for every request (auth_request), otherwise 401/403.
    location = /_live_auth {
        internal;
        proxy_pass http://127.0.0.1:8080/api/live/auth;
        proxy_pass_request_body off;
        proxy_set_header Content-Length "";
        proxy_set_header X-Original-URI $request_uri;
        # Marks the request as nginx's auth subrequest; /api/live/auth answers 404 without it.
        proxy_set_header X-StreamVault-Live-Auth 1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    # Real-time MPEG-TS from the livebot service (127.0.0.1:8085). If it is not
    # running nginx answers 502 and the player switches to HLS.
    location ~ ^/live/[A-Za-z0-9_-]+\.ts$ {
        auth_request /_live_auth;
        proxy_pass http://127.0.0.1:8085;
        proxy_http_version 1.1;
        proxy_set_header Connection "";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        # The session was checked above; the livebot never needs the cookie.
        proxy_set_header Cookie "";
        proxy_buffering off;
        proxy_cache off;
        proxy_request_buffering off;
        proxy_read_timeout 300s;
        tcp_nodelay on;
        chunked_transfer_encoding on;
        add_header Cache-Control "no-store, no-cache, must-revalidate, max-age=0" always;
        add_header X-Accel-Buffering "no" always;
        add_header X-Content-Type-Options "nosniff" always;
        add_header X-Frame-Options "SAMEORIGIN" always;
        add_header Referrer-Policy "strict-origin-when-cross-origin" always;
    }

    # LL-HLS playlist and segments straight from the live RAM disk.
    location ~ ^/live/(?<hls_chan>[A-Za-z0-9_-]+)/(?<hls_file>(stream|index)\.m3u8|seg_[0-9]+\.ts)$ {
        auth_request /_live_auth;
        alias /dev/shm/streamvault_hls/$hls_chan/$hls_file;
        open_file_cache off;
        types {
            application/vnd.apple.mpegurl m3u8;
            video/mp2t ts;
        }
        default_type application/octet-stream;
        add_header Cache-Control "no-store, no-cache, must-revalidate, max-age=0" always;
        add_header X-Content-Type-Options "nosniff" always;
        add_header X-Frame-Options "SAMEORIGIN" always;
        add_header Referrer-Policy "strict-origin-when-cross-origin" always;
    }
}
```

Keep the aliases in sync with `VOD_BASE_DIR`, `VOD_FILES_DIR`, `VOD_THUMB_DIR`,
`VOD_HLS_DIR` and `LIVE_HLS_DIR` if you changed those environment variables.

**Direct live routes.** The live player fetches `/live/<channel>.ts`
(real-time MPEG-TS) and `/live/<channel>/stream.m3u8` with its `seg_N.ts`
files (LL-HLS) straight from nginx. Each request first goes to the WebUI
through `auth_request /_live_auth` → `GET /api/live/auth`, which answers 204
for a signed-in user who may see the channel, 401 without a valid session and
403 for hidden channels, other paths, live maintenance mode and mobile devices
while mobile live is off. `/_live_auth` sets the header
`X-StreamVault-Live-Auth: 1`; without it the endpoint answers 404, and every
`location` that proxies to the WebUI must clear it
(`proxy_set_header X-StreamVault-Live-Auth "";`) so clients cannot send it
themselves. Any new direct live location must carry
`auth_request /_live_auth`, otherwise the stream is public. `auth_request`
needs `ngx_http_auth_request_module` (included in the Debian/Ubuntu nginx
packages and the `nginx:alpine` image; check with `nginx -V`). Maintenance
mode (503) and missing terms consent (400) reach the player as 500, because
`auth_request` only passes 401 and 403 on; the stream stays closed.
The `.ts` route and the HLS files come from the `livebot` service
(`recorder/livebot.py`, `127.0.0.1:8085`). Keep it on the loopback address: it
trusts nginx to check the session. While it is not running the `.ts` route
answers 502 and live playback stays empty. The livebot pulls a Twitch channel
only while someone has its live page open, without transcoding; Streamlink
removes ad segments, so playback waits during ad breaks. Limits:
`LIVEBOT_MAX_CHANNELS`, `LIVEBOT_MAX_VIEWERS`; off: `LIVEBOT_ENABLED=false`.
Whether restreaming is allowed depends on the terms of the platform; you are
responsible for how you use it.
The `/_protected_files/` alias serves recordings stored below `VOD_FILES_DIR`;
the recorder writes directly below `VOD_BASE_DIR`.

Enable site and restart Nginx:
```bash
sudo ln -sf /etc/nginx/sites-available/streamvault.conf /etc/nginx/sites-enabled/
sudo nginx -t && sudo systemctl reload nginx
```

### HTTPS

Point a domain at the server, set it as `server_name` in
`/etc/nginx/sites-available/streamvault.conf`, then:

```bash
sudo apt install -y certbot python3-certbot-nginx
sudo certbot --nginx -d vault.your-domain.example
```

Set `VOD_SECURE_COOKIES=true` and
`VOD_PUBLIC_BASE=https://vault.your-domain.example` in `/etc/streamvault/env`
and run `sudo streamvault restart webui`
(or `sudo systemctl restart streamvault-webui`). Re-running `install.sh` keeps a site
file you changed and writes its version to `streamvault.conf.new`, so you can
merge new locations.

### HTTPS with Docker

Both Docker variants serve plain HTTP on port 8090. Put a reverse proxy with a
certificate in front of it, for example Caddy on the host, which obtains the
certificate itself (`/etc/caddy/Caddyfile`):

```
vault.your-domain.example {
    reverse_proxy 127.0.0.1:8090
}
```

1. In the compose file, change the port mapping `"8090:80"` to
   `"127.0.0.1:8090:80"`, so that nobody can bypass the proxy. A host firewall
   such as ufw does not block ports published by Docker.
2. Set these values in `.env` next to the compose file:
   ```ini
   VOD_SECURE_COOKIES=true
   VOD_PUBLIC_BASE=https://vault.your-domain.example
   # Published image only, see below:
   TRUSTED_PROXY=172.18.0.1
   ```
3. Run `docker compose up -d`.

Without `TRUSTED_PROXY`, StreamVault sees every visitor under the proxy's
address, and login limits and temporary bans apply to all visitors together.
Set it to the address the proxy has inside the container: open the login page
through the proxy and read the first column of `docker logs streamvault`. A
proxy on the host usually appears as the gateway of the Docker network. List
only the proxy: whoever is listed can claim any client address. Never set
`TRUSTED_PROXY` to the Docker gateway while port 8090 is open to others:
connections made directly to the port can arrive from the gateway address as
well, and could then fake their address and avoid login limits and bans. Keep
the port on `127.0.0.1` as in step 1, or block it in a firewall in front of the
server. An invalid
value stops the start with a message. The Compose stack built from source does
not support this setting; there the shared limit remains.

---

## 7. Cloud / External Storage

Cloud offloading is optional and requires the `streamvault-worker` daemon
(installed by `install.sh`). Configure it in **Options → Cloud storage**
(`/admin/storage`) or via the console:

```bash
sudo streamvault storage types
sudo streamvault storage add --type google_drive --name "Drive Archive"
sudo streamvault storage add --type webdav --name "Nextcloud" \
  --set base_url=https://cloud.example.com/remote.php/dav/files/vault/ \
  --set username=vault --set password=app-password
sudo streamvault storage test 1
sudo streamvault storage sync
sudo streamvault storage objects
sudo streamvault storage restore 42
```

For Google Drive, Dropbox and OneDrive, register this redirect URI in the
provider console and set `VOD_PUBLIC_BASE` to the public HTTPS origin:

```
https://<your-public-host>/admin/storage/oauth/callback
```

Credentials are encrypted with AES-GCM. Set a dedicated
`STORAGE_ENCRYPTION_KEY` (32+ random characters) or rely on the existing strong
`VOD_SECRET_KEY`. Keep the key stable; changing it makes stored credentials
unreadable. Safety defaults are automatic upload **off**, local deletion
**off**, and 14 days local retention.

---

## 8. Local Developer Setup

To run the application locally for development:

```bash
# Clone the repository
git clone https://github.com/Blackwellcode/streamvault.git
cd streamvault

# Setup Python virtual environment
python -m venv .venv
source .venv/bin/activate  # (Windows: .venv\Scripts\activate)
pip install -r requirements.txt

# Configure environment variables
cp .env.example .env
# Edit .env:
#   VOD_USE_X_ACCEL=false   (no Nginx runs in front of the development server;
#                            with "true" videos do not play)
#   VOD_USER, VOD_PASS and VOD_SECRET_KEY; generate the last two with:
python -c "import secrets; print('VOD_PASS=' + secrets.token_urlsafe(24))"
python -c "import secrets; print('VOD_SECRET_KEY=' + secrets.token_hex(32))"

# Start WebUI server
python -m WEBUI.webui --host 127.0.0.1 --port 8080
```
Open `http://localhost:8080/login` and log in with the credentials set in your `.env`.

---

## 9. Android and Windows Apps

Once the server runs, install the apps and enter its address:

- **Android 10+:** `StreamVault-Android.apk`
- **Windows 10/11:** `StreamVault-Windows-Setup.exe`
- **iPhone / iPad:** no app, the mobile app is Android only. Open the web
  interface in Safari and choose Share → Add to Home Screen.

Downloads: [latest release](https://github.com/Blackwellcode/streamvault/releases/latest).
Step-by-step guide, troubleshooting and building from source:
[docs/APPS.md](docs/APPS.md).
