# PC Music

NeoForge client mod for Minecraft 26.3 that shows what is playing on your PC (Spotify, browser, any Windows media app) in a vanilla-style card, with playback and per-app volume controls.

Windows only. See [curseforge/description.md](curseforge/description.md) for the full feature list.

## How it works

- `media/WinRt.java` – minimal Windows Runtime / COM interop on the Java Foreign Function & Memory API (no native binaries).
- `media/MediaMonitor.java` – polls the Global System Media Transport Controls on a background thread.
- `media/AppVolume.java` – per-application volume through the Core Audio session API.
- `client/` – card renderer, player screen, settings screen and position editor.

## Building

Requires JDK 25.

```
./gradlew build
```

The jar is written to `build/libs/`.

## License

MIT, see [LICENSE](LICENSE).
