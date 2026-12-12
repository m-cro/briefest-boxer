package dev.briefestboxer.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Where a hit Sulfur Cube should go: an ordered list of waypoints its hitbox must
 * touch on the way, and optionally a destination where it must come to rest.
 * Immutable; edits return a new route.
 */
public final class AimRoute {
    public static final int MAX_WAYPOINTS = 8;
    /** Closer than this counts as touching, to absorb floating-point error. */
    static final double TOUCH_EPSILON = 1.0E-6;
    public static final AimRoute EMPTY = new AimRoute(Collections.<AimDestination.Target>emptyList(), null);

    private final List<AimDestination.Target> waypoints;
    private final AimDestination.Target destination;

    private AimRoute(List<AimDestination.Target> waypoints, AimDestination.Target destination) {
        this.waypoints = waypoints;
        this.destination = destination;
    }

    /** Waypoints in the order the cube must touch them. */
    public List<AimDestination.Target> waypoints() {
        return waypoints;
    }

    /** Where the cube must come to rest, or null if it may stop anywhere. */
    public AimDestination.Target destination() {
        return destination;
    }

    public boolean isEmpty() {
        return waypoints.isEmpty() && destination == null;
    }

    /** Waypoints plus the destination, if any. */
    public int stages() {
        return waypoints.size() + (destination != null ? 1 : 0);
    }

    /** The waypoint or destination at a stage index; waypoints come first. */
    public AimDestination.Target stage(int index) {
        if (index >= 0 && index < waypoints.size()) return waypoints.get(index);
        if (index == waypoints.size() && destination != null) return destination;
        throw new IndexOutOfBoundsException("stage " + index + " of " + stages());
    }

    /** Whether a stage index is the destination rather than a waypoint. */
    public boolean isDestinationStage(int index) {
        return destination != null && index == waypoints.size();
    }

    public AimRoute withDestination(AimDestination.Target target) {
        return new AimRoute(waypoints, target);
    }

    /**
     * Inserts a waypoint so that it becomes waypoint {@code index} (0-based);
     * {@code index == waypoints().size()} appends it.
     */
    public AimRoute withWaypoint(int index, AimDestination.Target waypoint) {
        if (waypoint == null) throw new IllegalArgumentException("waypoint is required");
        if (waypoints.size() >= MAX_WAYPOINTS) {
            throw new IllegalArgumentException("a route holds at most " + MAX_WAYPOINTS + " waypoints");
        }
        if (index < 0 || index > waypoints.size()) {
            throw new IllegalArgumentException("waypoint position must be between 1 and " + (waypoints.size() + 1));
        }
        List<AimDestination.Target> next = new ArrayList<AimDestination.Target>(waypoints);
        next.add(index, waypoint);
        return new AimRoute(Collections.unmodifiableList(next), destination);
    }

    public AimRoute withWaypoint(AimDestination.Target waypoint) {
        return withWaypoint(waypoints.size(), waypoint);
    }

    /** Removes waypoint {@code index} (0-based). */
    public AimRoute withoutWaypoint(int index) {
        if (index < 0 || index >= waypoints.size()) {
            throw new IllegalArgumentException(waypoints.isEmpty() ? "there are no waypoints"
                    : "waypoint number must be between 1 and " + waypoints.size());
        }
        List<AimDestination.Target> next = new ArrayList<AimDestination.Target>(waypoints);
        next.remove(index);
        return new AimRoute(Collections.unmodifiableList(next), destination);
    }

    public AimRoute withoutWaypoints() {
        return new AimRoute(Collections.<AimDestination.Target>emptyList(), destination);
    }

    /**
     * Follows a forecast path and reports how far along the route it gets.
     *
     * @param centres the cube's centre at each tick, ending where it comes to rest
     * @param halfWidth half the cube's hitbox width
     * @param halfHeight half the cube's hitbox height
     */
    public Progress evaluate(List<Vec3> centres, double halfWidth, double halfHeight) {
        if (centres == null || centres.isEmpty()) throw new IllegalArgumentException("path is required");
        int last = centres.size() - 1;
        // A path that never moves still has one (zero-length) segment to test.
        int segments = Math.max(1, last);
        // Where the search for the next waypoint resumes: a tick, and the point
        // within that tick where the previous waypoint was first touched.
        int from = 0;
        Vec3 resume = centres.get(0);
        for (int i = 0; i < waypoints.size(); i++) {
            AimDestination.Target waypoint = waypoints.get(i);
            double closest = Double.POSITIVE_INFINITY;
            int touched = -1;
            for (int k = from; k < segments; k++) {
                Vec3 a = k == from ? resume : centres.get(k);
                Vec3 b = centres.get(Math.min(k + 1, last));
                double distance = waypoint.touchDistance(a, b, halfWidth, halfHeight, closest);
                if (distance <= TOUCH_EPSILON) {
                    double t = Math.max(0.0, waypoint.firstTouch(a, b, halfWidth, halfHeight));
                    resume = new Vec3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
                    touched = k;
                    break;
                }
                closest = Math.min(closest, distance);
            }
            if (touched < 0) return new Progress(i, stages(), closest);
            // The next waypoint may be touched later in this same tick, but not earlier.
            from = touched;
        }
        if (destination != null) {
            Vec3 end = centres.get(last);
            double distance = destination.distance(end.x, end.y - halfHeight, end.z);
            if (distance > 0.0) return new Progress(waypoints.size(), stages(), distance);
        }
        return new Progress(stages(), stages(), 0.0);
    }

    @Override public boolean equals(Object other) {
        if (!(other instanceof AimRoute)) return false;
        AimRoute route = (AimRoute) other;
        return waypoints.equals(route.waypoints)
                && (destination == null ? route.destination == null : destination.equals(route.destination));
    }

    @Override public int hashCode() {
        return 31 * waypoints.hashCode() + (destination == null ? 0 : destination.hashCode());
    }

    /** How far along a route a path gets. */
    public static final class Progress {
        /** Stages completed in order: waypoints touched, then the destination reached. */
        public final int reached;
        public final int stages;
        /** For an incomplete route: how far the path stays from the first stage it misses. */
        public final double miss;

        Progress(int reached, int stages, double miss) {
            this.reached = reached;
            this.stages = stages;
            this.miss = miss;
        }

        public boolean complete() {
            return reached >= stages;
        }

        /** More stages reached wins; on a tie, the nearer miss. */
        public boolean betterThan(Progress other) {
            if (other == null) return true;
            if (reached != other.reached) return reached > other.reached;
            return miss < other.miss;
        }
    }
}
