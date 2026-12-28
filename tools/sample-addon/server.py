#!/usr/bin/env python3
"""A tiny stream addon for trying out Lantern's addon protocol. Standard library only.

    python3 server.py [port]

Then add http://<this computer's IP>:7000 in Lantern's Settings
(from the Android emulator, use http://10.0.2.2:7000).

It answers every title with the same public test videos. To build a real addon, change find_streams().
"""
import json
import re
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlsplit

MANIFEST = {
    "id": "app.lantern.sample",
    "name": "Sample addon",
    "version": "1.0.0",
    "description": "Public test streams for every title",
    "resources": ["stream"],
    "types": ["movie", "series"],
    "idPrefixes": ["tt", "tmdb:", "mal:", "demo:"],
}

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
        match = re.fullmatch(r"/stream/([^/]+)/(.+)\.json", path)
        if match:
            streams = find_streams(match[1], match[2], base)
            return self.reply(json.dumps({"streams": streams}), "application/json")
        if path == "/subtitles/sample.srt":
            return self.reply(SUBTITLES, "application/x-subrip")
        self.send_error(404)

    def reply(self, body, content_type):
        data = body.encode()
        self.send_response(200)
        self.send_header("Content-Type", content_type + "; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 7000
    print(f"Sample addon listening on http://0.0.0.0:{port}")
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()
