package dev.briefestboxer.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AimRouteTest {
    /** A point-sized hitbox, so distances are measured from the path itself. */
    private static final double NO_SIZE = 0.0;

    @AfterEach
    void reset() {
        AimDestination.clear();
    }

    private static List<Vec3> path(double... xyz) {
        List<Vec3> points = new ArrayList<Vec3>();
        for (int i = 0; i < xyz.length; i += 3) points.add(new Vec3(xyz[i], xyz[i + 1], xyz[i + 2]));
        return points;
    }

    private static AimDestination.Target point(double x, double y, double z, double radius) {
        return new AimDestination.Target(x, y, z, radius);
    }

    @Test
    void touchesAWaypointPassedBetweenTwoTicks() {
        // A fast cube jumps from x=0 to x=10 in one tick, straight through the waypoint.
        AimRoute route = AimRoute.EMPTY.withWaypoint(point(5, 0, 0, 0.25));
        AimRoute.Progress progress = route.evaluate(path(0, 0, 0, 10, 0, 0), NO_SIZE, NO_SIZE);
        assertTrue(progress.complete());
    }

    @Test
    void reportsHowFarThePathMissesAWaypoint() {
        AimRoute route = AimRoute.EMPTY.withWaypoint(point(5, 3, 0, 1.0));
        AimRoute.Progress progress = route.evaluate(path(0, 0, 0, 10, 0, 0), NO_SIZE, NO_SIZE);
        assertFalse(progress.complete());
        assertEquals(0, progress.reached);
        assertEquals(2.0, progress.miss, 1e-6);
    }

    @Test
    void theHitboxTouchesBeforeTheCentreArrives() {
        // Centre passes 1.4 below the point; a hitbox 1 tall reaches 0.5 up, plus a 1.0 radius.
        AimRoute route = AimRoute.EMPTY.withWaypoint(point(5, 1.4, 0, 1.0));
        assertTrue(route.evaluate(path(0, 0, 0, 10, 0, 0), 0.5, 0.5).complete());
        assertFalse(route.evaluate(path(0, 0, 0, 10, 0, 0), NO_SIZE, NO_SIZE).complete());
    }

    @Test
    void areaWaypointsCountWhenTheHitboxOverlapsThem() {
        AimRoute route = AimRoute.EMPTY.withWaypoint(AimDestination.Target.blockArea(4, 2, 0, 4, 2, 0));
        // Centre at y=1.5 with half height 0.5 just reaches the block's floor at y=2.
        assertTrue(route.evaluate(path(0, 1.5, 0.5, 10, 1.5, 0.5), 0.5, 0.5).complete());
        assertFalse(route.evaluate(path(0, 1.4, 0.5, 10, 1.4, 0.5), 0.5, 0.5).complete());
        // A diagonal segment that cuts through a corner of the block.
        assertTrue(route.evaluate(path(3, 1.5, 0.5, 5, 3.5, 0.5), NO_SIZE, NO_SIZE).complete());
    }

    @Test
    void waypointsMustBeTouchedInOrder() {
        AimDestination.Target first = point(10, 0, 0, 0.5);
        AimDestination.Target second = point(0, 0, 0, 0.5);
        AimRoute route = AimRoute.EMPTY.withWaypoint(first).withWaypoint(second);
        // Out and back: second, then first, then second again.
        assertTrue(route.evaluate(path(0, 0, 0, 10, 0, 0, 0, 0, 0), NO_SIZE, NO_SIZE).complete());
        // Only out: touches second before first, never after.
        AimRoute.Progress oneWay = route.evaluate(path(0, 0, 0, 10, 0, 0), NO_SIZE, NO_SIZE);
        assertEquals(1, oneWay.reached);
        assertFalse(oneWay.complete());
    }

    @Test
    void twoWaypointsCanBeTouchedInTheSameTick() {
        AimRoute route = AimRoute.EMPTY.withWaypoint(point(3, 0, 0, 0.25)).withWaypoint(point(7, 0, 0, 0.25));
        assertTrue(route.evaluate(path(0, 0, 0, 10, 0, 0), NO_SIZE, NO_SIZE).complete());
    }

    @Test
    void waypointsInOneTickMustStillBeTouchedInOrder() {
        AimRoute route = AimRoute.EMPTY.withWaypoint(point(7, 0, 0, 0.25)).withWaypoint(point(3, 0, 0, 0.25));
        AimRoute.Progress progress = route.evaluate(path(0, 0, 0, 10, 0, 0), NO_SIZE, NO_SIZE);
        assertEquals(1, progress.reached);
    }

    @Test
    void firstTouchIsWhereTheHitboxFirstReachesTheTarget() {
        Vec3 a = new Vec3(0, 0, 0), b = new Vec3(10, 0, 0);
        assertEquals(0.4, point(5, 0, 0, 1.0).firstTouch(a, b, 0, 0), 1e-6);
        assertEquals(0.35, point(5, 0, 0, 1.0).firstTouch(a, b, 0.5, 0.5), 1e-6);
        assertEquals(0.4, AimDestination.Target.box(4, -1, -1, 6, 1, 1).firstTouch(a, b, 0, 0), 1e-9);
        assertEquals(0.0, point(0, 0, 0, 1.0).firstTouch(a, b, 0, 0), 1e-9);
        assertEquals(-1.0, point(5, 3, 0, 1.0).firstTouch(a, b, 0, 0));
    }

    @Test
    void theDestinationIsWhereTheCubeComesToRestAfterTheWaypoints() {
        // Destinations are measured at the cube's bottom centre, half a height below its centre.
        AimRoute route = AimRoute.EMPTY.withWaypoint(point(5, 0.5, 0, 0.5)).withDestination(point(10, 0, 0, 0.5));
        assertTrue(route.evaluate(path(0, 0.5, 0, 10, 0.5, 0), 0.5, 0.5).complete());

        AimRoute.Progress missedWaypoint = route.evaluate(path(0, 5.5, 0, 10, 0.5, 0), 0.5, 0.5);
        assertEquals(0, missedWaypoint.reached);

        AimRoute.Progress shortOfDestination = route.evaluate(path(0, 0.5, 0, 8, 0.5, 0), 0.5, 0.5);
        assertEquals(1, shortOfDestination.reached);
        assertEquals(1.5, shortOfDestination.miss, 1e-9);
    }

    @Test
    void aCubeThatNeverMovesIsJudgedWhereItIs() {
        AimRoute route = AimRoute.EMPTY.withWaypoint(point(0, 0, 0, 0.5));
        assertTrue(route.evaluate(path(0.2, 0, 0), NO_SIZE, NO_SIZE).complete());
        assertFalse(route.evaluate(path(2, 0, 0), NO_SIZE, NO_SIZE).complete());
    }

    @Test
    void progressPrefersMoreStagesThenTheNearerMiss() {
        AimRoute route = AimRoute.EMPTY.withWaypoint(point(5, 0, 0, 0.5)).withWaypoint(point(5, 9, 0, 0.5));
        AimRoute.Progress first = route.evaluate(path(0, 0, 0, 10, 0, 0), NO_SIZE, NO_SIZE);
        AimRoute.Progress none = route.evaluate(path(0, 2, 0, 10, 2, 0), NO_SIZE, NO_SIZE);
        AimRoute.Progress nearer = route.evaluate(path(0, 1, 0, 10, 1, 0), NO_SIZE, NO_SIZE);
        assertTrue(first.betterThan(none));
        assertTrue(nearer.betterThan(none));
        assertFalse(none.betterThan(nearer));
    }

    @Test
    void editsInsertRemoveAndKeepTheDestination() {
        AimDestination.Target a = point(1, 0, 0, 1), b = point(2, 0, 0, 1), c = point(3, 0, 0, 1);
        AimDestination.Target end = point(9, 0, 0, 1);
        AimDestination.set(end);
        AimDestination.addWaypoint(a);
        AimDestination.addWaypoint(c);
        AimDestination.insertWaypoint(1, b);
        assertEquals(Arrays.asList(a, b, c), AimDestination.route().waypoints());
        assertEquals(end, AimDestination.current());

        AimDestination.removeWaypoint(0);
        assertEquals(Arrays.asList(b, c), AimDestination.route().waypoints());
        AimDestination.clearDestination();
        assertNull(AimDestination.current());
        assertEquals(2, AimDestination.route().stages());
        AimDestination.clearWaypoints();
        assertTrue(AimDestination.route().isEmpty());
    }

    @Test
    void rejectsOutOfRangeEditsAndTooManyWaypoints() {
        AimDestination.Target a = point(1, 0, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> AimDestination.removeWaypoint(0));
        assertThrows(IllegalArgumentException.class, () -> AimDestination.insertWaypoint(1, a));
        for (int i = 0; i < AimRoute.MAX_WAYPOINTS; i++) AimDestination.addWaypoint(a);
        assertThrows(IllegalArgumentException.class, () -> AimDestination.addWaypoint(a));
        assertEquals(AimRoute.MAX_WAYPOINTS, AimDestination.route().waypoints().size());
    }

    @Test
    void stagesListWaypointsThenTheDestination() {
        AimDestination.Target a = point(1, 0, 0, 1), end = point(9, 0, 0, 1);
        AimRoute route = AimRoute.EMPTY.withWaypoint(a).withDestination(end);
        assertEquals(a, route.stage(0));
        assertEquals(end, route.stage(1));
        assertFalse(route.isDestinationStage(0));
        assertTrue(route.isDestinationStage(1));
        assertThrows(IndexOutOfBoundsException.class, () -> route.stage(2));
    }

    @Test
    void segmentDistanceMatchesBruteForce() {
        AimDestination.Target sphere = point(0.3, -1.2, 2.0, 0.4);
        AimDestination.Target box = AimDestination.Target.box(-1, 0, -1, 1, 2, 3);
        java.util.Random random = new java.util.Random(7);
        for (int trial = 0; trial < 500; trial++) {
            Vec3 a = new Vec3(random.nextGaussian() * 4, random.nextGaussian() * 4, random.nextGaussian() * 4);
            Vec3 b = new Vec3(random.nextGaussian() * 4, random.nextGaussian() * 4, random.nextGaussian() * 4);
            for (AimDestination.Target target : new AimDestination.Target[] {sphere, box}) {
                double brute = Double.POSITIVE_INFINITY;
                for (int i = 0; i <= 20000; i++) {
                    double t = i / 20000.0;
                    Vec3 p = new Vec3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
                    brute = Math.min(brute, target.touchDistance(p, p, 0.25, 0.5, Double.POSITIVE_INFINITY));
                }
                double exact = target.touchDistance(a, b, 0.25, 0.5, Double.POSITIVE_INFINITY);
                assertTrue(exact <= brute + 1e-9, "segment distance must not exceed any sampled point's");
                assertEquals(brute, exact, 2e-3);
            }
        }
    }
}
