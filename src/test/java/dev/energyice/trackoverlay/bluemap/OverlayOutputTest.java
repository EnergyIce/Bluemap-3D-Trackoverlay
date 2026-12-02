package dev.energyice.trackoverlay.bluemap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import de.bluecolored.bluemap.api.BlueMapMap;
import de.bluecolored.bluemap.api.WebApp;
import de.bluecolored.bluemap.api.gson.MarkerGson;
import de.bluecolored.bluemap.api.markers.LineMarker;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import dev.energyice.trackoverlay.model.Palette;
import dev.energyice.trackoverlay.model.Snapshots;
import dev.energyice.trackoverlay.model.Snapshots.LiveLayer;
import dev.energyice.trackoverlay.model.Snapshots.LiveSnapshot;
import dev.energyice.trackoverlay.model.Snapshots.TrackLayer;
import dev.energyice.trackoverlay.model.Snapshots.TrackPath;
import dev.energyice.trackoverlay.model.Snapshots.TrackSnapshot;

/**
 * Runs the flat and 3D output code against a synthetic Create network and checks what BlueMap would receive.
 * The produced files are also kept in build/test-overlay for manual inspection in a BlueMap webapp.
 */
class OverlayOutputTest {

	private static final String DIM = "minecraft:overworld";

	@Test
	void producesMarkersAndWebData() throws Exception {
		Path out = Path.of(System.getProperty("trackoverlay.testOutput", "build/test-overlay"));
		Files.createDirectories(out);

		Map<String, MarkerSet> markerSets = new HashMap<>();
		BlueMapMap map = fakeMap("world", markerSets);
		WebApp webApp = fakeWebApp(out);
		Map<String, List<BlueMapMap>> maps = Map.of(DIM, List.of(map));

		TrackSnapshot tracks = new TrackSnapshot(3, Map.of(DIM, new TrackLayer(network())));
		LiveSnapshot live = new LiveSnapshot(1_700_000_000_000L, Map.of(DIM, liveLayer()));

		FlatOverlay flat = new FlatOverlay(new FlatOverlay.Settings(3, true, true, 7, false));
		flat.updateTracks(maps, tracks);
		flat.updateLive(maps, live);

		WebOverlay web = new WebOverlay(webApp);
		web.writeTracks(maps, tracks);
		web.writeLive(maps, live, tracks.version());

		// --- flat overlay markers
		MarkerSet trackSet = markerSets.get(FlatOverlay.TRACK_SET);
		MarkerSet trainSet = markerSets.get(FlatOverlay.TRAIN_SET);
		assertEquals(network().size() * 2 + 2, trackSet.getMarkers().size(), "border + main line per path + 2 stations");
		assertEquals(6, trainSet.getMarkers().size(), "border + main line + label per train");
		LineMarker line = (LineMarker) trackSet.getMarkers().get("track-a1b2c3d4-0");
		assertFalse(line.isDepthTestEnabled());
		assertEquals(network().get(0).pointCount(), line.getLine().getPointCount());

		String markersJson = MarkerGson.INSTANCE.toJson(markerSets);
		Path markersFile = out.resolve("maps/world/live/markers.json");
		Files.createDirectories(markersFile.getParent());
		Files.writeString(markersFile, markersJson);

		// --- 3D overlay data
		Path data = out.resolve(WebOverlay.ASSET_PATH).resolve("data/world");
		JsonObject tracksJson = JsonParser.parseString(Files.readString(data.resolve("tracks.json"))).getAsJsonObject();
		JsonObject liveJson = JsonParser.parseString(Files.readString(data.resolve("live.json"))).getAsJsonObject();
		assertEquals(3, tracksJson.get("version").getAsInt());
		assertEquals(network().size(), tracksJson.getAsJsonArray("paths").size());
		assertEquals(3, liveJson.get("trackVersion").getAsInt());
		assertEquals(2, liveJson.getAsJsonArray("trains").size());
		assertEquals(6, liveJson.getAsJsonArray("trains").get(0).getAsJsonObject()
			.getAsJsonArray("carriages").get(0).getAsJsonArray().size());
		assertTrue(liveJson.getAsJsonArray("signals").size() > 0);

		// stale markers are removed when trains disappear
		flat.updateLive(maps, new LiveSnapshot(0, Map.of()));
		assertTrue(trainSet.getMarkers().isEmpty());
		assertTrue(trackSet.getMarkers().keySet().stream().noneMatch(k -> k.startsWith("station-")));
	}

