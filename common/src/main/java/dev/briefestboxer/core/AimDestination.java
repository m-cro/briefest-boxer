package dev.briefestboxer.core;

/**
 * Where the player wants a Sulfur Cube to go: waypoints it must touch on the way
 * and a destination where it comes to rest (see {@link AimRoute}), each a point
 * with a tolerance radius or a box. Set from a client command; the overlay then
 * marks the spots on the cube that send it along the route. Session-only: it is
 * not saved with the configuration.
 */
public final class AimDestination {
    /** Default tolerance around a destination point, in blocks. */
    public static final double DEFAULT_RADIUS = 1.5;
    public static final double MIN_RADIUS = 0.25;
    public static final double MAX_RADIUS = 32.0;
    /** Largest box edge accepted, in blocks. */
    public static final double MAX_AREA_SIZE = 256.0;

    /**
     * A destination for the cube's bottom centre at rest: a sphere (point plus
     * radius) or an axis-aligned box. {@code x, y, z} is the centre of either.
     */
    public static final class Target {
        public final double x, y, z, radius;
        public final double minX, minY, minZ, maxX, maxY, maxZ;
        public final boolean box;

        private Target(double x, double y, double z, double radius,
                       double minX, double minY, double minZ, double maxX, double maxY, double maxZ, boolean box) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.radius = radius;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.box = box;
        }

        /** A point destination with a tolerance radius (clamped to the allowed range). */
        public Target(double x, double y, double z, double radius) {
            this(requireFinite(x), requireFinite(y), requireFinite(z), clampRadius(radius),
                    x - clampRadius(radius), y - clampRadius(radius), z - clampRadius(radius),
                    x + clampRadius(radius), y + clampRadius(radius), z + clampRadius(radius), false);
        }

        /** A box between two corners given in any order. */
        public static Target box(double x1, double y1, double z1, double x2, double y2, double z2) {
            double minX = Math.min(requireFinite(x1), requireFinite(x2));
            double minY = Math.min(requireFinite(y1), requireFinite(y2));
            double minZ = Math.min(requireFinite(z1), requireFinite(z2));
            double maxX = Math.max(x1, x2), maxY = Math.max(y1, y2), maxZ = Math.max(z1, z2);
            if (maxX - minX > MAX_AREA_SIZE || maxY - minY > MAX_AREA_SIZE || maxZ - minZ > MAX_AREA_SIZE) {
                throw new IllegalArgumentException("area is larger than " + (int) MAX_AREA_SIZE + " blocks");
            }
            return new Target((minX + maxX) * 0.5, (minY + maxY) * 0.5, (minZ + maxZ) * 0.5, 0.0,
                    minX, minY, minZ, maxX, maxY, maxZ, true);
        }

        /**
         * A box covering whole blocks between two block positions, inclusive (as
         * {@code /fill} does): a cube resting on the floor of any of those blocks counts.
         */
        public static Target blockArea(int x1, int y1, int z1, int x2, int y2, int z2) {
            return box(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                    Math.max(x1, x2) + 1, Math.max(y1, y2) + 1, Math.max(z1, z2) + 1);
        }

        /** Whether a resting cube whose bottom centre is at the given point counts as arrived. */
        public boolean contains(double px, double py, double pz) {
            return distance(px, py, pz) <= 0.0;
        }

