# Lantern: torrent risk notes

Notes on the music torrent feature on the `live-music` branch: what keeps it audio-only, which lines a fork
would need to change to make it a general torrent player, and the decisions behind it.
Line numbers are from the first `live-music` commit and will drift as the code changes, so search for the names too.

## Decision

Lantern ships a torrent engine (libtorrent4j) for **live music only**. Limits in the app's own code can't
stop a fork: anyone can remove them. This was accepted knowingly, because torrent engines and clients
(libtorrent4j, LibreTorrent, Stremio) are already freely available.

Alternatives considered and set aside for now:

1. **Direct links only.** Remove `data/torrent/` and the libtorrent4j dependency. Nothing is left for a fork to unlock.
2. **Server-side torrents.** Your own addon server downloads torrents and gives Lantern plain HTTP links.
   The app stays HTTP-only, and the torrent code can stay out of the public repo.

## The guards (removing these widens what torrents can do)

| File | Lines | What it guards | If removed |
|---|---|---|---|
| `data/addon/AddonProtocol.kt` (`parseStream`) | 109–110 | The film/series parser drops anything without an HTTP link | Any addon could serve torrents for every TMDB film and show. **Biggest risk.** |
| `domain/Music.kt` (`audioExtensions`, `isAudio`, `isPlayable`) | 70–79 | Allowlist of audio extensions | Any file type gets through, including video |
| `domain/Music.kt` (`setlist`) | 85 | Keeps only allowlisted files for whole-show torrents | Same as above |
| `data/torrent/TorrentEngine.kt` (`openShow`) | 60–61 | Picks files using the allowlist, including a single `fileIdx` | A single chosen video file would be allowed |
| `data/torrent/TorrentEngine.kt` (`openShow`) | 63 | Stops torrents that contain no audio | Video-only torrents would be allowed |
| `data/torrent/TorrentEngine.kt` (`openShow`, `start`) | 69, 89 | Every file starts as `IGNORE`; only audio is switched on | Every file in the torrent would download |

The film parser (`AddonProtocol.kt` 109–110) predates the music branch. Lantern has always hidden torrents
from films and series. Once a torrent engine ships in the app, though, editing those two lines is enough to
turn torrents on for films.

## Supporting limits (not guards, but they reduce impact)

- `TorrentEngine.kt` line 41: upload capped at 200 KB/s.
- `TorrentEngine.kt` lines 101 and 107–108: downloads are deleted. `MusicPlayerViewModel.kt` line 215 calls
  this when the player closes, so no library of files builds up.
- `MusicPlayerViewModel.kt` has no video surface, so a disguised video would only play its sound.

## The capability itself

- `data/addon/MusicProtocol.kt` line 76 is the only place `infoHash` is read.
- `app/build.gradle.kts` lines 123–126 add libtorrent4j. Removing them and the `data/torrent/` folder
  takes torrents out of Lantern completely (alternative 1 above).

## Known gaps

- **File names are trusted.** A video renamed to `.mp3` would pass the allowlist and download.
  Possible fix: check each file's first bytes once they arrive, and stop the torrent if they look like a
  video container (MKV, MP4 with a video track, AVI).
- **"Music" is just a label.** Any addon can declare the `music` type. The real limits are the code-level
  guards above.
- **Concert video in torrents is blocked on purpose.** Code can't tell a concert film from a movie, so allowing
  video through would make the engine a general video torrent player. Concert video should come from
  direct links instead (planned option: a `"video": true` music source that opens in the existing video player).

## Tripwire tests

The tests in `app/src/test/java/app/lantern/tv/MusicTest.kt` fail if the film parser starts accepting
torrents or the allowlist starts accepting video:

- line 37: `film streams still hide torrents`
- line 75: `only playable audio is picked, in running order`
- line 89: `videos are never treated as audio`

A fork can delete these too. They're there to catch accidental changes in your own repo, which works best
if CI runs `./gradlew :app:testDebugUnitTest` on every push.
