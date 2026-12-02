package dev.energyice.trackoverlay.bluemap;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;

import com.google.gson.stream.JsonWriter;

import de.bluecolored.bluemap.api.BlueMapMap;
import de.bluecolored.bluemap.api.WebApp;
import dev.energyice.trackoverlay.TrackOverlayMod;
import dev.energyice.trackoverlay.model.Snapshots;
import dev.energyice.trackoverlay.model.Snapshots.LiveLayer;
import dev.energyice.trackoverlay.model.Snapshots.LiveSnapshot;
import dev.energyice.trackoverlay.model.Snapshots.TrackLayer;
import dev.energyice.trackoverlay.model.Snapshots.TrackPath;
import dev.energyice.trackoverlay.model.Snapshots.TrackSnapshot;

/**
 * Feeds the 3D overlay: installs the webapp script and writes per-map JSON files into BlueMap's webroot.
 *
 * <pre>
 * &lt;webroot&gt;/assets/bluemap_trackoverlay/trackoverlay.js|css
 * &lt;webroot&gt;/assets/bluemap_trackoverlay/data/&lt;mapId&gt;/tracks.json   rewritten when the graph changes
 * &lt;webroot&gt;/assets/bluemap_trackoverlay/data/&lt;mapId&gt;/live.json     rewritten every live update
 * </pre>
 */
public final class WebOverlay {

	public static final String ASSET_PATH = "assets/bluemap_trackoverlay/";
	private static final String[] ASSETS = { "trackoverlay.js", "trackoverlay.css" };
	private static final int FORMAT = 2;

	private final WebApp webApp;

	public WebOverlay(WebApp webApp) {
		this.webApp = webApp;
	}

	/** Copies the bundled web assets into the webroot and registers them with the webapp. */
	public static void installAssets(WebApp webApp) {
		Path dir = webApp.getWebRoot().resolve(ASSET_PATH);
		try {
			Files.createDirectories(dir);
			for (String asset : ASSETS) {
				try (InputStream in = WebOverlay.class.getResourceAsStream("/assets/" + TrackOverlayMod.MOD_ID + "/web/" + asset)) {
					if (in == null) {
						TrackOverlayMod.LOGGER.error("Missing bundled web asset {}", asset);
						continue;
					}
					Files.copy(in, dir.resolve(asset), StandardCopyOption.REPLACE_EXISTING);
				}
			}
			String version = TrackOverlayMod.version();
			webApp.registerStyle(ASSET_PATH + "trackoverlay.css?v=" + version);
			webApp.registerScript(ASSET_PATH + "trackoverlay.js?v=" + version);
		} catch (IOException e) {
			TrackOverlayMod.LOGGER.error("Failed to install the track overlay web assets into {}", dir, e);
		}
	}

	// ------------------------------------------------------------------------------------------------------------

	public void writeTracks(Map<String, List<BlueMapMap>> mapsByDim, TrackSnapshot snapshot) throws IOException {
		for (Map.Entry<String, List<BlueMapMap>> entry : mapsByDim.entrySet()) {
			TrackLayer layer = snapshot.dimensions().get(entry.getKey());
			String json = tracksJson(entry.getKey(), snapshot.version(), layer == null ? List.of() : layer.paths());
			for (BlueMapMap map : entry.getValue())
				write(dataDir(map).resolve("tracks.json"), json);
		}
	}

	public void writeLive(Map<String, List<BlueMapMap>> mapsByDim, LiveSnapshot snapshot, long trackVersion) throws IOException {
		for (Map.Entry<String, List<BlueMapMap>> entry : mapsByDim.entrySet()) {
			LiveLayer layer = snapshot.dimensions().get(entry.getKey());
			String json = liveJson(snapshot.timestamp(), trackVersion, layer);
			for (BlueMapMap map : entry.getValue())
				write(dataDir(map).resolve("live.json"), json);
		}
	}

	private Path dataDir(BlueMapMap map) {
		return webApp.getWebRoot().resolve(ASSET_PATH).resolve("data").resolve(map.getId());
	}

