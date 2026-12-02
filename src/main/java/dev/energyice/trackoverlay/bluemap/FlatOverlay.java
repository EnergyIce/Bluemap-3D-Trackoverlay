package dev.energyice.trackoverlay.bluemap;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.flowpowered.math.vector.Vector2i;
import com.flowpowered.math.vector.Vector3d;

import de.bluecolored.bluemap.api.BlueMapMap;
import de.bluecolored.bluemap.api.markers.HtmlMarker;
import de.bluecolored.bluemap.api.markers.LineMarker;
import de.bluecolored.bluemap.api.markers.Marker;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.math.Color;
import de.bluecolored.bluemap.api.math.Line;
import dev.energyice.trackoverlay.OverlayConfig;
import dev.energyice.trackoverlay.model.Palette;
import dev.energyice.trackoverlay.model.Snapshots;
import dev.energyice.trackoverlay.model.Snapshots.LiveLayer;
import dev.energyice.trackoverlay.model.Snapshots.LiveSnapshot;
import dev.energyice.trackoverlay.model.Snapshots.TrackLayer;
import dev.energyice.trackoverlay.model.Snapshots.TrackPath;
import dev.energyice.trackoverlay.model.Snapshots.TrackSnapshot;

/**
 * The marker part of the overlay, styled after Create's train map on Xaero's / JourneyMap: every element is drawn in
 * its assigned color with a border in a deep shade of that same color (never plain black).
 * <ul>
 * <li>Tracks and train bodies are pairs of line markers: a wider border line below a main line. The web script shows
 * them when zoomed far out and replaces them with pixel-art tiles (flat view) or geometry (3D view) up close.</li>
 * <li>Stations are pixel-art badges, trains get a name tag.</li>
 * </ul>
 */
public final class FlatOverlay {

	/** Marker set ids, also used by the web script to find them. */
	public static final String TRACK_SET = "create-tracks";
	public static final String TRAIN_SET = "create-trains";

	private static final String TRACK_PREFIX = "track-";
	private static final String STATION_PREFIX = "station-";
	private static final String TRAIN_PREFIX = "train-";
	/** Suffix of the border line below a main line. The web script orders and hides these. */
	public static final String BORDER_SUFFIX = "-border";
	private static final String LABEL_SUFFIX = "-label";

	public record Settings(int trackWidth, boolean stations, boolean trains, int trainWidth, boolean defaultHidden) {

		public static Settings fromConfig() {
			return new Settings(
				OverlayConfig.FLAT_TRACK_WIDTH.get(),
				OverlayConfig.FLAT_STATIONS.get(),
				OverlayConfig.FLAT_TRAINS.get(),
				OverlayConfig.FLAT_TRAIN_WIDTH.get(),
				OverlayConfig.FLAT_DEFAULT_HIDDEN.get());
		}
	}

	private final Settings settings;

	public FlatOverlay(Settings settings) {
		this.settings = settings;
	}

	// ------------------------------------------------------------------------------------------------------------
	// Tracks
	// ------------------------------------------------------------------------------------------------------------

	public void updateTracks(Map<String, List<BlueMapMap>> mapsByDim, TrackSnapshot snapshot) {
		int width = settings.trackWidth();

		mapsByDim.forEach((dim, maps) -> {
			TrackLayer layer = snapshot.dimensions().get(dim);
			List<TrackPath> paths = layer == null ? List.of() : layer.paths();

			Map<String, Marker> markers = new HashMap<>();
			for (TrackPath path : paths) {
				Palette palette = Palette.of(path.color());
				Line line = line(path.points(), 0.2);
				String label = "Track network " + path.graphId();
				String detail = "<b>Track network " + path.graphId() + "</b><br>" + Math.round(path.length()) + " blocks";
				String key = TRACK_PREFIX + path.id();
				markers.put(key + BORDER_SUFFIX, line(line, label, detail, palette.outline(), width + 4));
				markers.put(key, line(line, label, detail, palette.main(), width));
			}

			for (BlueMapMap map : maps) {
				MarkerSet set = trackSet(map);
				set.getMarkers().keySet().removeIf(k -> k.startsWith(TRACK_PREFIX) && !markers.containsKey(k));
				set.getMarkers().putAll(markers);
			}
		});
	}

