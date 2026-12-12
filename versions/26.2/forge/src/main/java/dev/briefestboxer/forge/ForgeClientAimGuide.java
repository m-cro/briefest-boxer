package dev.briefestboxer.forge;

import dev.briefestboxer.core.BriefestBoxerConfig;
import dev.briefestboxer.mc262.ClientOverlay;
import dev.briefestboxer.mc262.SulfurTargetCommand;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RenderAvatarEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.listener.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Forge entry point: forwards Forge events to the shared 26.2 {@link ClientOverlay}. */
@Mod.EventBusSubscriber(modid = BriefestBoxerMod.MOD_ID, value = Dist.CLIENT)
public final class ForgeClientAimGuide {
    private static boolean configLoaded;
    private static boolean submittedThisFrame;

    private static final SulfurTargetCommand.Source<CommandSourceStack> COMMAND_SOURCE =
            new SulfurTargetCommand.Source<>() {
                @Override public Vec3 position(CommandSourceStack source) {
                    return source.getPosition();
                }

                @Override public void feedback(CommandSourceStack source, Component message) {
                    source.sendSuccess(() -> message, false);
                }

                @Override public void error(CommandSourceStack source, Component message) {
                    source.sendFailure(message);
                }
            };

    private ForgeClientAimGuide() {}

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        SulfurTargetCommand.register(event.getDispatcher(), COMMAND_SOURCE);
    }

    /** The integrated server (singleplayer) posts these on its own thread. */
    @SubscribeEvent
    public static void onServerTickStart(TickEvent.ServerTickEvent.Pre event) {
        ClientOverlay.beforeIntegratedServerTick(event.server());
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent.Post event) {
        ClientOverlay.afterIntegratedServerTick(event.server());
    }

    @SubscribeEvent
    public static void onClientTickStart(TickEvent.ClientTickEvent.Pre event) {
        ClientOverlay.beforeClientTick(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        ClientOverlay.afterClientTick(client);
        if (!configLoaded && client.level != null) {
            BriefestBoxerConfig.load(client.gameDirectory.toPath());
            configLoaded = true;
        }
    }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent.Pre event) {
        submittedThisFrame = false;
    }

    @SubscribeEvent
    public static void onLivingRender(RenderLivingEvent.Pre event) {
        submitOverlay();
    }

    @SubscribeEvent
    public static void onAvatarRender(RenderAvatarEvent.Pre event) {
        submitOverlay();
    }

    /**
     * Forge has no hook just before gizmos are finalised, so the overlay is queued
     * from the first entity render of each frame: that has the current camera and
     * runs before gizmo finalisation.
     */
    private static void submitOverlay() {
        if (submittedThisFrame) return;
        submittedThisFrame = true;
        ClientOverlay.render(Minecraft.getInstance());
    }
}
