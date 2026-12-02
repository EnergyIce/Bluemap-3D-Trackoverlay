package io.github.energyice.trackoverlay;

import net.createmod.catnip.config.ConfigBase;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

//Per world (serverconfig/bluemap_trackoverlay-server.toml), in Create's style: Catnip's ConfigBase, bundled with Create
public final class TrackOverlayConfig {
    private static Server server;

    private TrackOverlayConfig() {}

    static Server server() {
        return server;
    }

    static void register(IEventBus modBus, ModContainer container) {
        server = new Server();
        server.specification = new ModConfigSpec.Builder().configure(builder -> {
            server.registerAll(builder);
            return server;
        }).getRight();
        container.registerConfig(ModConfig.Type.SERVER, server.specification);
        modBus.addListener((ModConfigEvent.Loading event) -> {
            if (server.specification == event.getConfig().getSpec()) server.onLoad();
        });
        modBus.addListener((ModConfigEvent.Reloading event) -> {
            if (server.specification == event.getConfig().getSpec()) server.onReload();
        });
    }

    public static final class Server extends ConfigBase {
        public final ConfigGroup map = group(0, "map", "Create's tracks, trains and stations on BlueMap.");
        public final ConfigBool enabled = b(true, "enabled",
                "Show tracks, trains and stations on BlueMap.");
        public final ConfigBool flatView = b(true, "flatView",
                "In BlueMap's flat view: tracks and trains in the style of Create's train map.");
        public final ConfigBool view3d = b(true, "view3d",
                "In BlueMap's 3D views: tracks as white bars and trains as boxes in their map colour.");
        public final ConfigBool stations = b(true, "stations",
                "Station markers with their name.");
        public final ConfigInt trainTicks = i(20, 1, 200, "trainUpdateTicks",
                "Ticks between train position updates for the map.");
        public final ConfigInt trackTicks = i(100, 20, 6000, "trackCheckTicks",
                "Ticks between checks whether the track network changed.");
        public final ConfigFloat curveSpacing = f(1, 0.25f, 8, "curveSampleSpacing",
                "Blocks between points along curved track. Lower is smoother and bigger.");
        public final ConfigFloat trackWidth = f(2, 0.25f, 8, "trackWidth",
                "Width of the track bars in the 3D views, in blocks.");
        public final ConfigFloat trackHeight = f(0.5f, 0.05f, 4, "trackHeight",
                "Height of the track bars in the 3D views, in blocks.");

        public final ConfigGroup carriages = group(0, "carriages", "Carriages in the 3D views.");
        public final ConfigBool measureCarriages = b(true, "measureCarriages",
                "Size each carriage's box by its real blocks, measured once per carriage.",
                "Without it every carriage gets the same size.");
        public final ConfigInt measurePerTick = i(2, 1, 32, "carriagesMeasuredPerTick",
                "Carriages measured per tick, the first ones after a start take a moment each.");

        @Override
        public String getName() {
            return "server";
        }
    }
}
