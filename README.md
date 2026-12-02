# BlueMap Create Track Overlay

A server-side NeoForge mod that draws [Create](https://github.com/Creators-of-Create/Create)'s **live train track graph** on
[BlueMap](https://bluemap.bluecolored.de/): tracks, stations, signals and moving trains.

| Flat view | 3D view |
|---|---|
| ![flat](docs/preview-flat.png) | ![3d](docs/preview-3d.png) |

*(Previews are rendered from synthetic test data without map tiles.)*

## What it does

**Flat overlay** (BlueMap marker API, every view)
- Track network as line markers, junction-free stretches merged into single lines, colored per network
  (or one fixed color). Depth test is off, so tracks stay visible under roofs and in tunnels.
- Stations as POI markers, showing the train currently at the platform.
- Trains as colored line segments with a live name / speed label, plus a popup with destination, current station and
  carriage count. Derailed trains are flagged.
- Two toggleable marker sets in the BlueMap menu: **Create Tracks** and **Create Trains**.

**3D overlay** (webapp script, perspective and free-flight views)
- Rails and sleepers built as real geometry along Create's curves, including banking and slopes. Curved track is
  drawn too, even though BlueMap can't render it itself (Create renders curves with a block entity renderer).
- Signal lamps on both sides of the track, colored by their live state.
- Train bodies per carriage, moving smoothly between updates.
- Uses the depth buffer, so the overlay is hidden behind terrain like real blocks.
- The flat line markers are hidden while the 3D overlay is shown. When you zoom far out in perspective view
  (default: more than 700 blocks), the flat lines come back.
- The 3D geometry belongs to the same marker sets, so the BlueMap menu toggles both overlays together.

Track geometry is only rebuilt when the graph topology changes. Live data (trains, signals, stations) is updated every
second by default.

## Requirements

| | Version |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.x |
| Create | 6.0.x |
| BlueMap | 5.x for NeoForge (**5.7** is the last release that runs on 1.21.1) |

Install it on the **server only**. Players don't need it.

## Installation

1. Put `bluemap-trackoverlay-neoforge-1.21.1-<version>.jar` into the server's `mods/` folder next to Create and BlueMap.
2. Start the server. On BlueMap load, the mod copies its web files to `<webroot>/assets/bluemap_trackoverlay/` and
   registers the script and stylesheet with the webapp.
3. Open the map. The flat overlay shows up right away. Switch to the perspective view and zoom in to see the 3D overlay.

If you serve the webapp with an external web server (nginx, Apache, …), point it at the same webroot. The mod writes
its live data to `<webroot>/assets/bluemap_trackoverlay/data/<mapId>/{tracks,live}.json`. Don't let the web server
cache these files for long.

## Configuration

`config/bluemap_trackoverlay-common.toml`:

| Key | Default | Description |
|---|---|---|
| `general.liveUpdateTicks` | `20` | How often trains, signals and stations are pushed |
| `general.trackCheckTicks` | `100` | How often the graph is checked for changes |
| `general.curveSampleSpacing` | `1.0` | Blocks between sampled points on curves |
| `flat.enabled` | `true` | BlueMap marker overlay |
| `flat.defaultHidden` | `false` | Marker sets start hidden |
| `flat.trackWidth` | `3` | Track line width (px) |
| `flat.trackColor` | `"network"` | `network` or a CSS color such as `#f5a623` |
| `flat.stations` / `flat.trains` | `true` | Station POIs / train markers |
| `flat.trainWidth` | `7` | Train line width (px) |
| `web3d.enabled` | `true` | Write the JSON data for the 3D overlay |
| `web3d.installScript` | `true` | Install the web assets and register them with BlueMap |

You can tune the 3D look in the browser by defining `window.CreateTrackOverlay` before the script loads, for example
from your own script registered in BlueMap's `webapp.conf`:

```js
window.CreateTrackOverlay = { railColor: "#c0c0c0", far: 1000, sleeperColor: "#5a4030", trains: true, signals: true };
```

The full list of options is at the top of
[`trackoverlay.js`](src/main/resources/assets/bluemap_trackoverlay/web/trackoverlay.js).

## How it works

```
server thread (end of tick)            worker thread                          browser
─────────────────────────────          ───────────────────────────            ─────────────────────────────
CreateExtractor                        FlatOverlay ──► BlueMap MarkerSets ──► markers.json / SSE ──► flat
  Create.RAILWAYS graphs/trains  ──►     (lines, POIs, HTML labels)
  → immutable Snapshots                WebOverlay  ──► webroot JSON files  ──► trackoverlay.js ──► 3D (three.js)
```

- `CreateExtractor` walks every `TrackGraph`, stores each undirected edge once, merges degree-2 chains, and samples
  curves with `TrackEdge#getPosition/getNormal`. Train positions come from each carriage's leading and trailing
  `TravellingPoint`.
- The script uses BlueMap's own three.js build (`window.BlueMap.Three`), so there are no extra downloads and no
  version conflicts.

## Building

```bash
./gradlew build
```

The jar lands in `build/libs/`. `./gradlew test` runs the overlay output tests. They also write example
`markers.json`, `tracks.json` and `live.json` files to `build/test-overlay/`.

## Known limitations / ideas

- Track networks that cross dimensions through portals are drawn per dimension. The portal edge itself is skipped.
- Signal-block occupancy coloring isn't shown yet. Signal lamps and trains are.
- Train bodies are boxes sized from bogey positions, not the actual contraption blocks.
