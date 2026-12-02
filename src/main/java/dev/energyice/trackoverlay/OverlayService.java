package dev.energyice.trackoverlay;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import de.bluecolored.bluemap.api.BlueMapAPI;
import de.bluecolored.bluemap.api.BlueMapMap;
import dev.energyice.trackoverlay.bluemap.FlatOverlay;
import dev.energyice.trackoverlay.bluemap.WebOverlay;
import dev.energyice.trackoverlay.model.Snapshots.LiveSnapshot;
import dev.energyice.trackoverlay.model.Snapshots.TrackSnapshot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Captures snapshots on the server thread and hands them to the BlueMap side on a worker thread.
 */
public final class OverlayService {

	private final MinecraftServer server;
	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "BlueMap-TrackOverlay");
		t.setDaemon(true);
		return t;
	});

	private final Consumer<BlueMapAPI> onEnable = this::onBlueMapEnable;
	private final Consumer<BlueMapAPI> onDisable = this::onBlueMapDisable;

	private volatile BlueMapAPI api;
	private volatile FlatOverlay flat;
	private volatile WebOverlay web;

	private int ticks;
	private long lastTrackSignature = Long.MIN_VALUE;
	private long trackVersion;
	private TrackSnapshot lastTracks;

	public OverlayService(MinecraftServer server) {
		this.server = server;
	}

	public void start() {
		BlueMapAPI.onEnable(onEnable);
		BlueMapAPI.onDisable(onDisable);
	}

	public void stop() {
		BlueMapAPI.unregisterListener(onEnable);
		BlueMapAPI.unregisterListener(onDisable);
		worker.shutdown();
	}

	private void onBlueMapEnable(BlueMapAPI api) {
		this.api = api;
		boolean assets = OverlayConfig.WEB_INSTALL_SCRIPT.get();
		this.flat = OverlayConfig.FLAT_ENABLED.get() ? new FlatOverlay(FlatOverlay.Settings.fromConfig()) : null;
		this.web = OverlayConfig.WEB_ENABLED.get() ? new WebOverlay(api.getWebApp()) : null;
		if (assets)
			WebOverlay.installAssets(api.getWebApp());
		// force a full rebuild on the next tick (BlueMap reloads drop all API markers)
		server.execute(() -> lastTrackSignature = Long.MIN_VALUE);
		TrackOverlayMod.LOGGER.info("BlueMap detected, Create track overlay enabled (flat: {}, 3d: {}).",
			flat != null, web != null);
	}

	private void onBlueMapDisable(BlueMapAPI api) {
		this.api = null;
		this.flat = null;
		this.web = null;
	}

	/** Called at the end of every server tick, on the server thread. */
	public void tick() {
		BlueMapAPI api = this.api;
		if (api == null)
			return;
		ticks++;

		boolean checkTracks = ticks % OverlayConfig.TRACK_CHECK_TICKS.get() == 0 || lastTrackSignature == Long.MIN_VALUE;
		boolean updateLive = ticks % OverlayConfig.LIVE_UPDATE_TICKS.get() == 0;
		if (!checkTracks && !updateLive)
			return;

		TrackSnapshot tracks = null;
		if (checkTracks) {
			try {
				long signature = CreateExtractor.trackSignature();
				if (signature != lastTrackSignature) {
					lastTrackSignature = signature;
					tracks = new TrackSnapshot(++trackVersion,
						CreateExtractor.extractTracks(OverlayConfig.CURVE_SAMPLE_SPACING.get(), OverlayConfig.trackColorOverride()));
					lastTracks = tracks;
				}
			} catch (RuntimeException e) {
				TrackOverlayMod.LOGGER.warn("Failed to read Create track graph", e);
			}
		}

		LiveSnapshot live = null;
		if (updateLive) {
			try {
				live = new LiveSnapshot(System.currentTimeMillis(), CreateExtractor.extractLive(OverlayConfig.trackColorOverride()));
			} catch (RuntimeException e) {
				TrackOverlayMod.LOGGER.warn("Failed to read Create trains", e);
			}
		}

		Map<String, List<BlueMapMap>> maps = mapsByDimension(api);
		TrackSnapshot finalTracks = tracks;
		LiveSnapshot finalLive = live;
		FlatOverlay flat = this.flat;
		WebOverlay web = this.web;
		long version = lastTracks == null ? 0 : lastTracks.version();

		worker.execute(() -> {
			try {
				if (finalTracks != null) {
					if (flat != null)
						flat.updateTracks(maps, finalTracks);
					if (web != null)
						web.writeTracks(maps, finalTracks);
				}
				if (finalLive != null) {
					if (flat != null)
						flat.updateLive(maps, finalLive);
					if (web != null)
						web.writeLive(maps, finalLive, version);
				}
			} catch (Exception e) {
				TrackOverlayMod.LOGGER.warn("Failed to update BlueMap track overlay", e);
			}
		});
	}

	/** dimension id -> BlueMap maps rendering that dimension. */
	private Map<String, List<BlueMapMap>> mapsByDimension(BlueMapAPI api) {
		Map<String, List<BlueMapMap>> result = new HashMap<>();
		for (ServerLevel level : server.getAllLevels()) {
			api.getWorld(level).ifPresent(world -> {
				if (!world.getMaps().isEmpty())
					result.put(level.dimension().location().toString(), new ArrayList<>(world.getMaps()));
			});
		}
		return result;
	}
}
