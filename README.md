# Create: Bluemap 3D Trackoverlay

A server mod that shows [Create](https://github.com/Creators-of-Create/Create)'s railways on [BlueMap](https://bluemap.bluecolored.de/)'s web map: tracks, trains and stations, with carriages in full detail up close. Players don't need it.

| Flat view | 3D view |
|---|---|
| ![Flat view: tracks as white lines with black borders, trains as Create's map sprites, stations as arrows](docs/flat.webp) | ![3D view: a train in full detail on a viaduct, tracks as white bars, hovering shows the train's name and owner](docs/3d.webp) |

*Screenshots from a test world.*

## Style

The overlay looks like Create's own train map, so it reads the same in game and on the web.

- **Tracks** are white with a black border. In the flat view they are lines one pixel per block. In the 3D views they are flat bars sitting on the rails, across the whole map, not only in BlueMap's high-detail area.
- **Trains** in the flat view are Create's train map sprites in each train's map colour. Trains waiting at a signal get Create's signal sign.
- **Carriages** in the 3D views are boxes in the train's map colour, with a white roof and a dark outline, sized to their real blocks. Up close, in BlueMap's high-detail area, they show their real blocks the way the game draws them, including bogeys, doors and copycats (Forge 1.20.1, see [Full-detail carriages](#full-detail-carriages)).
- **Stations** are Create's station arrows, one pixel per block, turned the way the station faces.

## Features

- **Hovering** a train shows what Create's map shows about it (name, owner, destination, signal and fuel state, warnings), in BlueMap's label style. Hovering a station shows its name.
- **Following**: clicking a train follows it, keeping it in the middle of the screen; double-clicking also zooms in. In the 3D view, zoomed in close, the camera moves behind the leading carriage and faces the way the train goes, like a chase camera in a racing game. Turning and tilting the view still look around, and after a moment the camera swings back behind the train. Dragging the map, the ✕ at the bottom or Esc stops following.
- **Search**: trains and stations are listed in BlueMap's marker menu and found by its search.
- The marker menu switches tracks, trains and stations on and off separately.
- Trains move smoothly between updates.

## Versions

| Minecraft | Loader | Jar | Full-detail carriages |
|---|---|---|---|
| 1.20.1 | Forge 47 or newer | `bluemap-trackoverlay-1.20.1-forge-*.jar` | yes, with Create: Distant Trains on players' clients |
| 1.21.1 | NeoForge 21.1 or newer | `bluemap-trackoverlay-1.21.1-neoforge-*.jar` | no, carriages stay boxes |

Both need Create 6.0 or newer and BlueMap 5, which needs Java 21.

## Installation

Put the jar for your version into the server's `mods` folder, next to Create and BlueMap. Nothing needs setting up; it starts with BlueMap. It works in singleplayer too.

## Full-detail carriages

The server can't draw blocks itself, so it asks players' clients that run [Create: Distant Trains](https://github.com/EnergyIce/distant-trains). When such a player is online, the server sends their client one carriage's blocks at a time. The client bakes the carriage as it would draw it up close and sends the model back. Nobody needs to be near the trains, and it runs within the client's `bakesPerSecond` budget. Each carriage is baked once and stored in `<world>/bluemap_trackoverlay/models/`, so it survives restarts. Carriages without a model yet stay boxes.

Create: Distant Trains only exists for Forge 1.20.1, so this only works there.

The server checks every model it receives before it goes on the map: sizes and numbers must be in range, and the texture must be a real PNG, which the server re-encodes so only its pixels are published. It can't check that a model really looks like the carriage. On a public server, set `modelPermissionLevel` so that only players you trust are asked. Players can opt out with `bakeModelsForServer` in their Create: Distant Trains client config.

The overlay and Create: Distant Trains talk through Create: Distant Trains Link (`distanttrains_link`), a small shared part inside both jars. Forge loads it once.

## Configuration

`<world>/serverconfig/bluemap_trackoverlay-server.toml`: flat and 3D views, stations, update rates, track size, carriage measuring, and on Forge 1.20.1 full-detail carriages and who may send their models.

## Known limitations

- Full-detail carriages only show in BlueMap's high-detail area; further out they are boxes. Parts drawn by block entity renderers are frozen in place.
- On NeoForge 1.21.1 there are no full-detail carriages yet, as Create: Distant Trains isn't available there.
- Following a train through a tunnel, the chase camera stays above the ground, so it looks down on the terrain over the train instead of at the train.
- When following stops, the view drops to the ground like after following a player in BlueMap, which is a jump on a high viaduct.

## Building

```sh
./gradlew build
```

| Project | Jar |
|---|---|
| `forge-1.20.1` | `forge-1.20.1/build/libs/`, with Create: Distant Trains Link inside |
| `neoforge-1.21.1` | `neoforge-1.21.1/build/libs/` |

The Gradle wrapper sets up the JDKs by itself (Java 17 for Forge 1.20.1 and `link`, Java 21 for NeoForge 1.21.1), downloading them through foojay.io. Where that site can't be reached, install both JDKs and point Gradle at them:

```sh
./gradlew build -Porg.gradle.java.installations.paths=/path/to/jdk-17,/path/to/jdk-21 -Porg.gradle.java.installations.auto-download=false
```

The web script in `common/` is shared by both versions. Each server start copies it into BlueMap's web root, under an address that changes with its contents, so browsers load a new version without a cache refresh. To try it without a server, `tools/web-test/` serves BlueMap's web app with a test map and a moving train, and drives it in a headless browser; see the top of `server.py`.

`link/` is a copy of `link/` in [distant-trains](https://github.com/EnergyIce/distant-trains), the shared part both mods bundle. Forge loads whichever copy has the higher version, so a change to it goes into both repositories, with `link_version` raised in both.

## License

[MIT](LICENSE). This covers the mod's own code only; Create, BlueMap, Forge, NeoForge and Minecraft keep their own licenses. The web map uses Create's train map art, copied from the server's Create jar at runtime.
