package dev.energyice.trackoverlay;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Entry point. Everything that touches the BlueMap API lives in {@link OverlayService}, which is only class-loaded
 * when BlueMap is actually installed, so the mod is harmless on clients and on servers without BlueMap.
 */
@Mod(TrackOverlayMod.MOD_ID)
public final class TrackOverlayMod {

	public static final String MOD_ID = "bluemap_trackoverlay";
	public static final Logger LOGGER = LogUtils.getLogger();

	private OverlayService service;

	public static String version() {
		return ModList.get().getModContainerById(MOD_ID)
			.map(c -> c.getModInfo().getVersion().toString())
			.orElse("dev");
	}

	public TrackOverlayMod(IEventBus modBus, ModContainer container) {
		container.registerConfig(ModConfig.Type.COMMON, OverlayConfig.SPEC);

		if (!ModList.get().isLoaded("bluemap")) {
			LOGGER.info("BlueMap is not installed, the Create track overlay stays inactive.");
			return;
		}

		NeoForge.EVENT_BUS.addListener(this::onServerStarted);
		NeoForge.EVENT_BUS.addListener(this::onServerStopping);
		NeoForge.EVENT_BUS.addListener(this::onServerTick);
	}

	private void onServerStarted(ServerStartedEvent event) {
		service = new OverlayService(event.getServer());
		service.start();
	}

	private void onServerStopping(ServerStoppingEvent event) {
		if (service != null) {
			service.stop();
			service = null;
		}
	}

	private void onServerTick(ServerTickEvent.Post event) {
		if (service != null)
			service.tick();
	}
}
