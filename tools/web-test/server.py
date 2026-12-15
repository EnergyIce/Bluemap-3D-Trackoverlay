# Test server for the web script, no Minecraft needed: BlueMap's web app with an empty test map and one 3-carriage
# train driving round a circle. Usage:
#   unzip -d web <BlueMap jar> de/bluecolored/bluemap/webapp.zip && unzip -d web web/de/bluecolored/bluemap/webapp.zip
#   python3 tools/web-test/server.py web common/resources/assets/bluemap_trackoverlay/web/trackoverlay.js
# then open http://127.0.0.1:8765/ or run `node tools/web-test/test.js` (needs Playwright with Chromium).
# Create's sprite sheet and widgets aren't served, so flat-view trains and stations don't draw.
import http.server, json, math, time, os, sys
WEB = sys.argv[1]; SCRIPT = sys.argv[2]
R, CX, CZ, Y, SPEED = 60.0, 0.0, 0.0, 64.0, 15.0
T0 = time.time()
def pt(arc):
    a = arc / R
    return [CX + R*math.cos(a), Y, CZ + R*math.sin(a)]
def live():
    s = (time.time() - T0) * SPEED
    cars = []
    for i in range(3):
        head = s - i*10
        cars.append({"anchors": pt(head) + pt(head - 7), "spacing": 7})
    return {"format": 1, "trackVersion": 1, "interval": 500, "trains": [{"id": "t1", "name": "Test Express", "colour": 3,
        "info": [["Test Express", "name"], ["Owner: someone", "info"]], "carriages": cars}], "stations": []}
def tracks():
    pts, normals = [], []
    for k in range(0, 361, 3):
        p = pt(R * math.radians(k)); pts += p; normals += [0, 1, 0]
    return {"format": 1, "version": 1, "flat": True, "view3d": True, "trackWidth": 1.5, "trackHeight": 0.2,
        "walls": [0xff0000]*16, "outlines": [0x440000]*16, "paths": [{"points": pts, "normals": normals}]}
FILES = {
 "/settings.json": {"version": "5.31", "useCookies": False, "defaultToFlatView": False, "startLocation": None,
   "resolutionDefault": 1, "minZoomDistance": 5, "maxZoomDistance": 100000, "hiresSliderMax": 500, "hiresSliderDefault": 100,
   "hiresSliderMin": 0, "lowresSliderMax": 7000, "lowresSliderDefault": 2000, "lowresSliderMin": 500,
   "mapDataRoot": "maps", "liveDataRoot": "maps", "maps": ["world"], "scripts": ["assets/bluemap_trackoverlay/trackoverlay.js"], "styles": []},
 "/maps/world/settings.json": {"name": "World", "sorting": 0, "startPos": [0, 0], "skyColor": [0.5, 0.8, 1, 1], "voidColor": [0,0,0,1],
   "ambientLight": 0.1, "skyLight": 1, "hires": {"tileSize": [32, 32], "scale": [1, 1], "translate": [2, 2]},
   "lowres": {"tileSize": [500, 500], "lodFactor": 5, "lodCount": 3}, "perspectiveView": True, "flatView": True, "freeFlightView": True},
 "/maps/world/textures.json": [],
 "/maps/world/live/markers.json": {}, "/maps/world/live/players.json": {"players": []},
}
class H(http.server.SimpleHTTPRequestHandler):
    def __init__(s, *a, **k): super().__init__(*a, directory=WEB, **k)
    def log_message(s, *a): pass
    def send_json(s, obj):
        b = json.dumps(obj).encode(); s.send_response(200); s.send_header("Content-Type", "application/json")
        s.send_header("Content-Length", str(len(b))); s.end_headers(); s.wfile.write(b)
    def do_GET(s):
        p = s.path.split("?")[0]
        if p in FILES: return s.send_json(FILES[p])
        if p == "/assets/bluemap_trackoverlay/trackoverlay.js":
            b = open(SCRIPT, "rb").read(); s.send_response(200); s.send_header("Content-Type", "text/javascript"); s.end_headers(); return s.wfile.write(b)
        if p.endswith("/data/world/live.json"): return s.send_json(live())
        if p.endswith("/data/world/tracks.json"): return s.send_json(tracks())
        return super().do_GET()
http.server.ThreadingHTTPServer(("127.0.0.1", 8765), H).serve_forever()
