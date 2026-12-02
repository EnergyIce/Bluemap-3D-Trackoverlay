# BlueMap Create Track Overlay

A server-side NeoForge mod that draws [Create](https://github.com/Creators-of-Create/Create)'s **live train track graph** on
[BlueMap](https://bluemap.bluecolored.de/): tracks, stations, signals and moving trains.

| Flat view | 3D view |
|---|---|
| ![flat](docs/preview-flat.png) | ![3d](docs/preview-3d.png) |

*(Previews are rendered from synthetic test data without map tiles.)*

## Style

The look follows Create's own train map on Xaero's World Map / JourneyMap: chunky pixel-art track with a raised,
darker side face, and little oblique train sprites. One difference: **every border is a deep shade of the element's
own assigned color**, never black. Each element derives five shades from one color (network color for tracks and
stations, the train's map color for trains, the aspect color for signals):

| shade | used for |
|---|---|
| main | track surface, car body, lamp |
| light | car roofs and windows, rails, highlights |
| side | the darker "south face" that makes the track look raised |
| shadow | lower track passing under a higher one |
| outline | the border around everything |

**Flat view** (zoomed in)
- Track is rasterized into pixel-art tiles (default 2 map pixels per block): surface, side face, and a colored border.
  Junctions at the same height merge. A higher track (bridge or viaduct) is drawn over a lower one and casts a
  shadow on it.
- Trains are oblique pixel sprites per carriage (roof, windowed side, darker base, colored border) that rotate with
  the track in 16 directions and glide between updates. Derailed trains spin, like on Create's map.
- Signals are small pixel lamps beside the track in their live aspect color.
- Stations are pixel-art badges in the network color, and their name tag appears on hover. Trains carry a name and
  speed tag in their own colors.

**3D view** (perspective / free flight, zoomed in) — an interpretation of the same style
- A track bed in the network color sits on a wider border plate in the outline shade, with sleepers in the side
  shade and rails in the light shade. It follows Create's curves, banking and slopes, including curved track that
  BlueMap can't render itself.
- Each carriage is drawn as a car body: light roof, windowed sides in the train color, darker base belt, and edges
  outlined in the deep shade of the train color.
- Signal posts carry lamp heads in the live aspect color.
- It uses the depth buffer, so terrain hides it like real blocks.

**Zoomed far out** (either view) the overlay switches to BlueMap line markers: a wider border line in the outline
shade under the main line. The two marker sets **Create Tracks** and **Create Trains** in the BlueMap menu toggle
everything.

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
| `flat.trackColor` | `"network"` | `network`, or one hex color for every network (e.g. Create's purple `#7c57d4`). All shades and borders derive from it |
| `flat.stations` / `flat.trains` | `true` | Station badges / train markers |
| `flat.trainWidth` | `7` | Train line width (px) |
| `web3d.enabled` | `true` | Write the JSON data for the 3D overlay |
| `web3d.installScript` | `true` | Install the web assets and register them with BlueMap |

You can tune the web layers in the browser by defining `window.CreateTrackOverlay` before the script loads, for example
from your own script registered in BlueMap's `webapp.conf`:

```js
window.CreateTrackOverlay = { pixelScale: 2, flatFar: 1000, far: 700, trains: true, signals: true };
```

The full list of options is at the top of
[`trackoverlay.js`](src/main/resources/assets/bluemap_trackoverlay/web/trackoverlay.js).

## How it works

```
server thread (end of tick)            worker thread                          browser
─────────────────────────────          ───────────────────────────            ─────────────────────────────
CreateExtractor                        FlatOverlay ──► BlueMap MarkerSets ──► markers.json / SSE ──► flat
  Create.RAILWAYS graphs/trains  ──►     (border+main lines, badges, tags)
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
- Train sprites and car bodies are sized from bogey positions, not the actual contraption blocks.
- Pixel tiles cost about 256 KB of memory each (128×128 blocks at the default scale), and only tiles that contain
  track are created.
