# cnc tv

A lightweight, D-pad-first live television client for **Android TV** and **Android Phones**, powered by **AndroidX Media3 (ExoPlayer)**.

---

## Features

### 1. First-Time Setup Wizard
- **Manifest Configuration**: Enter one or more Stremio-compatible addon `manifest.json` URLs on first launch.
- **Language Filtering**: Choose which channel languages are enabled across the catalog (editable anytime in Settings).
- **Skip Language Selection**: Optionally bypass the per-category language picker and open all enabled channels in a category directly.
- **Accent Theme**: Select from 10 accent color presets with live preview.

### 2. TV Guide, Filtering & Navigation
- **Categories & Quick Lists**: *Recently Viewed*, *All*, *Search* (text & voice input), *My Favourites*, *HD Channels*, and normalized categories (*News*, *Entertainment*, *Movies*, *Sports*, *Kids*, *Music*, etc.).
- **Auto-Hide Overlays**: TV Guide auto-hides after **10 seconds** of inactivity (paused during search), and the Channel Banner auto-hides after **8 seconds** by default (configurable from `3s` to `15s` or `Never`).
- **Channel Zapping**:
  - Physical TV remote `0–9` number entry with 2-second auto-jump.
  - `CH+` / `CH-` (`PROG +/-` / `PAGE_UP` / `PAGE_DOWN`) to step within the active section.
  - Banner `<` and `>` buttons beside TV Guide, plus a virtual `123` Number Pad overlay.
  - Single `Back` press hides TV Guide to fullscreen; pressing `Back` again within 2.5s exits the app.

### 3. Playback Engine & Controls
- **Media3 ExoPlayer**: Supports **MPEG-DASH** (ClearKey & Widevine DRM), **HLS**, and bridge proxy fallback streams.
- **Instant Video Quality Switching**: Forces the highest-bitrate supported track matching the selected resolution and flushes stale buffer immediately so quality switches take effect right away.
- **Multi-Audio Selection**: Switch audio languages per channel or configure a global Preferred Audio Language.
- **Aspect Ratio Modes**: *Fit Screen*, *Fill / Crop*, *16:9*, and *4:3*.
- **Stream Buffer Cache & Live Playback Delay**:
  - *Buffer Cache* (`Low`, `Balanced`, `High`, `Extra High`) controls how far ahead ExoPlayer caches video in RAM.
  - *Live Playback Delay* (`0s` to `30s`) intentionally trails the live edge so segments already exist on the CDN to fill the buffer cache on unstable connections.

### 4. Stream Recording (Android TV & Phone)
- Records live HLS streams starting from the current live edge directly into `Movies/cnc_tv/` (`.mp4` via `MediaExtractor` + `MediaMuxer` for muxed `.ts`, fMP4, and demuxed audio+video streams, with automatic `.ts` fallback if needed).
- Properly clears `MediaStore.Video.Media.IS_PENDING` on stop so recordings are immediately playable on Android TV media players (including TCL Android TV) and phones.

### 5. Phone-Only Features (Disabled on Android TV)
- **Picture-in-Picture (PiP)**: Pressing Home or tapping the PiP icon in the channel banner shrinks playback into a floating PiP window (Android 8.0+).
- **Swipe Gestures**: Vertical swipe on the left half of the video adjusts screen brightness; vertical swipe on the right half adjusts media volume.

### 6. Display & Appearance Customization
- **10 Accent Presets** (including light-contrast text handling for bright accents such as Pure White).
- **Background Opacity (`0%`–`100%`)**: Adjust overlay transparency across menus, banners, and dialogs.
- **Overlay Blur (Android 12+, Optional)**: Toggle GPU `RenderEffect` video blur behind menus and popups (OFF by default for zero overhead on low-end TVs).
- **Launcher Identity**: Switch the launcher app name and icon between `cnc tv` and `Live TV`.

---

## Building Locally

