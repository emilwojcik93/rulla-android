#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""A stand-in for the sign-in and the lists of YouTube and Google, for tests of the account. Standard library only.

    python3 tests/standin.py [PORT]                 (8765 without it)

Build the app with -PaccountServer=http://10.0.2.2:PORT (an emulator) or with `adb reverse tcp:PORT tcp:PORT` and
http://127.0.0.1:PORT. Every name, title and token here is made up; all of them hold "standin", so that a search of
the logs finds them. The films are public films of the Blender Foundation.

The part of the person: /approve confirms the code, /deny refuses it (the page /activate has both). /fail and /work
make the lists fail and work again. It prints each request.
"""
import json
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, urlsplit

FILMS = ["aqz-KE-bpKQ", "eRsGyueVLvQ", "R6MlUcmOul8"]
CHANNELS = [("UCstandin00000000000001x", "Standin channel one"), ("UCstandin00000000000002x", "Standin channel two")]
PRIVATE = "PLstandinprivate0000000000000000001"
ACCESS, REFRESH, CODE = "standin-access-token", "standin-refresh-token", "STAN-DINX"
state = {"answer": None, "fail": False}


def text(value):
    return {"simpleText": value}


def video(n, percent=None):
    overlays = [{"thumbnailOverlayTimeStatusRenderer": {"style": "DEFAULT", "text": text("10:34")}}]
    if percent:
        overlays.append({"thumbnailOverlayResumePlaybackRenderer": {"percentDurationWatched": percent}})
    channel, name = CHANNELS[n % len(CHANNELS)]
    return {"tileRenderer": {
        "contentType": "TILE_CONTENT_TYPE_VIDEO",
        "onSelectCommand": {"watchEndpoint": {"videoId": FILMS[n]}},
        "header": {"tileHeaderRenderer": {
            "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/%s/hqdefault.jpg" % FILMS[n]}]},
            "thumbnailOverlays": overlays}},
        "metadata": {"tileMetadataRenderer": {"title": text("Standin film %d" % (n + 1)), "lines": [
            {"lineRenderer": {"items": [{"lineItemRenderer": {"text": {"runs": [{"text": name,
                "navigationEndpoint": {"browseEndpoint": {"browseId": channel}}}]}}}]}},
            {"lineRenderer": {"items": [{"lineItemRenderer": {"text": text("standin views")}}]}}]}}}}


def playlist(list_id, title):
    return {"tileRenderer": {"contentType": "TILE_CONTENT_TYPE_PLAYLIST",
                             "onSelectCommand": {"browseEndpoint": {"browseId": "VL" + list_id}},
                             "metadata": {"tileMetadataRenderer": {"title": text(title)}}}}


def surface(content):
    return {"contents": {"tvBrowseRenderer": {"content": {"tvSurfaceContentRenderer": {"content": content}}}}}


def grid(items):
    return surface({"gridRenderer": {"items": items}})


def film_list(numbers, percent=None):
    return surface({"twoColumnRenderer": {"rightColumn": {"playlistVideoListRenderer": {
        "contents": [video(n, percent) for n in numbers]}}}})


def shelf(title, numbers):
    return {"shelfRenderer": {"title": text(title),
                              "content": {"horizontalListRenderer": {"items": [video(n) for n in numbers]}}}}


def browse(browse_id):
    if browse_id == "default":
        return surface({"sectionListRenderer": {"contents": [shelf("Standin row", [0, 1, 2])]}})
    if browse_id == "FEsubscriptions":
        tabs = [{"tabRenderer": {"content": {"tvSurfaceContentRenderer": {"content": {
            "gridRenderer": {"items": [video(1)]}}}}}}]
        tabs += [{"tabRenderer": {"title": name, "endpoint": {"browseEndpoint": {"browseId": channel}}}}
                 for channel, name in CHANNELS]
        return {"contents": {"tvBrowseRenderer": {"content": {"tvSecondaryNavRenderer": {"sections": [
            {"tvSecondaryNavSectionRenderer": {"tabs": tabs}}]}}}}}
    if browse_id == "FEplaylist_aggregation":
        return grid([playlist(PRIVATE, "Standin private list")])
    if browse_id == "FEhistory":
        return grid([video(2, 40)])
    if browse_id == "VLWL":
        return film_list([1])
    if browse_id == "VLLL":
        return film_list([2])
    if browse_id == "VL" + PRIVATE:
        return film_list([0, 1])
    return surface({})


class Handler(BaseHTTPRequestHandler):
    def reply(self, body, status=200, kind="application/json"):
        data = (body if isinstance(body, str) else json.dumps(body)).encode()
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *args):
        pass

    def do_GET(self):
        url = urlsplit(self.path)
        base = "http://" + self.headers["Host"]
        print("GET", url.path, dict(parse_qsl(url.query)) if url.path.startswith("/api/") else "", flush=True)
        if url.path == "/tv":
            self.reply('<html><script id="base-js" src="/script.js"></script></html>', kind="text/html")
        elif url.path == "/script.js":
            self.reply('var a={clientId:"standin-1.apps.googleusercontent.com",Xy:"standinsecret"};', kind="text/javascript")
        elif url.path == "/activate":
            self.reply('<meta name="viewport" content="width=device-width"><h1>Stand-in page, not Google</h1>'
                       '<p><a href="%s/approve" style="font-size:2em">Confirm the code</a></p>'
                       '<p><a href="%s/deny">Refuse</a></p>' % (base, base), kind="text/html")
        elif url.path in ("/approve", "/deny"):
            state["answer"] = url.path[1:]
            self.reply("<h1>Done</h1>", kind="text/html")
        elif url.path in ("/fail", "/work"):
            state["fail"] = url.path == "/fail"
            self.reply("{}")
        elif url.path.startswith("/api/stats/") and self.signed():
            self.reply("", 204)
        else:
            self.reply({}, 404)

    def signed(self):
        return self.headers.get("Authorization") == "Bearer " + ACCESS

    def do_POST(self):
        path = urlsplit(self.path).path
        base = "http://" + self.headers["Host"]
        raw = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
        body = json.loads(raw) if raw.startswith("{") else dict(parse_qsl(raw))
        shown = {k: body[k] for k in ("browseId", "continuation", "target", "channelIds", "actions", "playlistId",
                                      "videoId", "grant_type") if k in body}
        print("POST", path, shown, flush=True)
        if path == "/o/oauth2/device/code":
            state["answer"] = None
            self.reply({"device_code": "standin-device", "user_code": CODE, "verification_url": base + "/activate",
                        "expires_in": 600, "interval": 5})
        elif path == "/o/oauth2/token":
            if body.get("grant_type") != "refresh_token" and state["answer"] != "approve":
                self.reply({"error": "access_denied" if state["answer"] == "deny" else "authorization_pending"}, 428)
            else:
                self.reply({"access_token": ACCESS, "refresh_token": REFRESH, "expires_in": 3600})
        elif path == "/revoke":
            print("token taken back:", body.get("token") == REFRESH, flush=True)
            self.reply({})
        elif not self.signed():
            self.reply({}, 401)
        elif path == "/youtubei/v1/browse":
            if state["fail"]:
                self.reply({}, 500)
            else:
                self.reply(browse(body.get("browseId", "")))
        elif path == "/youtubei/v1/account/accounts_list":
            self.reply({"contents": [{"accountItem": {"accountName": text("Standin Person"), "isSelected": True}}]})
        elif path == "/youtubei/v1/player":
            self.reply({"playbackTracking": {
                "videostatsPlaybackUrl": {"baseUrl": base + "/api/stats/playback?docid=standin"},
                "videostatsWatchtimeUrl": {"baseUrl": base + "/api/stats/watchtime?docid=standin"}}})
        else:
            self.reply({"status": "STATUS_SUCCEEDED"})


if __name__ == "__main__":
    ThreadingHTTPServer(("0.0.0.0", int(sys.argv[1]) if len(sys.argv) > 1 else 8765), Handler).serve_forever()