	private static Line line(double[] p, double yOffset) {
		Line.Builder line = Line.builder();
		for (int i = 0; i < p.length; i += 3)
			line.addPoint(new Vector3d(p[i], p[i + 1] + yOffset, p[i + 2]));
		return line.build();
	}

	private static LineMarker line(Line line, String label, String detail, int rgb, int width) {
		return LineMarker.builder()
			.label(label)
			.detail(detail)
			.line(line)
			.centerPosition()
			.lineColor(new Color(rgb, 1f))
			.lineWidth(width)
			.depthTestEnabled(false)
			.listed(false)
			.build();
	}

	// ------------------------------------------------------------------------------------------------------------
	// Live: trains & stations
	// ------------------------------------------------------------------------------------------------------------

	public void updateLive(Map<String, List<BlueMapMap>> mapsByDim, LiveSnapshot snapshot) {
		mapsByDim.forEach((dim, maps) -> {
			LiveLayer layer = snapshot.dimensions().get(dim);

			Map<String, Marker> trainMarkers = new HashMap<>();
			if (settings.trains() && layer != null)
				for (Snapshots.Train train : layer.trains()) {
					Palette palette = Palette.of(train.color());
					Line body = trainLine(train);
					String key = TRAIN_PREFIX + train.id();
					String detail = trainDetail(train);
					trainMarkers.put(key + BORDER_SUFFIX, line(body, train.name(), detail, palette.outline(), settings.trainWidth() + 4));
					trainMarkers.put(key, line(body, train.name(), detail, palette.main(), settings.trainWidth()));
					trainMarkers.put(key + LABEL_SUFFIX, trainLabel(train, palette));
				}

			Map<String, Marker> stationMarkers = new HashMap<>();
			if (settings.stations() && layer != null)
				for (Snapshots.Station station : layer.stations())
					stationMarkers.put(STATION_PREFIX + station.id(), stationMarker(station));

			for (BlueMapMap map : maps) {
				MarkerSet trains = trainSet(map);
				trains.getMarkers().keySet().removeIf(k -> !trainMarkers.containsKey(k));
				trains.getMarkers().putAll(trainMarkers);

				MarkerSet tracks = trackSet(map);
				tracks.getMarkers().keySet().removeIf(k -> k.startsWith(STATION_PREFIX) && !stationMarkers.containsKey(k));
				tracks.getMarkers().putAll(stationMarkers);
			}
		});
	}

	private static Line trainLine(Snapshots.Train train) {
		Line.Builder line = Line.builder();
		for (Snapshots.Carriage c : train.carriages()) {
			line.addPoint(new Vector3d(c.front()[0], c.front()[1] + 1, c.front()[2]));
			line.addPoint(new Vector3d(c.back()[0], c.back()[1] + 1, c.back()[2]));
		}
		return line.build();
	}

	private static HtmlMarker trainLabel(Snapshots.Train train, Palette palette) {
		// anchor the tag at the northernmost point, so it sits above the train in the flat view
		double[] top = train.carriages().get(0).front();
		for (Snapshots.Carriage c : train.carriages())
			for (double[] p : new double[][] { c.front(), c.back() })
				if (p[2] < top[2])
					top = p;
		String speed = Math.abs(train.speed()) > 0.05
			? "<span class=\"cto-speed\">" + String.format(Locale.ROOT, "%.0f m/s", Math.abs(train.speed())) + "</span>"
			: "";
		String html = "<div class=\"cto-tag" + (train.derailed() ? " cto-derailed" : "") + "\" style=\"" + vars(palette) + "\">"
			+ "<span class=\"cto-name\">" + escape(train.name()) + "</span>" + speed + "</div>";
		return HtmlMarker.builder()
			.label(train.name())
			.position(top[0], top[1] + 2.5, top[2] - 1.5)
			.html(html)
			.anchor(new Vector2i(0, 0))
			.styleClasses("cto-train")
			.listed(true)
			.build();
	}

	private static String trainDetail(Snapshots.Train train) {
		StringBuilder sb = new StringBuilder("<b>").append(escape(train.name())).append("</b>");
		if (train.derailed())
			sb.append("<br>Derailed!");
		sb.append(String.format(Locale.ROOT, "<br>Speed: %.1f m/s", Math.abs(train.speed())));
		if (train.currentStation() != null)
			sb.append("<br>At: ").append(escape(train.currentStation()));
		if (train.destination() != null)
			sb.append("<br>To: ").append(escape(train.destination()));
		sb.append("<br>Carriages: ").append(train.carriages().size());
		return sb.toString();
	}

