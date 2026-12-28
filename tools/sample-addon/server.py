#!/usr/bin/env python3
"""A tiny stream addon for trying out Lantern's addon protocol. Standard library only.

    python3 server.py [port]

Then add http://<this computer's IP>:7000 in Lantern's Settings
(from the Android emulator, use http://10.0.2.2:7000).

It answers every title with the same public test videos. To build a real addon, change find_streams().

It also has a "music" catalog of three made-up shows whose tracks are tones generated on the fly,
so the Music tab and the party features can be tried without any outside site.
To build a real music addon, change MUSIC_SHOWS and find_music().
"""
import io
import json
import math
import re
import struct
import sys
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlsplit

MANIFEST = {
    "id": "app.lantern.sample",
    "name": "Sample addon",
    "version": "1.0.0",
    "description": "Public test streams for every title",
    "resources": ["catalog", "stream"],
    "types": ["movie", "series", "music"],
    "idPrefixes": ["tt", "tmdb:", "mal:", "demo:", "show:"],
    "catalogs": [{"type": "music", "id": "sample-shows", "name": "Sample live shows"}],
}

# Each show: (id, artist, title, venue, date, [track titles], base pitch in Hz)
MUSIC_SHOWS = [
    ("show:1", "The Test Tones", "Live at the Lantern", "Lantern Hall", "2026-11-14",
     ["Opening Hum", "Middle C Shuffle", "Feedback Encore"], 261.63),
    ("show:2", "Sine Language", "Basement Session", "The Basement", "2026-10-02",
     ["Warm Up", "Low End", "Last Call"], 196.00),
    ("show:3", "Square One", "Rooftop Set", "Rooftop Bar", "2026-12-20",
     ["Sunset", "Skyline", "Lights Out"], 329.63),
]


def music_catalog():
    return [
        {"id": sid, "type": "music", "name": title, "artist": artist, "venue": venue, "date": date,
         "description": f"{artist} live at {venue}"}
        for sid, artist, title, venue, date, _, _ in MUSIC_SHOWS
    ]


def find_music(show_id, base):
    """Return music sources for a show. A real addon could instead return
    {"title": "...", "infoHash": "<40 hex chars>", "sources": ["tracker:udp://..."]} for a torrent."""
    for sid, _, _, _, _, tracks, _ in MUSIC_SHOWS:
        if sid == show_id:
            number = sid.split(":")[1]
            return [{
                "name": "Sample tones",
                "tracks": [{"title": t, "url": f"{base}/audio/{number}/{i}.wav"} for i, t in enumerate(tracks)],
            }]
    return []


def tone(show_number, track_number, seconds=20, rate=22050):
    """A short chord that differs per track, so it's easy to hear the queue moving."""
    pitch = MUSIC_SHOWS[show_number - 1][6] * (1 + 0.25 * track_number)
    buffer = io.BytesIO()
    with wave.open(buffer, "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(rate)
        frames = bytearray()
        for n in range(seconds * rate):
            t = n / rate
            fade = min(1.0, t * 4, (seconds - t) * 4)
            value = sum(math.sin(2 * math.pi * pitch * m * t) for m in (1, 1.25, 1.5)) / 3
            frames += struct.pack("<h", int(value * fade * 12000))
        out.writeframes(bytes(frames))
    return buffer.getvalue()

SUBTITLES = """1
00:00:01,000 --> 00:00:06,000
Subtitles from the sample addon are working.

2
00:00:07,000 --> 00:10:00,000
This line stays up so it's easy to spot.
"""


def find_streams(kind, video_id, base):
    """Return stream objects for a title. `video_id` looks like tt1254207, tt0944947:1:2 or mal:5114:3."""
    return [
        {
            "name": "Sample 2160p",
            "title": f"Big Buck Bunny (DASH)\nrequested: {kind} {video_id}",
            "url": "https://dash.akamaized.net/akamai/bbb_30fps/bbb_30fps.mpd",
            "subtitles": [{"id": "en", "lang": "en", "url": f"{base}/subtitles/sample.srt"}],
        },
        {
            "title": "Big Buck Bunny (HLS)",
            "quality": "1080p",
            "url": "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
        },
    ]


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        path = unquote(urlsplit(self.path).path)
        base = "http://" + self.headers.get("Host", "localhost")
        if path == "/manifest.json":
            return self.reply(json.dumps(MANIFEST), "application/json")
        if path == "/catalog/music/sample-shows.json":
            return self.reply(json.dumps({"metas": music_catalog()}), "application/json")
        match = re.fullmatch(r"/stream/music/(.+)\.json", path)
        if match:
            return self.reply(json.dumps({"streams": find_music(match[1], base)}), "application/json")
        match = re.fullmatch(r"/audio/(\d+)/(\d+)\.wav", path)
        if match and 1 <= int(match[1]) <= len(MUSIC_SHOWS):
            return self.reply_bytes(tone(int(match[1]), int(match[2])), "audio/wav")
        match = re.fullmatch(r"/stream/([^/]+)/(.+)\.json", path)
        if match:
            streams = find_streams(match[1], match[2], base)
            return self.reply(json.dumps({"streams": streams}), "application/json")
        if path == "/subtitles/sample.srt":
            return self.reply(SUBTITLES, "application/x-subrip")
        self.send_error(404)

    def reply(self, body, content_type):
        self.reply_bytes(body.encode(), content_type + "; charset=utf-8")

    def reply_bytes(self, data, content_type):
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 7000
    print(f"Sample addon listening on http://0.0.0.0:{port}")
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