### Prerequisites
- **JDK 17**
- **Android SDK** (`compileSdk 35`, `minSdk 24`, `targetSdk 35`)
- **Gradle Wrapper** (`./gradlew` or `.\gradlew.bat`, included)

### 1. Run Unit Tests
```powershell
.\gradlew.bat testDebugUnitTest
```

### 2. Build Debug APK
```powershell
.\gradlew.bat assembleDebug
# Output: app\build\outputs\apk\debug\app-debug.apk
```

### 3. Build Release APK (R8 Minified & Resource Shrunk)
```powershell
.\gradlew.bat assembleRelease
# Output: app\build\outputs\apk\release\app-release.apk
```

### 4. Sign with Your Local Keystore & Export Release
If you sign with your own release keystore using Android SDK `apksigner`:
```powershell
mkdir -Force releases\0.1
& "$env:ANDROID_HOME\build-tools\35.0.0\apksigner.bat" sign `
  --ks path\to\your-release-key.jks `
  --out releases\0.1\cnctv.apk `
  app\build\outputs\apk\release\app-release.apk
```

### 5. Local GitHub Release Upload (Optional, No GitHub Actions Needed)
Requires [GitHub CLI (`gh`)](https://cli.github.com/):
```powershell
.\scripts\release.ps1 -Tag v0.1.0 -ReleaseApk
```

---

## Release Candidate 2.0.0-rc1 Enhancements

### Playback, EPG & Multi-View
- **XMLTV EPG & Program Reminders**: Streaming `.xml` / `.xml.gz` parser with local caching, Now/Next program display in channel rows and banners, and in-app program reminders with "Tune Now" alerts.
- **Timeshift (Pause/Rewind Live TV)**: Configurable Media3 back-buffer (`Off`, `5 Min`, `15 Min`, `30 Min`) with remote Rewind/Forward and banner seek controls.
- **Multi-View (2x2 Split-Screen)**: Watch up to 4 live channels simultaneously with D-pad audio-focus switching, `CH+/-` tile channel cycling, and click-to-fullscreen promotion.
- **Auto-Reconnect & Stream Failover**: 15s buffering stall watchdog and exponential backoff retries (`2s`–`32s`) across direct and bridge fallback sources.
- **In-Player Controls**: Embedded subtitle/closed-caption track picker & live cue overlay, quick aspect-ratio toggle, and countdown sleep timer (`15m`–`120m`).

### DVR & External Storage
- **Background & Scheduled DVR**: Foreground `DvrRecordingService` keeps recordings active across channel switches and backgrounding, with scheduled timers and configurable pre-roll/post-roll buffers.
- **Recordings Library & Storage Quota**: Browse, play/resume (with saved playback positions), rename, and delete recordings, plus automatic oldest-file cleanup when exceeding the configured GB quota.
- **External USB / SAF Storage**: Pick any USB drive, SD card, or SAF-mounted network directory via `ACTION_OPEN_DOCUMENT_TREE` with automatic fallback to `Movies/cnc_tv`.

### Channel Management, Security & Architecture
- **Custom Groups, Hiding & Renumbering**: Long-press any channel to manage favourites, create/assign custom groups, assign custom numbers (`1–9999`), or hide/restore channels.
- **Parental Controls (4-Digit PIN)**: SHA-256 hashed PIN lock for individual channels, categories, and Settings.
- **Backup, Restore & Phone QR Setup**: Export/import versioned JSON backups and push Manifest/EPG/Backup config from a phone over local Wi-Fi via an embedded QR setup server.
- **Android TV Home Screen Integration**: Publishes a Favourites & Recent preview row via `TvContract` with `cnctv://channel/*` deep links.
- **Remote `channel_rules.json` & Stream Health Checker**: Fetch updated language classification rules with bundled offline fallback, probe channels for dead streams, and deduplicate stream URLs.
- **Modular Controllers**: Extracted `AppStateStore`, `KeyEventController`, `ChannelOptionsController`, `ReminderController`, and `SleepTimerController`.
