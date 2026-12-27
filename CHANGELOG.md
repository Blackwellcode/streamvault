# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [0.4.3] - 2026-12-27

Fixes for the chat next to a recording in the web player. The apps are unchanged.

### Fixed

- Web player: the chat next to a recording grew past its panel and stayed at
  the first messages. It scrolls again and follows the video.
- Web player: the chat activity bar under a recording was covered by the control
  bar, so it was hardly visible and could not be clicked. It is now free, and it
  shows the whole recording at once instead of only the parts already played.
  Clips, shared links and recordings without chat no longer show an empty bar.
- Web player on phones and small windows: the chat activity bar was cut off or
  squeezed, and the full screen button could end up outside the player.
- Chat replay: one broken timestamp in a chat log no longer hides the whole
  chat, and the chat of a running recording is never read half-written.

## [0.4.2] - 2026-12-26

Fixes from a test of 0.4.1 with real recordings, both apps and a review of the
rights on the server.

### Upgrading from 0.4.1

- Run `sudo ./install.sh` once from a fresh clone, or `sudo streamvault update`
  twice. Only then does the `streamvault` command belong to root instead of the
  service user. `scripts/streamvault_vps.sh deploy` alone does not change it.
- Installed by hand? Run `sudo chown root:root /opt/streamvault /var/lib/streamvault`,
  then `cd /opt/streamvault` and
  `sudo install -d -o streamvault -g streamvault .cache .gunicorn`.
- If you have two channels whose names differ only in a `_` at the end, check who
  may see them: a permission for `name` no longer includes the channel `name_`.
  If only `name_` is a channel, the first start moves permissions to that name.
- Existing recordings that Android refuses to play need one remux: in the
  Windows app, open Admin, choose the recording and press "Remux". New ones are
  correct from the start.
- Parts of the chat replay cache (`chat_chunks`) that were already uploaded to
  a cloud storage stay there. Delete them in the cloud if you like.

### Security

- The `streamvault` command and its helper are root-owned copies and are renewed
  only from the `main` branch of this repository. Before, the service user could
  change what an administrator runs as root. `install.sh` refuses to run from
  the installed folder for the same reason.
- Normal accounts could open videos in internal folders such as `files`, also
  through other spellings of the name. Only administrators can now.
- Programs of the service user run apart from the terminal of root, so they cannot
  type commands into it. `streamvault storage` asks on a terminal of its own.
- `/opt/streamvault` belongs to root, and root no longer writes into the folders of
  the service user, runs its Python or opens its database. A link or a command placed
  there could change the system.
- Channels whose names differ only in a `_` at the end no longer share permissions,
  visibility or pictures, and deleting one keeps the files of the other.
- Names from the address cannot lead the chat replay or channel pictures to other
  folders.
- The channel restriction of a group now applies to every role.
- The cookie of a deleted account no longer opens a new account of the same name.
- The media address of a share with a view limit works only after a counted view,
  for up to 12 hours.
- Taking the user management away from an account's group also takes the
  administrator role away when it is done in the app.

### Fixed

- Recording works with FFmpeg 9, which dropped two options StreamVault used.
- Recordings and clips whose stream labels its sound wrongly play on Android.
- An interrupted recording is saved, also when the channel was removed or no
  longer records. Short recordings and those made with `AUTO_REMUX` off appear
  in the archive.
- A remux is no longer blocked forever by a worker that was killed.
- New recordings and clips show up at once in all web processes.
- Players on the website resume where you stopped. The mobile chat no longer
  polls several times at once, and "Loading chat…" goes away.
- Share buttons work without HTTPS: the link is shown for copying.
- A live channel that is not being recorded is no longer shown as offline.
- Administrators can lift the ban of an IPv6 network, cannot ban themselves, and
  stay signed in after renaming their own account. Spaces at the start or end of
  a password count.
- Lifting a ban also clears the failed logins, so the address is not banned again at
  once. Signing out after the session ended leads to the login instead of an error.
- Loading the chat badges no longer opens thousands of connections.
- Cloud storage: OneDrive uploads of small files, renewed sign-ins at Google Drive
  and OneDrive, S3 progress. A copy you deleted in the cloud is not uploaded
  again, and neither is the chat replay cache.
- Windows app: the mini player stays on its screen, and signing out also clears
  the playback positions on the PC.
- Apps: a finished clip can be downloaded.

## [0.4.1] - 2026-12-24

First release with the Android and Windows apps. 0.4.0 exists only as a tag and
a container image; its Windows build stopped at a test that compared a short
with a long Windows path.

### Upgrading from 0.3.0

- Back up the data folder and your settings first, while StreamVault is stopped.
- New installations call the database `streamvault.db`. An existing
  `streamrecorder.db` is used as before, nothing has to be renamed; the Docker
  image renames it on the start.
- To go back to 0.3.0 with the Docker image, stop the container and rename
  `data/streamvault.db` to `data/streamrecorder.db`, and `streamvault.db-wal`
  and `streamvault.db-shm` in the same way if they exist. Otherwise 0.3.0 starts
  with an empty database.
- The branch is now called `main` and has a new history, so `git pull` and
  `sudo streamvault update` cannot reach this version from 0.3.0. Update once
  from a fresh clone: `sudo ./install.sh`. With Docker Compose built from source,
  first run `docker compose down` in the old folder, because the containers of
  both folders have the same names. Then move `.env` and `data/` into the new
  clone and run `docker compose up -d --build` there. Later updates work as
  usual again.
