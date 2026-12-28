# Lantern

An ad-free catalog browser and video player for Android TV and Google TV that also runs on phones and
tablets. Kotlin, Compose for TV and
Media3. It streams everything, stores no media, and contains no analytics or tracking SDKs.

## Run it

1. Open this folder in a current Android Studio that supports AGP 9.5, with SDK platform 37.1 installed.
2. Optional: copy `local.properties.example` to `local.properties` and set `TMDB_API_KEY`.
   Without a key, films and series show two bundled open films and a sample series. Anime needs no key.
3. Run the `app` configuration on an Android TV or phone, real or emulated (Android 7.0 or later).

To use your own phone, turn on Developer options and USB debugging, then connect it by cable.

**Without Android Studio:** push this folder to a GitHub repository. The included workflow builds the app,
and the APK appears under Actions → the latest run → Artifacts. Download it on your phone, unzip it and
install it. To let new versions install over old ones, add a repository secret named `SIGNING_KEY` containing a
base64-encoded PKCS12 keystore (alias `lantern`, password `lantern-signing`). Without it, each run signs with
a new key and you have to uninstall the old version first.
To use TMDB there, add the key as a repository secret named `TMDB_API_KEY`.

From a terminal: `./gradlew :app:assembleDebug`, or `./gradlew :app:testDebugUnitTest` for the tests.

`local.properties` is git-ignored. On CI, set a `TMDB_API_KEY` environment variable instead. The key is
compiled into the APK, so anyone you give the APK to can extract it.

## Structure

```
app/src/main/java/app/lantern/tv/
├── LanternApp.kt          Application and the hand-written dependency graph
├── MainActivity.kt        Navigation: main → detail → player
├── domain/                Pure Kotlin: models, quality/format detection, watch-progress rules
├── data/
│   ├── CatalogHub.kt      Combines metadata sources; search tolerates one failing
│   ├── addon/             Address handling, protocol parser, parallel stream resolver
│   ├── jikan/             Anime (Tenrai API, Jikan format): rate limiting, retries, episodes
│   ├── tmdb/              Films and series
│   ├── demo/              Bundled fallback catalog
│   ├── db/                Room: watch history and installed addons
│   └── net/               HTTP client, rate limiter, in-memory cache
├── player/                ExoPlayer, D-pad overlay, audio tracks, subtitles
└── ui/                    Theme, shared components, browse, search, detail, settings
tools/sample-addon/        A runnable addon for testing (Python standard library only)
```

To add another metadata source, implement `CatalogRepository` and register it in `AppContainer`.

## Addon protocol

An addon is any HTTP server with these two routes.

**`GET /manifest.json`**

```json
{
  "id": "com.example.addon",
  "name": "Example",
  "version": "1.0.0",
  "resources": ["stream"],
  "types": ["movie", "series"],
  "idPrefixes": ["tt", "mal:"]
}
```

`types` and `idPrefixes` decide which titles the addon is asked about. Leave them out to be asked about all.

**`GET /stream/{type}/{id}.json`**

```json
{
  "streams": [
    {
      "name": "Example 1080p",
      "title": "Shown underneath the name",
      "quality": "1080p",
      "url": "https://cdn.example.com/video.m3u8",
      "subtitles": [{ "url": "https://cdn.example.com/en.vtt", "lang": "en", "label": "English" }],
      "behaviorHints": { "proxyHeaders": { "request": { "Referer": "https://example.com" } } }
    }
  ]
}
```

Only `url` is required. If `quality` is missing, it is read from the name or title. Entries without a direct
HTTP(S) link, such as torrents, are hidden and counted in the picker.

| Title | `type` | `id` |
|---|---|---|
| Film (TMDB) | `movie` | `tt1254207`, or `tmdb:10378` if the addon doesn't accept IMDb ids |
| Episode (TMDB) | `series` | `tt0944947:1:2`, or `tmdb:1399:1:2` |
| Anime episode | `series` or `anime` | `mal:5114:3` |
| Anime film | `movie` or `anime` | `mal:32281` |

Try it with the sample addon:

```
python3 tools/sample-addon/server.py
```

In Settings, add `http://<your computer's IP>:7000` (with the phone or TV on the same network), or `http://10.0.2.2:7000` from the emulator.

## Remote control in the player

| Key | Controls hidden | Controls showing |
|---|---|---|
| OK | Play or pause, and show controls | Press the focused button |
| Left / Right | Seek 10 seconds | Move, or seek when the timeline is focused |
| Up / Down | Show controls | Move |
| Back | Leave the player | Close the panel, then the controls |
| Media keys | Always work | Always work |

## Touch controls on phones and tablets

The same APK picks its layout when it starts: a side rail and focus states on TVs, tabs and scrolling pages
elsewhere. The player turns to landscape and hides the system bars.

| Gesture | Action |
|---|---|
| Tap | Show or hide the controls |
| Double-tap left or right half | Seek 10 seconds back or forward |
| Tap or drag the timeline | Jump to that point |

## Decisions worth knowing

- **No media on disk.** The player has no cache, and artwork is cached in memory only. Room stores progress,
  titles and image links.
- **Plain HTTP is allowed**, because self-hosted addons rarely have certificates. TMDB and Tenrai stay HTTPS-only.
- **`targetSdk` is 36**, because targeting 37 needs a runtime permission to reach addons on the home network.
- **Codec support comes from the device.** Some TVs can't decode DTS, AC3 or 10-bit video in MKV files.

This product uses the TMDB API but is not endorsed or certified by TMDB. Tenrai is an unofficial MyAnimeList API.
It replaced Jikan, whose public service closed in October 2026; the data format is the same.
