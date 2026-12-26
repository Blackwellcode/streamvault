# StreamVault apps

StreamVault comes with two native apps for your own server. Pick the row that
matches your device:

| Device | What to use | File |
| :--- | :--- | :--- |
| Android phone or tablet (Android 10+) | [Android app](#android-app) | `StreamVault-Android.apk` |
| Windows 10/11 PC (64-bit) | [Windows app](#windows-app) | `StreamVault-Windows-Setup.exe` |
| iPhone or iPad | [Web interface on the Home Screen](#iphone-and-ipad) | nothing to download |
| Linux, macOS, everything else | Web interface in the browser | nothing to download |

**The mobile app is Android only.** There is no iOS app; on an iPhone or iPad
you use the normal web interface.

The files are attached to every
[release](https://github.com/Blackwellcode/streamvault/releases/latest),
together with `SHA256SUMS.txt`. Both apps are in English.

## Before you start

You need a running StreamVault server (see [INSTALL.md](../INSTALL.md)) and an
account on it. The apps contain no server address and no account: you enter
both on first start.

**Server address**, as you type it into the app:

| Where the server is | Example | Connection |
| :--- | :--- | :--- |
| Home network, installed with `install.sh` | `192.168.1.20` | http |
| Home network, Docker | `192.168.1.20:8090` | http |
| Internet | `vault.example.com` | https, required |

The apps refuse plain http to a public address, because it would send your
password unencrypted. Private addresses, names such as `vault.local` and
Tailscale addresses count as home network. How to set up HTTPS:
[INSTALL.md](../INSTALL.md#https).

## Android app

<p>
<img src="screenshots/android_home.png" alt="Android app: start page" width="240">
<img src="screenshots/android_channel.png" alt="Android app: channel page" width="240">
<img src="screenshots/android_player.png" alt="Android app: player with chat replay" width="240">
</p>

### Install

1. Open the [latest release](https://github.com/Blackwellcode/streamvault/releases/latest)
   on your phone and download **`StreamVault-Android.apk`**.
2. Tap the downloaded file. Android asks once whether your browser may install
   apps: open the settings it offers, allow it, and go back.
3. Tap **Install**, then **Open**.
4. Enter the server address, your username and your password.

**Update:** download the APK of the new release and install it over the old
one. Your sign-in stays. **Uninstall:** like any other app.

### What it does

- Recordings with synchronized chat replay, live streams, clips
- Picture-in-picture and background audio
- Cut clips and save them to the gallery, also from a quick settings tile
- Notifications when a channel goes live, chosen for each channel. While the app
  is closed, Android checks about every 15 minutes
- Settings for the look, playback speed, seek distance, playing the next part
  automatically, chat over the video and normalized volume

Only for administrators:

- Browse Twitch (needs `TWITCH_CLIENT_ID` and `TWITCH_CLIENT_SECRET` in the server
  configuration)
- Favorites: the star menu of a channel remembers it, turns on its alert or has
  the server record it
- Administration of channels, recordings, users, IP bans, clips and backups

## Windows app

![Windows app: start page](screenshots/desktop_home.png)

### Install

1. Download **`StreamVault-Windows-Setup.exe`** from the
   [latest release](https://github.com/Blackwellcode/streamvault/releases/latest).
2. Start it. The installer is not code-signed, so Windows may show
   *"Windows protected your PC"*. Compare the checksum first (see below), then
   choose **More info → Run anyway**.
3. Follow the installer. It installs for your user only and needs no
   administrator rights. Java and VLC are included.
4. Start **StreamVault** from the Start menu and enter the server address, your
   username and your password.

Check the download in PowerShell; the result must match the line in
`SHA256SUMS.txt`:

```powershell
Get-FileHash .\StreamVault-Windows-Setup.exe -Algorithm SHA256
```

`StreamVault-Windows.msi` is the same app for unattended installation:
`msiexec /i StreamVault-Windows.msi /qn`.

**Update:** run the setup of the new release. **Uninstall:** Windows Settings →
Apps → StreamVault. Turn off *Start with Windows* and sign out in the app first.
Your clips in `Videos\StreamVault`, the app data in
`%LOCALAPPDATA%\StreamVault-Desktop` and the registry key for `streamvault://`
links (`HKCU\Software\Classes\streamvault`) stay; delete them if you no longer
want them.

### What it does

- Recordings with synchronized chat replay, live streams, clips, search
- Mini player, tray icon, start with Windows
- Notifications when a channel goes live, chosen for each channel, while the app
  is running (also in the tray)
- Shows recordings from the server and from a folder on this PC in one list
- Settings for the look, playback, chat, clips, storage and alerts

Only for administrators:

- Twitch browser and favorites, as in the Android app. The favorites are stored
  on the server, so phone and PC show the same ones, and the alert of each
  channel applies to both
- Administration of channels, recordings, users, IP bans, clips and backups

| Channel | Admin |
| :---: | :---: |
| ![Channel page](screenshots/desktop_channel.png) | ![Admin page](screenshots/desktop_admin.png) |

### Browser extension (optional)

Adds the button **Open in StreamVault** to Twitch channel pages. It works in
Chrome, Edge, Brave and other Chromium browsers on the PC with the Windows app.

1. Start the Windows app once.
2. Download `StreamVault-Browser-Extension.zip` from the release and unpack it
   into a folder that you keep.
3. Open `chrome://extensions` (Edge: `edge://extensions`), turn on **Developer
   mode**, choose **Load unpacked** and select the folder.

The extension runs on twitch.tv only and sends nothing anywhere: the button is
a `streamvault://` link that Windows hands to the app.

## iPhone and iPad

There is no iOS app. The web interface has its own phone layout and can be put
on the Home Screen, where it opens like an app:

1. Open your StreamVault address in **Safari** and sign in.
2. Tap **Share**, then **Add to Home Screen**.

## Privacy

- No analytics, no advertising, no crash reports.
- Like the web interface, the chat view loads emotes and badges from other
  services such as the Twitch CDN and 7TV, and live previews from Twitch.
- The session is stored encrypted on the device (Android Keystore, Windows
  DPAPI). The password itself is not stored.

## If something does not work

| Problem | Solution |
| :--- | :--- |
| The app cannot reach the server | Open the same address in the browser of the same device. If that fails too, check the network, the firewall and the port. |
| The app asks for https | The address is public. Set up [HTTPS](../INSTALL.md#https), or use a VPN such as Tailscale and enter the private address. |
| Sign-in fails although the password is right | After several failed attempts the server blocks further attempts for a while. Wait and try again. |
| Signed in, but sent back to the sign-in page on http | `VOD_SECURE_COOKIES=true` is set on a server without HTTPS. |
| Android refuses the update | The installed APK has a different signature, for example because you built it yourself. Uninstall it first. |

## Build the apps yourself

You need JDK 21. The first build downloads Gradle and all libraries.

**Android** (also needs the Android SDK; set `ANDROID_HOME`):

```bash
cd apps/android
./gradlew testDebugUnitTest assembleRelease
# app/build/outputs/apk/release/app-release.apk
```

Without a release key the build is signed with the debug key of your computer.
For your own key set `ANDROID_KEYSTORE_FILE` (PKCS12),
`ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_ALIAS`.

**Windows** (only on Windows, PowerShell):

```powershell
cd apps\desktop
powershell -ExecutionPolicy Bypass -File .\scripts\vlc-bundle.ps1 -Download
.\gradlew.bat test packageExe packageMsi
# build\compose\binaries\main\exe and ...\msi
```

`.\gradlew.bat run` starts the app without an installer.

A `v*` tag builds everything on GitHub (`.github/workflows/apps.yml`) and
attaches it to a draft release. The repository needs the secrets
`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_ALIAS`
for that.

## License

The source code of the apps is [MIT](../LICENSE). The finished Windows package
contains vlcj 4 and is therefore distributed as a whole under the GNU GPL
version 3. The package includes the licence text as `COPYING-GPLv3.txt`; the
other components and their licences are listed in
[NOTICE.txt](../apps/desktop/packaging/NOTICE.txt).