- Check who is an administrator. In 0.3.0 an account could keep that role after
  it was demoted or its group lost the user management. Such accounts are not
  corrected automatically: open "Edit user" in the user management for every
  account that must not be an administrator, check its group and save. The role
  then follows from the group.
- `STREAMRECORDER_LOG_DIR` is now `STREAMVAULT_LOG_DIR`.
- `docker-compose.image.yml` needs Docker Compose 2.24 or newer. It passes
  every setting from `.env` on, not only a fixed list.

This is what StreamVault offers in this version:

### Recording

- Automatic recording of Twitch and YouTube channels with Streamlink, yt-dlp
  and FFmpeg, including reconnects and segment salvage.
- Chat is archived next to each recording.
- Disk-space guard that pauses new recordings before the disk fills up.
- Stopping, restarting and updating the services is refused while recordings
  are running, unless it is forced.

### Watching

- VOD player with chat replay in sync with the video, including badges and
  emotes.
- Live playback through your own server (MPEG-TS with HLS fallback), fetched
  only while someone watches.
- Lossless clips cut in the browser.
- OBS overlays for chat and alert sounds.
- Web interface in 12 languages, for desktop, tablet and phone; it can be added
  to the Home Screen.

### Apps

- New: native Android app (Android 10+) and Windows app (Windows 10/11); see
  [docs/APPS.md](docs/APPS.md). On iPhone and iPad use the web interface.
- Recordings with chat replay, live streams, clips and alerts when a channel
  goes live. Administrators also get favorites, a Twitch browser and the
  administration.
- Signing out of the Android app removes the playback positions of the account
  from the device.
- The Windows app reconnects when a live stream is interrupted.
- Optional browser extension that opens a Twitch channel in the Windows app.

### Archive and storage

- Cloud archive on S3-compatible storage, Google Drive, Dropbox, OneDrive or
  WebDAV, with encrypted credentials.
- Retention script for local recordings with a dry run by default.

### Access and privacy

- Roles, groups and per-channel visibility, login rate limits and temporary
  bans, "log out everywhere".
- Enforced Content Security Policy, self-hosted fonts, and access logs without
  query strings.

### Installation and operation

- `install.sh` for Ubuntu 22.04+ and Debian 12+ with systemd services, an Nginx
  site and the `streamvault` command.
- Docker image on `ghcr.io/blackwellcode/streamvault`, set up with one command
  by `install-docker.sh` or started without any configuration, and a Compose
  file that builds from source.
- Optional Redis cache, `/metrics` endpoint and error reporting with Sentry.
- Demo archive for trying StreamVault without recording anything.

### Fixed

- Chat is recorded with Python 3.14 too. On Linux every chat process ended at
  once there.
- A chat process ends together with its recording. A leftover one wrote every
  message twice.
- Renaming a recording keeps the playback positions, and says so when chat,
  preview or title could not be moved along.
- Titles and descriptions you edited are no longer lost when another process
  saves at the same time.
- Deleted recordings disappear from the overview at once, and their chat is no
  longer found by the search.
- After a failed request to Twitch the live status is asked again after 10
  seconds; until now all channels could count as offline for longer. The status
  is also complete with more than 20 live channels.
- Stopping a recording reports an error when nothing was being recorded.
- Results and errors of an action are also shown on pages where they were
  missing.
- Traffic statistics use the time zone of the server, no longer Europe/Berlin.

### Security

- An administrator who is demoted, or whose group loses the user management,
  loses the administrator rights. The last active administrator is protected.
- The chat search, the list of monitored Twitch channels and the viewer counts
  no longer reveal channels an account may not see.
- Links from other websites can no longer show their own text as a message of
  StreamVault.
- The database is readable only by the user StreamVault runs as.
- Old Twitch EventSub messages are rejected, so they cannot be sent again.

## [0.3.0] - 2026-12-24

### Added

- **All-in-one Docker image** `ghcr.io/blackwellcode/streamvault` for amd64 and
  arm64: Nginx, web interface, recorder, worker and live bot in one container,
  started with `docker-compose.image.yml`, without a clone of the repository.
- The image starts without configuration. It generates a random password and
  session key on the first start and keeps them in the `config` volume,
  readable by root only. With an existing database it says so instead of
  offering a password that would not work.
- `TRUSTED_PROXY` tells the image which reverse proxy may report the client
  address, so visitors behind it do not share one login limit.

### Changed

- New minimum versions: Flask 3.1.3, requests 2.34.2, limits 5.8.0,
  boto3 1.44.9, yt-dlp 2026.10.21. Reinstall the requirements after updating.

### Fixed

- `INSTALL.md` starts the local web interface with `python -m WEBUI.webui`;
  the former command failed on its imports.
- `install.sh` no longer needs `sudo` to be installed when it runs as root.
- The administrator named in `VOD_USER` can change the password in the web
  interface. It was compared with `VOD_PASS` although the stored one counts.
- The README states the real default of `VOD_SECURE_COOKIES`.

### Security

- hls.js, mpegts.js and noUiSlider load from the CDN in one fixed version with
  an integrity hash; the browser refuses a changed file.
