package dev.briefestboxer.mc262;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.briefestboxer.core.AimDestination;
import dev.briefestboxer.core.AimRoute;
import dev.briefestboxer.core.CommandCoordinate;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;

/**
 * {@code /sulfurtarget}: sets where a hit Sulfur Cube should go. While a route is
 * set, the overlay marks the spots on the targeted cube that send it along it:
 * through every waypoint in order, then to rest in the destination.
 *
 * <pre>
 * /sulfurtarget                                    show the route
 * /sulfurtarget set &lt;x&gt; &lt;y&gt; &lt;z&gt; [radius]           destination: a point (the cube's bottom centre)
 * /sulfurtarget area &lt;x1&gt; &lt;y1&gt; &lt;z1&gt; &lt;x2&gt; &lt;y2&gt; &lt;z2&gt; destination: blocks between two corners, inclusive
 * /sulfurtarget here [radius]                      destination: where the player stands
 * /sulfurtarget via add &lt;x&gt; &lt;y&gt; &lt;z&gt; [radius]       append a waypoint the cube must touch
 * /sulfurtarget via add area &lt;x1&gt; ... &lt;z2&gt;         append an area waypoint
 * /sulfurtarget via add here [radius]              append a waypoint where the player stands
 * /sulfurtarget via insert &lt;n&gt; ...                 the same, inserted as waypoint n
 * /sulfurtarget via remove &lt;n&gt;
 * /sulfurtarget via clear
 * /sulfurtarget clear [all|destination|waypoints]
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

    /** Builds a target from a command's arguments; throws IllegalArgumentException if they are invalid. */
    private interface TargetSpec<S> {
        AimDestination.Target build(CommandContext<S> context);
    }

    /** Applies a target built from the command, e.g. as the destination or a new waypoint. */
    private interface TargetAction<S> {
        int apply(CommandContext<S> context, AimDestination.Target target);
    }

    public static <S> void register(CommandDispatcher<S> dispatcher, Source<S> io) {
        LiteralArgumentBuilder<S> via = SulfurTargetCommand.<S>literal("via")
                .executes(context -> show(io, context.getSource()))
                .then(withTarget(SulfurTargetCommand.<S>literal("add"), io, (context, waypoint) -> {
                    AimRoute route = AimDestination.addWaypoint(waypoint);
                    return announce(io, context.getSource(),
                            "Added waypoint " + route.waypoints().size() + ": " + describe(waypoint));
                }))
                .then(SulfurTargetCommand.<S>literal("insert")
                        .then(withTarget(SulfurTargetCommand.<S, Integer>argument("n", IntegerArgumentType.integer(1)),
                                io, (context, waypoint) -> {
                                    int n = IntegerArgumentType.getInteger(context, "n");
                                    AimDestination.insertWaypoint(n - 1, waypoint);
                                    return announce(io, context.getSource(),
                                            "Inserted waypoint " + n + ": " + describe(waypoint));
                                })))
                .then(SulfurTargetCommand.<S>literal("remove")
                        .then(SulfurTargetCommand.<S, Integer>argument("n", IntegerArgumentType.integer(1))
                                .executes(context -> {
                                    int n = IntegerArgumentType.getInteger(context, "n");
                                    try {
                                        AimDestination.removeWaypoint(n - 1);
                                    } catch (IllegalArgumentException invalid) {
                                        return fail(io, context.getSource(), invalid);
                                    }
                                    return announce(io, context.getSource(), "Removed waypoint " + n);
                                })))
                .then(SulfurTargetCommand.<S>literal("clear").executes(context -> {
                    AimDestination.clearWaypoints();
                    return announce(io, context.getSource(), "Waypoints cleared");
                }));

        TargetAction<S> setDestination = (context, target) -> {
            AimDestination.set(target);
            return announce(io, context.getSource(), "Destination set: " + describe(target));
        };
        dispatcher.register(SulfurTargetCommand.<S>literal("sulfurtarget")
                .executes(context -> show(io, context.getSource()))
                .then(SulfurTargetCommand.<S>literal("set").then(withPoint(io, setDestination)))
                .then(SulfurTargetCommand.<S>literal("area").then(withArea(io, setDestination)))
                .then(withHere(io, setDestination))
                .then(via)
                .then(SulfurTargetCommand.<S>literal("clear")
                        .executes(context -> clearAll(io, context.getSource()))
                        .then(SulfurTargetCommand.<S>literal("all").executes(context -> clearAll(io, context.getSource())))
                        .then(SulfurTargetCommand.<S>literal("destination").executes(context -> {
                            AimDestination.clearDestination();
                            return announce(io, context.getSource(), "Destination cleared");
                        }))
                        .then(SulfurTargetCommand.<S>literal("waypoints").executes(context -> {
                            AimDestination.clearWaypoints();
                            return announce(io, context.getSource(), "Waypoints cleared");
                        }))));
    }

    /** Adds the three ways to give a waypoint under {@code parent}: a point, {@code area} or {@code here}. */
    private static <S, B extends ArgumentBuilder<S, B>> B withTarget(B parent, Source<S> io, TargetAction<S> action) {
        return parent.then(withPoint(io, action))
                .then(SulfurTargetCommand.<S>literal("area").then(withArea(io, action)))
                .then(withHere(io, action));
    }

    /** {@code <x> <y> <z> [radius]}: whole-number x and z mean the block centre, as in vanilla. */
    private static <S> RequiredArgumentBuilder<S, CommandCoordinate> withPoint(Source<S> io, TargetAction<S> action) {
        TargetSpec<S> spec = context -> {
            Vec3 origin = io.position(context.getSource());
            return new AimDestination.Target(
                    CoordinateArgument.get(context, "x").resolvePoint(origin.x, true),
                    CoordinateArgument.get(context, "y").resolvePoint(origin.y, false),
                    CoordinateArgument.get(context, "z").resolvePoint(origin.z, true),
                    radiusOrDefault(context));
        };
        return SulfurTargetCommand.<S>coordinate("x").then(SulfurTargetCommand.<S>coordinate("y").then(SulfurTargetCommand.<S>coordinate("z")
                .executes(context -> run(io, context, spec, action))
                .then(SulfurTargetCommand.<S>radiusArgument().executes(context -> run(io, context, spec, action)))));
    }

    /** {@code <x1> <y1> <z1> <x2> <y2> <z2>}: whole blocks between two corners, inclusive (as /fill). */
    private static <S> RequiredArgumentBuilder<S, CommandCoordinate> withArea(Source<S> io, TargetAction<S> action) {
        TargetSpec<S> spec = context -> {
            Vec3 origin = io.position(context.getSource());
            return AimDestination.Target.blockArea(
                    CoordinateArgument.get(context, "x1").resolveBlock(origin.x),
                    CoordinateArgument.get(context, "y1").resolveBlock(origin.y),
                    CoordinateArgument.get(context, "z1").resolveBlock(origin.z),
                    CoordinateArgument.get(context, "x2").resolveBlock(origin.x),
                    CoordinateArgument.get(context, "y2").resolveBlock(origin.y),
                    CoordinateArgument.get(context, "z2").resolveBlock(origin.z));
        };
        return SulfurTargetCommand.<S>coordinate("x1").then(SulfurTargetCommand.<S>coordinate("y1").then(SulfurTargetCommand.<S>coordinate("z1")
                .then(SulfurTargetCommand.<S>coordinate("x2").then(SulfurTargetCommand.<S>coordinate("y2").then(SulfurTargetCommand.<S>coordinate("z2")
                        .executes(context -> run(io, context, spec, action)))))));
    }

    /** {@code here [radius]}: the player's exact position, not snapped to a block. */
    private static <S> LiteralArgumentBuilder<S> withHere(Source<S> io, TargetAction<S> action) {
        TargetSpec<S> spec = context -> {
            Vec3 feet = io.position(context.getSource());
            return new AimDestination.Target(feet.x, feet.y, feet.z, radiusOrDefault(context));
        };
        return SulfurTargetCommand.<S>literal("here")
                .executes(context -> run(io, context, spec, action))
                .then(SulfurTargetCommand.<S>radiusArgument().executes(context -> run(io, context, spec, action)));
    }

    private static <S> int run(Source<S> io, CommandContext<S> context, TargetSpec<S> spec, TargetAction<S> action) {
        try {
            return action.apply(context, spec.build(context));
        } catch (IllegalArgumentException invalid) {
            return fail(io, context.getSource(), invalid);
        }
    }

    private static <S> int fail(Source<S> io, S source, IllegalArgumentException problem) {
        io.error(source, Component.literal("Sulfur Cube route: " + problem.getMessage() + "."));
        return 0;
    }

    private static double radiusOrDefault(CommandContext<?> context) {
        try {
            return DoubleArgumentType.getDouble(context, "radius");
        } catch (IllegalArgumentException absent) {
            return AimDestination.DEFAULT_RADIUS;
        }
    }

    private static <S> LiteralArgumentBuilder<S> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private static <S, T> RequiredArgumentBuilder<S, T> argument(String name,
            com.mojang.brigadier.arguments.ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }

    private static <S> RequiredArgumentBuilder<S, CommandCoordinate> coordinate(String name) {
        return argument(name, CoordinateArgument.coordinate());
    }

    private static <S> RequiredArgumentBuilder<S, Double> radiusArgument() {
        return argument("radius", DoubleArgumentType.doubleArg(AimDestination.MIN_RADIUS, AimDestination.MAX_RADIUS));
    }

    private static <S> int clearAll(Source<S> io, S source) {
        AimDestination.clear();
        io.feedback(source, Component.literal("Sulfur Cube route cleared."));
        return 1;
    }

    private static <S> int show(Source<S> io, S source) {
        AimRoute route = AimDestination.route();
        if (route.isEmpty()) {
            io.feedback(source, Component.literal("No Sulfur Cube route. Set where it should come to rest with"
                    + " /sulfurtarget set <x> <y> <z> [radius], /sulfurtarget area <x1> <y1> <z1> <x2> <y2> <z2>"
                    + " or /sulfurtarget here [radius], and spots it must touch on the way with"
                    + " /sulfurtarget via add ... (coordinates accept ~)."));
            return 0;
        }
        describeRoute(io, source, route);
        return 1;
    }

    private static <S> int announce(Source<S> io, S source, String change) {
        io.feedback(source, Component.literal(change + "."));
        AimRoute route = AimDestination.route();
        if (route.isEmpty()) return 1;
        describeRoute(io, source, route);
        return 1;
    }

    private static <S> void describeRoute(Source<S> io, S source, AimRoute route) {
        List<AimDestination.Target> waypoints = route.waypoints();
        for (int i = 0; i < waypoints.size(); i++) {
            io.feedback(source, Component.literal("  Waypoint " + (i + 1) + ": " + describe(waypoints.get(i))));
        }
        AimDestination.Target destination = route.destination();
        io.feedback(source, Component.literal(destination == null
                ? "  Destination: none (the cube may stop anywhere)"
                : "  Destination: " + describe(destination)));
        String goal = waypoints.isEmpty() ? "send it to the destination"
                : destination == null ? "send it through every waypoint in order"
                : "send it through every waypoint in order, then to the destination";
        io.feedback(source, Component.literal("Look at an adult Sulfur Cube: green spots " + goal + "."));
    }

    static String describe(AimDestination.Target target) {
        if (target.box) {
            return String.format(Locale.ROOT, "area %.1f %.1f %.1f to %.1f %.1f %.1f",
                    target.minX, target.minY, target.minZ, target.maxX, target.maxY, target.maxZ);
        }
        return String.format(Locale.ROOT, "%.2f %.2f %.2f (within %.2f blocks)",
                target.x, target.y, target.z, target.radius);
    }
}