	// ------------------------------------------------------------------------------------------------------------

	static String tracksJson(String dimension, long version, List<TrackPath> paths) throws IOException {
		StringWriter out = new StringWriter();
		try (JsonWriter w = new JsonWriter(out)) {
			w.beginObject();
			w.name("format").value(FORMAT);
			w.name("version").value(version);
			w.name("dimension").value(dimension);
			w.name("paths").beginArray();
			for (TrackPath path : paths) {
				w.beginObject();
				w.name("id").value(path.id());
				w.name("network").value(path.graphId());
				w.name("color").value(hex(path.color()));
				w.name("length").value(round(path.length(), 1));
				w.name("points");
				numbers(w, path.points(), 3);
				w.name("normals");
				numbers(w, path.normals(), 3);
				w.endObject();
			}
			w.endArray();
			w.endObject();
		}
		return out.toString();
	}

	static String liveJson(long timestamp, long trackVersion, LiveLayer layer) throws IOException {
		StringWriter out = new StringWriter();
		try (JsonWriter w = new JsonWriter(out)) {
			w.beginObject();
			w.name("format").value(FORMAT);
			w.name("time").value(timestamp);
			w.name("trackVersion").value(trackVersion);

			w.name("trains").beginArray();
			if (layer != null)
				for (Snapshots.Train t : layer.trains()) {
					w.beginObject();
					w.name("id").value(t.id());
					w.name("name").value(t.name());
					w.name("color").value(hex(t.color()));
					w.name("speed").value(round(t.speed(), 2));
					w.name("derailed").value(t.derailed());
					if (t.destination() != null)
						w.name("destination").value(t.destination());
					if (t.currentStation() != null)
						w.name("station").value(t.currentStation());
					w.name("carriages").beginArray();
					for (Snapshots.Carriage c : t.carriages()) {
						w.beginArray();
						for (double v : c.front())
							w.value(round(v, 3));
						for (double v : c.back())
							w.value(round(v, 3));
						w.endArray();
					}
					w.endArray();
					w.endObject();
				}
			w.endArray();

			w.name("signals").beginArray();
			if (layer != null)
				for (Snapshots.Signal s : layer.signals()) {
					w.beginObject();
					w.name("id").value(s.id());
					w.name("pos");
					numbers(w, new double[] { s.x(), s.y(), s.z() }, 3);
					w.name("dir");
					numbers(w, new double[] { s.dirX(), s.dirZ() }, 3);
					w.name("states").beginArray();
					for (String state : s.states())
						w.value(state);
					w.endArray();
					w.endObject();
				}
			w.endArray();

			w.name("stations").beginArray();
			if (layer != null)
				for (Snapshots.Station s : layer.stations()) {
					w.beginObject();
					w.name("id").value(s.id());
					w.name("name").value(s.name());
					w.name("network").value(s.graphId());
					w.name("color").value(hex(s.color()));
					w.name("pos");
					numbers(w, new double[] { s.x(), s.y(), s.z() }, 3);
					if (s.presentTrain() != null)
						w.name("train").value(s.presentTrain());
					w.endObject();
				}
			w.endArray();

			w.endObject();
		}
		return out.toString();
	}

	private static void numbers(JsonWriter w, double[] values, int decimals) throws IOException {
		w.beginArray();
		for (double v : values)
			w.value(round(v, decimals));
		w.endArray();
	}

	private static Number round(double v, int decimals) {
		double f = Math.pow(10, decimals);
		double r = Math.round(v * f) / f;
		if (r == Math.rint(r) && Math.abs(r) < 1e15)
			return (long) r;
		return r;
	}

	private static String hex(int rgb) {
		return String.format("#%06x", rgb & 0xFFFFFF);
	}

	private static void write(Path file, String content) throws IOException {
		Files.createDirectories(file.getParent());
		Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		Files.writeString(tmp, content, StandardCharsets.UTF_8);
		try {
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		}
	}
}
