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

## Windows app

`desktop/` is a Windows version of Lantern built with Compose Desktop. It shares the Android app's plain-Kotlin
code (catalogs, addons, stream grouping by language, watch rules and the browse, detail and music view models)
straight from `app/src/main/java`, so both behave the same. Only the screens, the player and storage are its own.

**Install it:** open GitHub → Actions → **Build Windows app** → the latest run → Artifacts →
`lantern-windows-installer`. Unzip it and run the `.msi` (or the `.exe`). It installs for your user only, with a
Start menu entry and a desktop shortcut. Each build's version comes from its run number, so a newer installer
upgrades the old one.

**VLC is required.** Video and music play through libVLC, which handles MKV, HEVC, AC3 and DTS. Install the
64-bit VLC from [videolan.org](https://www.videolan.org/vlc/) first. Lantern finds it by itself.

**TMDB:** there's no compiled-in key on Windows. Paste one in Settings; it's stored on the PC only.

**Where things live:** addons, watch history and settings are in `%APPDATA%\Lantern`. If the app ever closes
unexpectedly, `crash.log` in that folder says why.

**Differences from the TV app**

- Mouse and keyboard: Space plays or pauses, ←/→ seek 10 seconds, ↑/↓ change volume, M mutes, F or a
  double-click toggles full screen, Esc goes back.
- Only the `Referer` and `User-Agent` stream headers are sent, because libVLC can't send others. Streams
  that need other headers may not play.
- No torrent engine: music shows that are torrent-only say so instead of playing. Direct links and mixes work.
- Music plays track after track, not gaplessly.

**Build it yourself:** with JDK 17 or later, `./gradlew -p desktop run` starts it, and
`./gradlew -p desktop packageMsi` makes an installer in `desktop/build/compose/binaries/main/msi`.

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
├── data/addon/MusicProtocol.kt   Music catalogs and sources from addons
├── data/torrent/          Audio-only torrent engine and the data source that streams from it
├── player/                ExoPlayer, D-pad overlay, audio tracks, subtitles; music queue and now-playing screen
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

## Live music

The Music tab lists shows from any installed addon whose manifest includes the `music` type. Music addons
are added in Settings like any other addon. Add two things to the manifest:

```json
{
  "resources": ["catalog", "stream"],
  "types": ["music"],
  "catalogs": [{ "type": "music", "id": "shows", "name": "Live shows" }]
}
```

**`GET /catalog/music/{catalogId}.json`** lists shows. Only `id` and `name` are required.

```json
{ "metas": [{ "id": "show:1", "name": "Live at the Hall", "artist": "Band", "venue": "The Hall",
              "date": "2026-11-14", "poster": "https://example.com/art.jpg" }] }
```

**`GET /stream/music/{showId}.json`** returns ways to play the show, in any of three shapes:

```json
{ "streams": [
  { "name": "FLAC", "tracks": [{ "title": "Opener", "url": "https://example.com/1.flac" }] },
  { "title": "One track", "url": "https://example.com/set.mp3" },
  { "title": "Whole show", "infoHash": "<40 hex characters>", "sources": ["tracker:udp://tracker.example:80"] }
] }
```

Lantern plays the first set of direct links if there is one, and otherwise the first torrent.

**Torrents are for music only.** Film and series addons still never play torrents. A music torrent is
opened with libtorrent4j, and only its audio files (FLAC, MP3, OGG, Opus, M4A, AAC, WAV, AIFF) are downloaded,
in running order. Every other file, video included, is skipped. Add `"fileIdx"` to play one file instead of
the whole show. Downloads go to the app's cache folder and are deleted when you leave the player, and seeding
is capped at 200 KB/s while a show plays.

**Party features.** A show plays as one gapless queue. **Shuffle** on a row builds a 40-track mix from up
to eight random shows in that row, never playing the same show twice in a row when it can avoid it. Mixes
use direct links only, because opening several torrents at once takes too long. The now-playing screen
shows the artwork, band, venue, date and the next three tracks, and keeps the TV awake.

The sample addon includes three made-up shows with generated tones, so all of this can be tried locally.

The guards that keep torrents audio-only, and what a change to each would allow, are listed in
[docs/torrent-risks.md](docs/torrent-risks.md).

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
  titles and image links. The one exception is a music torrent, which has to be written to the cache folder
  while it plays; it is deleted when the music player closes.
- **Plain HTTP is allowed**, because self-hosted addons rarely have certificates. TMDB and Tenrai stay HTTPS-only.
- **`targetSdk` is 36**, because targeting 37 needs a runtime permission to reach addons on the home network.
- **Streams are grouped by audio language.** The picker shows English, Japanese and Korean streams first,
  then streams with no language tag, then streams with several languages, then other languages. A stream only
  counts as English if it mentions no other language, so dual-audio releases such as "Hindi + English" sit
  under "Several languages". Addons have no standard language field, so
  Lantern reads tags in the stream's name ("ITA", "Hindi", "🇫🇷", "Dual Audio"). In files with several audio
  tracks, the player starts on English for films and series, and Japanese for anime. The rules are in
  `domain/AudioLanguage.kt`.
- **Codec support comes from the device.** Some TVs can't decode DTS, AC3 or 10-bit video in MKV files.

This product uses the TMDB API but is not endorsed or certified by TMDB. Tenrai is an unofficial MyAnimeList API.
It replaced Jikan, whose public service closed in October 2026; the data format is the same.