        /** How far the point is from the destination; zero inside it. */
        public double distance(double px, double py, double pz) {
            if (!box) {
                double dx = px - x, dy = py - y, dz = pz - z;
                return Math.max(0.0, Math.sqrt(dx * dx + dy * dy + dz * dz) - radius);
            }
            double dx = Math.max(0.0, Math.max(minX - px, px - maxX));
            double dy = Math.max(0.0, Math.max(minY - py, py - maxY));
            double dz = Math.max(0.0, Math.max(minZ - pz, pz - maxZ));
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        /**
         * How close a box-shaped hitbox comes to this target while its centre moves
         * in a straight line from {@code a} to {@code b}; zero if it touches it.
         * The exact value is only computed when it is below {@code cutoff};
         * otherwise a lower bound that is at least {@code cutoff} is returned.
         */
        public double touchDistance(Vec3 a, Vec3 b, double halfWidth, double halfHeight, double cutoff) {
            Region region = new Region(this, halfWidth, halfHeight);
            // Cheap bound from the segment's own bounding box first: most of a
            // path's ticks are nowhere near a given target.
            double lower = region.boundsGap(a, b);
            if (lower >= cutoff) return lower;
            if (region.round == 0.0 && region.entry(a, b) >= 0.0) return 0.0;
            return Math.max(0.0, region.distance(a, b, region.nearest(a, b)));
        }

        /**
         * The fraction of the way from {@code a} to {@code b} at which the hitbox
         * first touches this target, or -1 if it does not touch it on the way.
         */
        public double firstTouch(Vec3 a, Vec3 b, double halfWidth, double halfHeight) {
            Region region = new Region(this, halfWidth, halfHeight);
            if (region.boundsGap(a, b) > AimRoute.TOUCH_EPSILON) return -1.0;
            if (region.round == 0.0) return region.entry(a, b);
            double nearest = region.nearest(a, b);
            if (region.distance(a, b, nearest) > AimRoute.TOUCH_EPSILON) return -1.0;
            // Distance only falls on the way to the nearest point, so the first
            // touching point is found by bisection before it.
            if (region.distance(a, b, 0.0) <= AimRoute.TOUCH_EPSILON) return 0.0;
            double low = 0.0, high = nearest;
            for (int i = 0; i < 60 && high - low > 1.0E-9; i++) {
                double middle = (low + high) * 0.5;
                if (region.distance(a, b, middle) <= AimRoute.TOUCH_EPSILON) high = middle;
                else low = middle;
            }
            return high;
        }

        /** The target grown by a hitbox's half extents: a box, rounded by a point target's radius. */
        private static final class Region {
            final double x0, y0, z0, x1, y1, z1, round;

            Region(Target target, double halfWidth, double halfHeight) {
                if (target.box) {
                    x0 = target.minX - halfWidth; y0 = target.minY - halfHeight; z0 = target.minZ - halfWidth;
                    x1 = target.maxX + halfWidth; y1 = target.maxY + halfHeight; z1 = target.maxZ + halfWidth;
                    round = 0.0;
                } else {
                    x0 = target.x - halfWidth; y0 = target.y - halfHeight; z0 = target.z - halfWidth;
                    x1 = target.x + halfWidth; y1 = target.y + halfHeight; z1 = target.z + halfWidth;
                    round = target.radius;
                }
            }

            /** A lower bound on {@link #distance} anywhere on the segment. */
            double boundsGap(Vec3 a, Vec3 b) {
                double gx = gap(Math.min(a.x, b.x), Math.max(a.x, b.x), x0, x1);
                double gy = gap(Math.min(a.y, b.y), Math.max(a.y, b.y), y0, y1);
                double gz = gap(Math.min(a.z, b.z), Math.max(a.z, b.z), z0, z1);
                return Math.sqrt(gx * gx + gy * gy + gz * gz) - round;
            }

            /** Distance outside the region at fraction {@code t} of the segment; at most zero inside. */
            double distance(Vec3 a, Vec3 b, double t) {
                double px = a.x + (b.x - a.x) * t, py = a.y + (b.y - a.y) * t, pz = a.z + (b.z - a.z) * t;
                double dx = gap(px, px, x0, x1), dy = gap(py, py, y0, y1), dz = gap(pz, pz, z0, z1);
                return Math.sqrt(dx * dx + dy * dy + dz * dz) - round;
            }

            /**
             * Where on the segment the region is nearest. Distance to a box is
             * convex along a line, so a ternary search finds its minimum.
             */
            double nearest(Vec3 a, Vec3 b) {
                double low = 0.0, high = 1.0;
                for (int i = 0; i < 60 && high - low > 1.0E-9; i++) {
                    double left = low + (high - low) / 3.0, right = high - (high - low) / 3.0;
                    if (distance(a, b, left) <= distance(a, b, right)) high = right;
                    else low = left;
                }
                double best = (low + high) * 0.5;
                if (distance(a, b, 0.0) <= distance(a, b, best)) best = 0.0;
                if (distance(a, b, 1.0) < distance(a, b, best)) best = 1.0;
                return best;
            }

            /** Slab test: the fraction at which the segment enters the box, or -1 if it misses. */
            double entry(Vec3 a, Vec3 b) {
                double[] range = {0.0, 1.0};
                boolean hits = slab(a.x, b.x - a.x, x0, x1, range) && slab(a.y, b.y - a.y, y0, y1, range)
                        && slab(a.z, b.z - a.z, z0, z1, range);
                return hits ? range[0] : -1.0;
            }

            private static boolean slab(double start, double delta, double low, double high, double[] range) {
                if (Math.abs(delta) < 1.0E-12) return start >= low && start <= high;
                double t0 = (low - start) / delta, t1 = (high - start) / delta;
                if (t0 > t1) { double swap = t0; t0 = t1; t1 = swap; }
                range[0] = Math.max(range[0], t0);
                range[1] = Math.min(range[1], t1);
                return range[0] <= range[1];
            }

            private static double gap(double low, double high, double regionLow, double regionHigh) {
                return Math.max(0.0, Math.max(regionLow - high, low - regionHigh));
            }
        }

        /** A rough size of the destination, for scaling search effort. */
        public double tolerance() {
            if (!box) return radius;
            return Math.max(MIN_RADIUS, 0.5 * Math.min(maxX - minX, maxZ - minZ));
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Target)) return false;
            Target t = (Target) other;
            return t.box == box && t.x == x && t.y == y && t.z == z && t.radius == radius
                    && t.minX == minX && t.minY == minY && t.minZ == minZ
                    && t.maxX == maxX && t.maxY == maxY && t.maxZ == maxZ;
        }

        @Override public int hashCode() {
            return java.util.Objects.hash(box, x, y, z, radius, minX, minY, minZ, maxX, maxY, maxZ);
        }
    }

    private static volatile AimRoute route = AimRoute.EMPTY;

    private AimDestination() {}

    /** The whole route: waypoints and the destination. Never null. */
    public static AimRoute route() {
        return route;
    }

    /** The destination, or null if none is set. */
    public static Target current() {
        return route.destination();
    }

    public static Target set(double x, double y, double z, double radius) {
        return set(new Target(x, y, z, radius));
    }

    /** Sets the destination, keeping any waypoints. */
    public static synchronized Target set(Target next) {
        if (next == null) throw new IllegalArgumentException("target is required");
        route = route.withDestination(next);
        return next;
    }

    /** Removes the destination, keeping any waypoints. */
    public static synchronized void clearDestination() {
        route = route.withDestination(null);
    }

    /**
     * Inserts a waypoint so it becomes waypoint {@code index} (0-based); an index
     * equal to the waypoint count appends it.
     *
     * @throws IllegalArgumentException if the index is out of range or the route is full
     */
    public static synchronized AimRoute insertWaypoint(int index, Target waypoint) {
        route = route.withWaypoint(index, waypoint);
        return route;
    }

    public static synchronized AimRoute addWaypoint(Target waypoint) {
        return insertWaypoint(route.waypoints().size(), waypoint);
    }

    /** @throws IllegalArgumentException if there is no such waypoint */
    public static synchronized AimRoute removeWaypoint(int index) {
        route = route.withoutWaypoint(index);
        return route;
    }

    public static synchronized void clearWaypoints() {
        route = route.withoutWaypoints();
    }

    /** Removes the destination and every waypoint. */
    public static synchronized void clear() {
        route = AimRoute.EMPTY;
    }

    public static double clampRadius(double radius) {
        if (!Double.isFinite(radius)) return DEFAULT_RADIUS;
        return Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, radius));
    }

    private static double requireFinite(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("destination must be finite");
        return value;
    }
}
