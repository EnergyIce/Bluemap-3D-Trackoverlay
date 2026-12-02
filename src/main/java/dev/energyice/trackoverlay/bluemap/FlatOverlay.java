package dev.energyice.trackoverlay.bluemap;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.flowpowered.math.vector.Vector3d;

import de.bluecolored.bluemap.api.BlueMapMap;
import de.bluecolored.bluemap.api.markers.HtmlMarker;
import de.bluecolored.bluemap.api.markers.LineMarker;
import de.bluecolored.bluemap.api.markers.Marker;
import de.bluecolored.bluemap.api.markers.MarkerSet;
import de.bluecolored.bluemap.api.markers.POIMarker;
import de.bluecolored.bluemap.api.math.Color;
import de.bluecolored.bluemap.api.math.Line;
import dev.energyice.trackoverlay.OverlayConfig;
import dev.energyice.trackoverlay.model.Snapshots;
import dev.energyice.trackoverlay.model.Snapshots.LiveLayer;
import dev.energyice.trackoverlay.model.Snapshots.LiveSnapshot;
import dev.energyice.trackoverlay.model.Snapshots.TrackLayer;
import dev.energyice.trackoverlay.model.Snapshots.TrackPath;
import dev.energyice.trackoverlay.model.Snapshots.TrackSnapshot;

/**
 * The flat overlay: Create's track graph as regular BlueMap markers. Line markers ignore the depth buffer so the
 * tracks stay visible on top of terrain, roofs and tunnels in the top-down view. The 3D overlay script hides the
 * line markers again while the perspective / free-flight view is active.
 */
public final class FlatOverlay {

	/** Marker set ids, also used by the 3D overlay script to find them. */
	public static final String TRACK_SET = "create-tracks";
	public static final String TRAIN_SET = "create-trains";

	private static final String TRACK_PREFIX = "track-";
	private static final String STATION_PREFIX = "station-";
	private static final String TRAIN_PREFIX = "train-";
	private static final String TRAIN_LABEL_SUFFIX = "-label";

	public static final String STATION_ICON = WebOverlay.ASSET_PATH + "station.svg";

