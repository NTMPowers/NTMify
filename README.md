# NTMify

Minimalist Kotlin + Jetpack Compose (Material 3) music player built for **Phones**, **Samsung DeX / Tablets**, **Google TV / Fire TV**, and **Android Auto**.

Current build: **`v1.50`** — [`apk/ntmify_v1.50.apk`](apk/ntmify_v1.50.apk)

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
- **Network share authentication:** Tries guest access first on new shares and prompts for a username and password if declined; remembers the last used mode and encrypts saved passwords on-device using Android Keystore. Tap the edit icon on any share card to rename, switch between guest and signed-in access, update credentials, or remove a saved share.
- **Randomized playlists:** Combine folders from any source into shuffled playlists; play any playlist with one tap and remove tracks directly from the player.
- **Background rescan & prune:** Automatically checks the active playlist in the background after playback starts (2-hour cooldown) to pick up newly added files while skipping duplicates and manually removed tracks. Playlist cards show the skipped duplicate count next to the track count and include **Rescan** and **Prune** buttons with live progress.
- **Synced lyrics:** Displays timed `.lrc` lines and word-level `<mm:ss.xx>` highlighting (including blank `CLEAR` pauses) in a fixed-height caption so artwork never shifts; tap any line in the full lyrics panel to seek.
- **Track info OSD:** Shows codec, bitrate/details, and file location.
- **Smooth transitions:** Crossfades artwork (including across different aspect ratios) and preloads upcoming tracks.
- **Display & UX:** Dark and light themes, keep-screen-on toggle, fullscreen artwork mode, and press-back-again exit confirmation.

## Modes

- **Phone (Portrait):** Large artwork-focused player with centered transport controls, top-row Remove & Info icons, collapsible playlist drawer, fullscreen mode, and a compact SMB folder browser.
- **Samsung DeX / Tablet (Landscape):** Left navigation rail with split artwork, live lyrics, and live queue panel.
- **Google TV / Fire TV:** Full D-pad focus navigation across rail, playlists, player controls, lyrics (lands on the active line), and folder browsing, plus a TV banner and double-back exit confirmation. Hold Up/Down in the queue to smoothly scroll faster through long playlists. Fire TV remote shortcuts: on the Player, press **Menu** to toggle Lyrics and hold **Menu** to toggle Track Info; on Playlists and network share cards, hold **OK** or press **Menu** to enter a card's buttons (**Back** exits the card); when the delete Undo OSD is visible, press **Enter** or **Back** to undo.
- **Android Auto:** Simplified 3-button transport bar (**Switch playlist**, **Play/Pause**, **Remove from playlist**) aligned with the Coolwalk small card and full player; steering-wheel media keys skip Next/Previous. Briefly shows the new playlist name in place of the song title when switching playlists, with one-tap playable **Playlists** and a live **Now playing** queue.

## Build & APKs

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Built APKs are stored in `apk/` using the version-matched naming format:

```text
apk/ntmify_vx.xx.apk
```