	@Test
	void bordersAreShadesOfTheAssignedColor() {
		Palette p = Palette.of(0x3FA7E0);
		assertEquals(0x3FA7E0, p.main());
		assertTrue(p.outline() != 0 && p.outline() != 0x3FA7E0, "outline is a colored shade, not black");
		float[] main = Palette.toHslForTest(p.main()), outline = Palette.toHslForTest(p.outline());
		assertEquals(main[0], outline[0], 0.02f, "same hue");
		assertTrue(outline[2] < main[2] && outline[1] > 0.3f, "darker but still saturated");
		LineMarker border = (LineMarker) markers().get(FlatOverlay.TRACK_SET).getMarkers().get("track-a1b2c3d4-0" + FlatOverlay.BORDER_SUFFIX);
		assertEquals(p.outline(), border.getLineColor().getRed() << 16 | border.getLineColor().getGreen() << 8 | border.getLineColor().getBlue());
	}

	private static Map<String, MarkerSet> markers() {
		Map<String, MarkerSet> sets = new HashMap<>();
		BlueMapMap map = fakeMap("world", sets);
		new FlatOverlay(new FlatOverlay.Settings(3, true, true, 7, false))
			.updateTracks(Map.of(DIM, List.of(map)), new TrackSnapshot(1, Map.of(DIM, new TrackLayer(network()))));
		return sets;
	}

	@Test
	void escapesHtml() {
		assertEquals("&lt;b&gt;Tom &amp; &quot;Jerry&quot;&lt;/b&gt;", FlatOverlay.escape("<b>Tom & \"Jerry\"</b>"));
	}

	// ------------------------------------------------------------------------------------------------------------
	// Synthetic network: an oval loop with a banked curve, a slope and a branch line
	// ------------------------------------------------------------------------------------------------------------

	static List<TrackPath> network() {
		List<TrackPath> paths = new ArrayList<>();
		List<double[]> loop = new ArrayList<>();
		List<double[]> loopNormals = new ArrayList<>();
		double r = 20, straight = 60, y = 64;
		for (double x = 0; x <= straight; x += 4) add(loop, loopNormals, x, y, -r, 0);
		for (int i = 1; i <= 24; i++) {
			double a = -Math.PI / 2 + Math.PI * i / 24;
			add(loop, loopNormals, straight + r * Math.cos(a), y, r * Math.sin(a), 0.12);
		}
		for (double x = straight - 4; x >= 0; x -= 4) add(loop, loopNormals, x, y, r, 0);
		for (int i = 1; i <= 24; i++) {
			double a = Math.PI / 2 + Math.PI * i / 24;
			add(loop, loopNormals, r * Math.cos(a), y, r * Math.sin(a), 0);
		}
		paths.add(path("a1b2c3d4-0", "a1b2c3d4", 0x3FA7E0, loop, loopNormals));

		// branch line climbing a slope
		List<double[]> branch = new ArrayList<>();
		List<double[]> branchNormals = new ArrayList<>();
		for (double x = 30; x >= -40; x -= 2) {
			double z = -r - Math.max(0, 30 - x) * 0.5;
			double yy = y + Math.max(0, 10 - x) * 0.25;
			add(branch, branchNormals, x, yy, z, 0);
		}
		paths.add(path("a1b2c3d4-1", "a1b2c3d4", 0x3FA7E0, branch, branchNormals));

		// second network
		List<double[]> other = new ArrayList<>();
		List<double[]> otherNormals = new ArrayList<>();
		for (double z = 40; z <= 120; z += 8) add(other, otherNormals, 10, y, z, 0);
		paths.add(path("ffee0011-0", "ffee0011", 0xE0484A, other, otherNormals));

		// a viaduct of the second network crossing the loop 8 blocks higher
		List<double[]> bridge = new ArrayList<>();
		List<double[]> bridgeNormals = new ArrayList<>();
		for (double z = -50; z <= 40; z += 10) add(bridge, bridgeNormals, 45.5, y + 8, z, 0);
		paths.add(path("ffee0011-1", "ffee0011", 0xE0484A, bridge, bridgeNormals));
		return paths;
	}

