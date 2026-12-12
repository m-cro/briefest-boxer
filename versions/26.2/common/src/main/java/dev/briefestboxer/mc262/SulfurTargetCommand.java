package dev.briefestboxer.mc262;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.briefestboxer.core.AimDestination;
import dev.briefestboxer.core.CommandCoordinate;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * {@code /sulfurtarget}: sets where a hit Sulfur Cube should come to rest. While a
 * destination is set, the overlay marks the spots on the targeted cube that land it there.
 *
 * <pre>
 * /sulfurtarget set &lt;x&gt; &lt;y&gt; &lt;z&gt; [radius]            a point (the cube's bottom centre)
 * /sulfurtarget area &lt;x1&gt; &lt;y1&gt; &lt;z1&gt; &lt;x2&gt; &lt;y2&gt; &lt;z2&gt;  blocks between two corners, inclusive
 * /sulfurtarget here [radius]                     where the player stands
 * /sulfurtarget clear
 * </pre>
 * Coordinates accept {@code ~} and {@code ~offset}, relative to the player.
 * Loaders supply their command source through {@link Source}.
 */
public final class SulfurTargetCommand {
    private SulfurTargetCommand() {}

    /** What the command needs from a loader's client command source. */
    public interface Source<S> {
        Vec3 position(S source);
        void feedback(S source, Component message);
        void error(S source, Component message);
    }

    public static <S> void register(CommandDispatcher<S> dispatcher, Source<S> io) {
        dispatcher.register(SulfurTargetCommand.<S>literal("sulfurtarget")
                .executes(context -> show(io, context.getSource()))
                .then(SulfurTargetCommand.<S>literal("set")
                        .then(SulfurTargetCommand.<S>coordinate("x").then(SulfurTargetCommand.<S>coordinate("y").then(SulfurTargetCommand.<S>coordinate("z")
                                .executes(context -> setPoint(io, context, AimDestination.DEFAULT_RADIUS))
                                .then(SulfurTargetCommand.<S>radiusArgument().executes(context ->
                                        setPoint(io, context, DoubleArgumentType.getDouble(context, "radius"))))))))
                .then(SulfurTargetCommand.<S>literal("area")
                        .then(SulfurTargetCommand.<S>coordinate("x1").then(SulfurTargetCommand.<S>coordinate("y1").then(SulfurTargetCommand.<S>coordinate("z1")
                                .then(SulfurTargetCommand.<S>coordinate("x2").then(SulfurTargetCommand.<S>coordinate("y2").then(SulfurTargetCommand.<S>coordinate("z2")
                                        .executes(context -> setArea(io, context)))))))))
                .then(SulfurTargetCommand.<S>literal("here")
                        .executes(context -> here(io, context.getSource(), AimDestination.DEFAULT_RADIUS))
                        .then(SulfurTargetCommand.<S>radiusArgument().executes(context ->
                                here(io, context.getSource(), DoubleArgumentType.getDouble(context, "radius")))))
                .then(SulfurTargetCommand.<S>literal("clear").executes(context -> {
                    AimDestination.clear();
                    io.feedback(context.getSource(), Component.literal("Sulfur Cube destination cleared."));
                    return 1;
                })));
    }

    private static <S> LiteralArgumentBuilder<S> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private static <S> RequiredArgumentBuilder<S, CommandCoordinate> coordinate(String name) {
        return RequiredArgumentBuilder.argument(name, CoordinateArgument.coordinate());
    }

    private static <S> RequiredArgumentBuilder<S, Double> radiusArgument() {
        return RequiredArgumentBuilder.argument("radius",
                DoubleArgumentType.doubleArg(AimDestination.MIN_RADIUS, AimDestination.MAX_RADIUS));
    }

    private static <S> int setPoint(Source<S> io, CommandContext<S> context, double radius) {
        Vec3 origin = io.position(context.getSource());
        return announce(io, context.getSource(), AimDestination.set(
                CoordinateArgument.get(context, "x").resolvePoint(origin.x, true),
                CoordinateArgument.get(context, "y").resolvePoint(origin.y, false),
                CoordinateArgument.get(context, "z").resolvePoint(origin.z, true), radius));
    }

    private static <S> int setArea(Source<S> io, CommandContext<S> context) {
        Vec3 origin = io.position(context.getSource());
        try {
            return announce(io, context.getSource(), AimDestination.set(AimDestination.Target.blockArea(
                    CoordinateArgument.get(context, "x1").resolveBlock(origin.x),
                    CoordinateArgument.get(context, "y1").resolveBlock(origin.y),
                    CoordinateArgument.get(context, "z1").resolveBlock(origin.z),
                    CoordinateArgument.get(context, "x2").resolveBlock(origin.x),
                    CoordinateArgument.get(context, "y2").resolveBlock(origin.y),
                    CoordinateArgument.get(context, "z2").resolveBlock(origin.z))));
        } catch (IllegalArgumentException tooLarge) {
            io.error(context.getSource(), Component.literal("Sulfur Cube destination " + tooLarge.getMessage() + "."));
            return 0;
        }
    }

    private static <S> int here(Source<S> io, S source, double radius) {
        Vec3 feet = io.position(source);
        return announce(io, source, AimDestination.set(feet.x, feet.y, feet.z, radius));
    }

    private static <S> int show(Source<S> io, S source) {
        AimDestination.Target target = AimDestination.current();
        if (target == null) {
            io.feedback(source, Component.literal("No Sulfur Cube destination. Use /sulfurtarget set <x> <y> <z> [radius],"
                    + " /sulfurtarget area <x1> <y1> <z1> <x2> <y2> <z2> or /sulfurtarget here [radius]"
                    + " (coordinates accept ~)."));
            return 0;
        }
        return announce(io, source, target);
    }

    private static <S> int announce(Source<S> io, S source, AimDestination.Target target) {
        io.feedback(source, Component.literal(describe(target)
                + ". Look at an adult Sulfur Cube: green spots send it there."));
        return 1;
    }

    static String describe(AimDestination.Target target) {
        if (target.box) {
            return String.format(java.util.Locale.ROOT, "Sulfur Cube destination: area %.1f %.1f %.1f to %.1f %.1f %.1f",
                    target.minX, target.minY, target.minZ, target.maxX, target.maxY, target.maxZ);
        }
        return String.format(java.util.Locale.ROOT, "Sulfur Cube destination: %.2f %.2f %.2f (within %.2f blocks)",
                target.x, target.y, target.z, target.radius);
    }
}