	private static HtmlMarker stationMarker(Snapshots.Station station) {
		Palette palette = Palette.of(station.color());
		String html = "<div class=\"cto-station-badge\" style=\"" + vars(palette) + "\">"
			+ stationIcon(palette)
			+ "<div class=\"cto-tag cto-station-name\"><span class=\"cto-name\">" + escape(station.name()) + "</span>"
			+ (station.presentTrain() != null ? "<span class=\"cto-speed\">" + escape(station.presentTrain()) + "</span>" : "")
			+ "</div></div>";
		return HtmlMarker.builder()
			.label(station.name())
			.position(station.x(), station.y() + 1, station.z())
			.html(html)
			.anchor(new Vector2i(0, 0))
			.styleClasses("cto-station")
			.listed(true)
			.build();
	}

	/**
	 * Pixel-art station badge: a little train front on a raised plate. O = border, L = light, M = main, S = side.
	 */
	private static final String[] STATION_PIXELS = {
		".OOOOOOOOO.",
		"OLLLLLLLLLO",
		"OLMMMMMMMLO",
		"OLMLLLLLMLO",
		"OLMLLLLLMLO",
		"OLMMMMMMMLO",
		"OLMOMMMOMLO",
		"OLMMMMMMMLO",
		"OLLMOLOMLLO",
		"OSSSSSSSSSO",
		"OSSSSSSSSSO",
		".OOOOOOOOO.",
	};

	static String stationIcon(Palette palette) {
		int scale = 2;
		StringBuilder svg = new StringBuilder();
		svg.append("<svg class=\"cto-station-icon\" xmlns=\"http://www.w3.org/2000/svg\" shape-rendering=\"crispEdges\" width=\"")
			.append(STATION_PIXELS[0].length() * scale).append("\" height=\"").append(STATION_PIXELS.length * scale)
			.append("\" viewBox=\"0 0 ").append(STATION_PIXELS[0].length()).append(' ').append(STATION_PIXELS.length).append("\">");
		for (int y = 0; y < STATION_PIXELS.length; y++) {
			String row = STATION_PIXELS[y];
			int x = 0;
			while (x < row.length()) {
				char c = row.charAt(x);
				int run = 1;
				while (x + run < row.length() && row.charAt(x + run) == c)
					run++;
				int rgb = switch (c) {
					case 'O' -> palette.outline();
					case 'L' -> palette.light();
					case 'M' -> palette.main();
					case 'S' -> palette.side();
					default -> -1;
				};
				if (rgb >= 0)
					svg.append("<rect x=\"").append(x).append("\" y=\"").append(y).append("\" width=\"").append(run)
						.append("\" height=\"1\" fill=\"").append(Palette.css(rgb)).append("\"/>");
				x += run;
			}
		}
		return svg.append("</svg>").toString();
	}

	private static String vars(Palette p) {
		return "--cto-main:" + Palette.css(p.main()) + ";--cto-light:" + Palette.css(p.light()) + ";--cto-side:"
			+ Palette.css(p.side()) + ";--cto-outline:" + Palette.css(p.outline());
	}

	// ------------------------------------------------------------------------------------------------------------

	private MarkerSet trackSet(BlueMapMap map) {
		return map.getMarkerSets().computeIfAbsent(TRACK_SET, k -> MarkerSet.builder()
			.label("Create Tracks")
			.toggleable(true)
			.defaultHidden(settings.defaultHidden())
			.sorting(100)
			.build());
	}

	private MarkerSet trainSet(BlueMapMap map) {
		return map.getMarkerSets().computeIfAbsent(TRAIN_SET, k -> MarkerSet.builder()
			.label("Create Trains")
			.toggleable(true)
			.defaultHidden(settings.defaultHidden())
			.sorting(101)
			.build());
	}

	static String escape(String s) {
		if (s == null)
			return "";
		StringBuilder sb = new StringBuilder(s.length());
		for (char c : s.toCharArray()) {
			switch (c) {
				case '<' -> sb.append("&lt;");
				case '>' -> sb.append("&gt;");
				case '&' -> sb.append("&amp;");
				case '"' -> sb.append("&quot;");
				case '\'' -> sb.append("&#39;");
				default -> sb.append(c);
			}
		}
		return sb.toString();
	}
}