	private static void add(List<double[]> pts, List<double[]> normals, double x, double y, double z, double bank) {
		pts.add(new double[] { x, y, z });
		normals.add(new double[] { bank, 1, 0 });
	}

	private static TrackPath path(String id, String graph, int color, List<double[]> pts, List<double[]> normals) {
		double[] p = new double[pts.size() * 3], n = new double[pts.size() * 3];
		double length = 0;
		for (int i = 0; i < pts.size(); i++) {
			System.arraycopy(pts.get(i), 0, p, i * 3, 3);
			System.arraycopy(normals.get(i), 0, n, i * 3, 3);
			if (i > 0) {
				double[] a = pts.get(i - 1), b = pts.get(i);
				length += Math.sqrt(Math.pow(b[0] - a[0], 2) + Math.pow(b[1] - a[1], 2) + Math.pow(b[2] - a[2], 2));
			}
		}
		return new TrackPath(id, graph, color, p, n, length);
	}

	static LiveLayer liveLayer() {
		List<Snapshots.Train> trains = List.of(
			new Snapshots.Train("11111111-0000-0000-0000-000000000001", "Express <1>", 0xF2C84B, 12.5, false,
				"Central", null, List.of(
				new Snapshots.Carriage(new double[] { 40, 64, -20 }, new double[] { 35, 64, -20 }),
				new Snapshots.Carriage(new double[] { 32, 64, -20 }, new double[] { 27, 64, -20 }),
				new Snapshots.Carriage(new double[] { 24, 64, -20 }, new double[] { 19, 64, -20 }))),
			new Snapshots.Train("11111111-0000-0000-0000-000000000002", "Freight", 0x8BC34A, 0, true,
				null, "Depot", List.of(
				new Snapshots.Carriage(new double[] { 10, 64, 80 }, new double[] { 10, 64, 75 }))));
		List<Snapshots.Signal> signals = List.of(
			new Snapshots.Signal("s1", 50, 64, -20, 1, 0, new String[] { "GREEN", "RED" }),
			new Snapshots.Signal("s2", 10, 64, 20, -1, 0, new String[] { "YELLOW", "INVALID" }));
		List<Snapshots.Station> stations = List.of(
			new Snapshots.Station("st1", "Central", "a1b2c3d4", 0x3FA7E0, 30, 64, 20, null),
			new Snapshots.Station("st2", "Depot", "ffee0011", 0xE0484A, 10, 64, 100, "Freight"));
		return new LiveLayer(trains, signals, stations);
	}

	// ------------------------------------------------------------------------------------------------------------

	private static BlueMapMap fakeMap(String id, Map<String, MarkerSet> markerSets) {
		return (BlueMapMap) Proxy.newProxyInstance(OverlayOutputTest.class.getClassLoader(), new Class[] { BlueMapMap.class },
			(proxy, method, args) -> switch (method.getName()) {
				case "getId", "getName" -> id;
				case "getMarkerSets" -> markerSets;
				case "hashCode" -> System.identityHashCode(proxy);
				case "equals" -> proxy == args[0];
				case "toString" -> "FakeMap[" + id + "]";
				default -> throw new UnsupportedOperationException(method.getName());
			});
	}

	private static WebApp fakeWebApp(Path root) {
		return (WebApp) Proxy.newProxyInstance(OverlayOutputTest.class.getClassLoader(), new Class[] { WebApp.class },
			(proxy, method, args) -> switch (method.getName()) {
				case "getWebRoot" -> root;
				case "hashCode" -> System.identityHashCode(proxy);
				case "equals" -> proxy == args[0];
				default -> null;
			});
	}
}
