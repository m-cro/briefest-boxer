package dev.briefestboxer.fabric;

import dev.briefestboxer.core.BriefestBoxerConfig;
import dev.briefestboxer.mc262.ClientOverlay;
import dev.briefestboxer.mc262.SulfurTargetCommand;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Fabric entry point: forwards Fabric events to the shared 26.2 {@link ClientOverlay}. */
public final class BriefestBoxerClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Briefest Boxer");

    private static final SulfurTargetCommand.Source<FabricClientCommandSource> COMMAND_SOURCE =
            new SulfurTargetCommand.Source<>() {
                @Override public Vec3 position(FabricClientCommandSource source) {
                    return source.getPosition();
                }

                @Override public void feedback(FabricClientCommandSource source, Component message) {
                    source.sendFeedback(message);
                }

                @Override public void error(FabricClientCommandSource source, Component message) {
                    source.sendError(message);
                }
            };

    @Override
    public void onInitializeClient() {
        LOGGER.info("Registering 26.2 entity highlights and Sulfur Cube trajectory guide");
        BriefestBoxerConfig.load(Minecraft.getInstance().gameDirectory.toPath());
        LevelRenderEvents.BEFORE_GIZMOS.register(context -> ClientOverlay.render(Minecraft.getInstance()));
        ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, context) -> SulfurTargetCommand.register(dispatcher, COMMAND_SOURCE));
        ClientTickEvents.START_CLIENT_TICK.register(ClientOverlay::beforeClientTick);
        ClientTickEvents.END_CLIENT_TICK.register(ClientOverlay::afterClientTick);
        // The integrated server (singleplayer) runs these on its own thread.
        ServerTickEvents.START_SERVER_TICK.register(ClientOverlay::beforeIntegratedServerTick);
        ServerTickEvents.END_SERVER_TICK.register(ClientOverlay::afterIntegratedServerTick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientOverlay.reset());
    }
}
