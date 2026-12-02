package dev.energyice.trackoverlay;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class OverlayConfig {

	public static final ModConfigSpec SPEC;

	// general
	public static final ModConfigSpec.IntValue LIVE_UPDATE_TICKS;
	public static final ModConfigSpec.IntValue TRACK_CHECK_TICKS;
	public static final ModConfigSpec.DoubleValue CURVE_SAMPLE_SPACING;

	// flat overlay (BlueMap markers)
	public static final ModConfigSpec.BooleanValue FLAT_ENABLED;
	public static final ModConfigSpec.BooleanValue FLAT_DEFAULT_HIDDEN;
	public static final ModConfigSpec.IntValue FLAT_TRACK_WIDTH;
	public static final ModConfigSpec.ConfigValue<String> FLAT_TRACK_COLOR;
	public static final ModConfigSpec.BooleanValue FLAT_STATIONS;
	public static final ModConfigSpec.BooleanValue FLAT_TRAINS;
	public static final ModConfigSpec.IntValue FLAT_TRAIN_WIDTH;

	// 3d overlay (webapp script)
	public static final ModConfigSpec.BooleanValue WEB_ENABLED;
	public static final ModConfigSpec.BooleanValue WEB_INSTALL_SCRIPT;

	static {
		ModConfigSpec.Builder b = new ModConfigSpec.Builder();

		b.push("general");
		LIVE_UPDATE_TICKS = b
			.comment("How often (in ticks) live data (trains, signals, stations) is pushed to BlueMap.")
			.defineInRange("liveUpdateTicks", 20, 5, 1200);
		TRACK_CHECK_TICKS = b
			.comment("How often (in ticks) the track graph is checked for changes. Geometry is only rebuilt when it changed.")
			.defineInRange("trackCheckTicks", 100, 20, 12000);
		CURVE_SAMPLE_SPACING = b
			.comment("Distance in blocks between sampled points on curved track.")
			.defineInRange("curveSampleSpacing", 1.0, 0.25, 8.0);
		b.pop();

		b.push("flat");
		FLAT_ENABLED = b
			.comment("Draw the track graph as BlueMap line/POI markers (works in every view, made for the flat view).")
			.define("enabled", true);
		FLAT_DEFAULT_HIDDEN = b
			.comment("Whether the marker sets start hidden in the web map menu.")
			.define("defaultHidden", false);
		FLAT_TRACK_WIDTH = b
			.comment("Line width of tracks in pixels.")
			.defineInRange("trackWidth", 3, 1, 32);
		FLAT_TRACK_COLOR = b
			.comment("Track color: 'network' to use each network's own color, or a hex color like '#7c57d4'.",
				"Borders, side faces and shadows are derived from this color, in the flat and the 3D overlay.")
			.define("trackColor", "network");
		FLAT_STATIONS = b
			.comment("Show stations as POI markers.")
			.define("stations", true);
		FLAT_TRAINS = b
			.comment("Show trains (live) as colored line segments with a name label.")
			.define("trains", true);
		FLAT_TRAIN_WIDTH = b
			.comment("Line width of trains in pixels.")
			.defineInRange("trainWidth", 7, 1, 32);
		b.pop();

		b.push("web3d");
		WEB_ENABLED = b
			.comment("Export track/train data for the 3D overlay script into BlueMap's webroot.")
			.define("enabled", true);
		WEB_INSTALL_SCRIPT = b
			.comment("Copy the 3D overlay script/style into the webroot and register them with the BlueMap webapp.")
			.define("installScript", true);
		b.pop();

		SPEC = b.build();
	}

	/** The configured fixed track color, or {@code null} for per-network colors. */
	public static Integer trackColorOverride() {
		String value = FLAT_TRACK_COLOR.get().trim();
		if (value.equalsIgnoreCase("network"))
			return null;
		try {
			return Integer.parseInt(value.startsWith("#") ? value.substring(1) : value, 16) & 0xFFFFFF;
		} catch (NumberFormatException e) {
			TrackOverlayMod.LOGGER.warn("Invalid trackColor '{}', using network colors", value);
			return null;
		}
	}

	private OverlayConfig() {}
}
