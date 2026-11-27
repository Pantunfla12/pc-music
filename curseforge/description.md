# PC Music

**See what is playing on your PC without leaving Minecraft.**

PC Music shows the song you are listening to in a vanilla-style card, and lets you control playback and volume from inside the game. It works with **Spotify, YouTube / YouTube Music in the browser, and any app that appears in the Windows media controls** (the media widget next to the volume flyout).

No account, no login, no Premium required.

## Features

- **Now-playing card** in the style of the vanilla music toast: album art, song, artist and a progress bar. Long names scroll so you can read them completely.
- **Shows up when the song changes** and when you resume a paused song.
- **Always show** the card if you want: in game, on the pause menu only, or both. You can choose whether it stays while your music is paused.
- **Position**: any corner, or drag it anywhere on screen. It stays in place at any resolution.
- **Size**: follows your GUI Scale, or pick 1 to 5. Optional maximum width.
- **Media player screen** (press **U**): album art, track info, progress, previous / play-pause / next.
- **Per-app volume**: change only the music app's volume (Windows volume mixer). Your system volume is not touched.
- **Key bindings** for play/pause, next, previous, volume up/down and mute (unbound by default, set them in Controls > PC Music).
- **Minecraft's own music stops** automatically while your PC is playing, and comes back when you pause.
- Every option has a tooltip explaining what it does.

## Requirements

- **Windows 10 or 11** (uses the Windows media and audio APIs). On other systems the mod stays idle.
- NeoForge for Minecraft 26.3.
- Client-side only. Not needed on servers.

## Notes

- Volume control works for apps that Windows identifies by name (Spotify, Chrome, Edge...). Some apps (Firefox, for example) may report an internal ID instead; for those, the volume slider is unavailable but everything else works.
- The mod talks to Windows through Java's standard Foreign Function API. It does not ship or download any native files.

## Settings

Open the player with **U** and click the gear icon, or go to **Mods > PC Music > Config**.
