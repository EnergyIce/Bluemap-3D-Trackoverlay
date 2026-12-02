package io.github.energyice.trackoverlay;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

//Create's railways on BlueMap (BlueMapTrains), server side only
@Mod(TrackOverlay.MOD_ID)
public final class TrackOverlay {
    public static final String MOD_ID = "bluemap_trackoverlay";

    public TrackOverlay(IEventBus modBus, ModContainer container) {
        TrackOverlayConfig.register(modBus, container);
        BlueMapTrains.register();
    }
}
