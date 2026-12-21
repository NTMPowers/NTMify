# NTMify

Minimalist Kotlin + Jetpack Compose (Material 3) music player built for **Phones**, **Samsung DeX / Tablets**, **Google TV / Fire TV**, and **Android Auto**.

Current build: **`v1.24`** — [`apk/ntmify_v1.24.apk`](apk/ntmify_v1.24.apk)

## Screenshots

### TV & Samsung DeX (Landscape)
![NTMify TV and DeX Player](docs/screenshots/tv_dex_player.png)

### Playlists
![NTMify Playlists](docs/screenshots/playlists.png)

### Phone (Portrait & Share Browser)
| Player | Network Share Browser |
| :---: | :---: |
| ![NTMify Phone Portrait Player](docs/screenshots/phone_portrait_player.png) | ![NTMify Phone Portrait Share Browser](docs/screenshots/phone_portrait_files.png) |

## Features

- **Multiple audio sources:** Browse and play music from **SMB / TrueNAS network shares** (LAN discovery, Android local network picker, or manual IP), **local storage**, and **USB drives**.
- **Randomized playlists:** Combine folders from any source into shuffled playlists; play any playlist with one tap and remove tracks directly from the player.
- **Background rescan & prune:** Automatically checks playlists in the background after playback starts to pick up newly added files while skipping manually removed tracks. Each playlist also has **Rescan** and **Prune** buttons to refresh on demand or remove offline/missing entries.
- **Synced lyrics:** Displays timed `.lrc` lyric lines directly with playback.
- **Track info OSD:** Shows codec, bitrate/details, and file location.
- **Smooth transitions:** Crossfades artwork (including across different aspect ratios) and preloads upcoming tracks.
- **Display & UX:** Dark and light themes, keep-screen-on toggle, fullscreen artwork mode, and press-back-again exit confirmation.

## Modes

- **Phone (Portrait):** Large artwork-focused player with centered transport controls, top-row Remove & Info icons, collapsible playlist drawer, fullscreen mode, and a compact SMB folder browser.
- **Samsung DeX / Tablet (Landscape):** Left navigation rail with split artwork, live lyrics, and live queue panel.
- **Google TV / Fire TV:** Full D-pad focus navigation across rail, playlists, player controls, and folder browsing, plus a TV banner and double-back exit confirmation.
- **Android Auto:** Simplified 3-button transport bar (**Switch playlist**, **Play/Pause**, **Remove from playlist**) aligned with the Coolwalk small card and full player; steering-wheel media keys skip Next/Previous. Includes one-tap playable **Playlists** and a live-updating **Now playing** queue synced to the active track.

## Build & APKs

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Built APKs are stored in `apk/` using the version-matched naming format:

```text
apk/ntmify_vx.xx.apk
```