	/**
	 * @param trackColor 'network' or a CSS color
	 * @param customIcons whether the bundled station icon was installed into the webroot
	 */
	public record Settings(String trackColor, int trackWidth, boolean stations, boolean trains, int trainWidth,
						   boolean defaultHidden, boolean customIcons) {

		public static Settings fromConfig(boolean customIcons) {
			return new Settings(
				OverlayConfig.FLAT_TRACK_COLOR.get(),
				OverlayConfig.FLAT_TRACK_WIDTH.get(),
				OverlayConfig.FLAT_STATIONS.get(),
				OverlayConfig.FLAT_TRAINS.get(),
				OverlayConfig.FLAT_TRAIN_WIDTH.get(),
				OverlayConfig.FLAT_DEFAULT_HIDDEN.get(),
				customIcons);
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
		String colorSetting = settings.trackColor().trim();
		Color fixedColor = colorSetting.equalsIgnoreCase("network") ? null : parseColor(colorSetting);
		int width = settings.trackWidth();

		mapsByDim.forEach((dim, maps) -> {
			TrackLayer layer = snapshot.dimensions().get(dim);
			List<TrackPath> paths = layer == null ? List.of() : layer.paths();

			Set<String> keys = new HashSet<>();
			Map<String, Marker> markers = new java.util.HashMap<>();
			for (TrackPath path : paths) {
				String key = TRACK_PREFIX + path.id();
				keys.add(key);
				markers.put(key, trackMarker(path, fixedColor != null ? fixedColor : new Color(path.color(), 1f), width));
			}

			for (BlueMapMap map : maps) {
				MarkerSet set = trackSet(map);
				set.getMarkers().keySet().removeIf(k -> k.startsWith(TRACK_PREFIX) && !keys.contains(k));
				set.getMarkers().putAll(markers);
			}
		});
	}

	private static LineMarker trackMarker(TrackPath path, Color color, int width) {
		double[] p = path.points();
		Line.Builder line = Line.builder();
		for (int i = 0; i < p.length; i += 3)
			line.addPoint(new Vector3d(p[i], p[i + 1] + 0.2, p[i + 2]));

		return LineMarker.builder()
			.label("Track network " + path.graphId())
			.detail("<b>Track network " + path.graphId() + "</b><br>" + Math.round(path.length()) + " blocks")
			.line(line.build())
			.centerPosition()
			.lineColor(color)
			.lineWidth(width)
			.depthTestEnabled(false)
			.listed(false)
			.build();
	}

	// ------------------------------------------------------------------------------------------------------------
	// Live: trains & stations
	// ------------------------------------------------------------------------------------------------------------

	public void updateLive(Map<String, List<BlueMapMap>> mapsByDim, LiveSnapshot snapshot) {
		boolean showTrains = settings.trains();
		boolean showStations = settings.stations();
		int trainWidth = settings.trainWidth();

		mapsByDim.forEach((dim, maps) -> {
			LiveLayer layer = snapshot.dimensions().get(dim);

			Map<String, Marker> trainMarkers = new java.util.HashMap<>();
			if (showTrains && layer != null)
				for (Snapshots.Train train : layer.trains()) {
					trainMarkers.put(TRAIN_PREFIX + train.id(), trainBody(train, trainWidth));
					trainMarkers.put(TRAIN_PREFIX + train.id() + TRAIN_LABEL_SUFFIX, trainLabel(train));
				}

			Map<String, Marker> stationMarkers = new java.util.HashMap<>();
			if (showStations && layer != null)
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

	private static LineMarker trainBody(Snapshots.Train train, int width) {
		Line.Builder line = Line.builder();
		for (Snapshots.Carriage c : train.carriages()) {
			line.addPoint(new Vector3d(c.front()[0], c.front()[1] + 1, c.front()[2]));
			line.addPoint(new Vector3d(c.back()[0], c.back()[1] + 1, c.back()[2]));
		}
		return LineMarker.builder()
			.label(train.name())
			.detail(trainDetail(train))
			.line(line.build())
			.centerPosition()
			.lineColor(new Color(train.color(), 1f))
			.lineWidth(width)
			.depthTestEnabled(false)
			.listed(false)
			.build();
	}

	private static HtmlMarker trainLabel(Snapshots.Train train) {
		double[] front = train.carriages().get(0).front();
		String css = String.format(Locale.ROOT, "#%06x", train.color());
		String html = "<div class=\"cto-train-label" + (train.derailed() ? " cto-derailed" : "") + "\" style=\"--cto-color:"
			+ css + "\"><span class=\"cto-dot\"></span>" + escape(train.name())
			+ (Math.abs(train.speed()) > 0.05
			? "<span class=\"cto-speed\">" + String.format(Locale.ROOT, "%.0f m/s", Math.abs(train.speed())) + "</span>"
			: "")
			+ "</div>";
		return HtmlMarker.builder()
			.label(train.name())
			.position(front[0], front[1] + 1.5, front[2])
			.html(html)
			.anchor(new com.flowpowered.math.vector.Vector2i(0, 0))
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

	private POIMarker stationMarker(Snapshots.Station station) {
		POIMarker.Builder b = POIMarker.builder()
			.label(station.name())
			.position(station.x(), station.y() + 1, station.z())
			.detail("<b>" + escape(station.name()) + "</b>"
				+ (station.presentTrain() != null ? "<br>Train: " + escape(station.presentTrain()) : ""))
			.styleClasses("cto-station")
			.listed(true);
		if (settings.customIcons())
			b.icon(STATION_ICON, 12, 12);
		else
			b.defaultIcon();
		return b.build();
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

	private static Color parseColor(String css) {
		try {
			return new Color(css);
		} catch (RuntimeException e) {
			return new Color(0xF5A623, 1f);
		}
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
