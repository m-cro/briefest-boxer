package dev.briefestboxer.mc262;

import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.SulfurCubeArchetype;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.cubemob.SulfurCube;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.briefestboxer.core.AimDestination;
import dev.briefestboxer.core.AimRoute;
import dev.briefestboxer.core.BriefestBoxerConfig;
import dev.briefestboxer.core.EntityHighlightSelector;
import dev.briefestboxer.core.EntityTargetGrace;
import dev.briefestboxer.core.ReachableSurface;
import dev.briefestboxer.core.Trajectory;

import java.util.ArrayList;
import java.util.List;

/**
 * The 26.2 client overlay shared by the Fabric and Forge builds: reachable
 * hitbox highlights, the Sulfur Cube trajectory preview and the aim solver.
 * Each loader only forwards its events to the public methods here.
 */
public final class ClientOverlay {
    private static int selectedEntityId = -1;
    private static final SulfurPredictionCache predictionCache = new SulfurPredictionCache();
    private static final SulfurPredictionCache[] alternateCaches = {
            new SulfurPredictionCache(), new SulfurPredictionCache()};
    private static final SulfurSyncedState syncedState = new SulfurSyncedState();
    private static final SulfurAimSolver aimSolver = new SulfurAimSolver();
    private static final long TRAJECTORY_MISS_GRACE_NANOS = 100_000_000L;
    private static final EntityTargetGrace<SulfurCube> trajectoryTargetGrace = new EntityTargetGrace<>();
    /** How far this frame's preview path gets along the route; null without a targeted cube. */
    private static AimRoute.Progress previewProgress;
    private static Trajectory previewPath;
    private static AimRoute previewRoute;
    private static AimRoute.Progress cachedPreviewProgress;
    private static int reportedSolves;

    private ClientOverlay() {}

    /** Start of a client tick. Packets are handled between ticks; sample synced cube state here. */
    public static void beforeClientTick(Minecraft client) {
        if (client.level == null) syncedState.clear();
        else syncedState.beforeTick(client.level);
    }

    /** End of a client tick. */
    public static void afterClientTick(Minecraft client) {
        if (client.player == null || client.level == null) reset();
        else syncedState.afterTick(client.level);
    }

    /** Start of an integrated (singleplayer) server tick, on the server thread. */
    public static void beforeIntegratedServerTick(net.minecraft.server.MinecraftServer server) {
        SulfurSyncedState.markIntegratedTickStart(server);
    }

    /** End of an integrated (singleplayer) server tick, on the server thread. */
    public static void afterIntegratedServerTick(net.minecraft.server.MinecraftServer server) {
        SulfurSyncedState.captureIntegrated(server);
    }

    /** Forgets every cube, target and cached forecast, e.g. on disconnect. */
    public static void reset() {
        clearFrameState();
        syncedState.clear();
    }

    private static void clearFrameState() {
        selectedEntityId = -1;
        trajectoryTargetGrace.clear();
        predictionCache.clear();
        clearAlternates();
        aimSolver.clear();
        previewProgress = null;
        previewPath = null;
        previewRoute = null;
        cachedPreviewProgress = null;
    }

    /** Queues this frame's overlay. Call once per frame, before gizmos are finalised. */
    public static void render(Minecraft client) {
        if (client.player == null || client.level == null) {
            clearFrameState();
            return;
        }

        // Bind the render collector explicitly. The ambient collector belongs
        // to tick/extraction work, so commands queued there can miss this frame.
        try (Gizmos.TemporaryCollection ignored = client.levelRenderer.collectPerFrameRenderThreadGizmos()) {
            renderEntityHighlights(client);
            previewProgress = null;
            renderSulfurPrediction(client);
            AimRoute route = AimDestination.route();
            if (!route.isEmpty()) SulfurAimSolver.renderRoute(route, previewProgress);
        }
    }

    private static void renderEntityHighlights(Minecraft client) {
        if (BriefestBoxerConfig.hitboxAlpha() == 0
                || (!BriefestBoxerConfig.showAimPoints && !BriefestBoxerConfig.showEntities)) {
            selectedEntityId = -1;
            return;
        }
        Entity viewer = client.player;
        Vec3 camera = client.gameRenderer.mainCamera().position();
        dev.briefestboxer.core.Vec3 coreCamera = vector(camera);
        double reach = Math.max(0.0, client.player.getAttributeValue(Attributes.ENTITY_INTERACTION_RANGE));
        double radius = Math.min(BriefestBoxerConfig.aimRange(), reach);
        if (radius <= 0.0) { selectedEntityId = -1; return; }
        double radiusSquared = radius * radius;
        List<TargetDistance> candidates = new ArrayList<>();
        for (Entity entity : client.level.entitiesForRendering()) {
            // Dropped items (and other non-living entities) are not attack targets.
            if (!(entity instanceof net.minecraft.world.entity.LivingEntity)
                    || entity == viewer || !entity.isAlive() || entity.isSpectator() || entity.isInvisible()) continue;
            if (!EntityHighlightFilters.enabled(entity.getType())) continue;
            AABB box = hittableBounds(entity, renderPartialTick(client, entity));
            // Off-screen targets must not consume the finite highlight slots.
            // Use a conservative margin to avoid popping at the screen edge.
            if (!client.gameRenderer.mainCamera().getCullFrustum().isVisible(box.inflate(0.05))) continue;
            double distance = EntityHighlightSelector.distanceSquared(coreCamera, bounds(box));
            if (distance <= radiusSquared) candidates.add(new TargetDistance(entity, box, distance));
        }
        candidates.sort(java.util.Comparator.comparingDouble(candidate -> candidate.distanceSquared
                - (candidate.entity.getId() == selectedEntityId ? 0.12 * 0.12 : 0.0)));
        int shown = 0;
        int firstId = -1;
        for (TargetDistance candidate : candidates) {

            int color = candidate.entity instanceof net.minecraft.world.entity.player.Player
                    ? BriefestBoxerConfig.selectedColor() : BriefestBoxerConfig.otherColor();
            if (!drawReachableSurface(client, viewer, camera, bounds(candidate.bounds), reach, color)) continue;
            if (shown == 0) firstId = candidate.entity.getId();
            if (++shown >= BriefestBoxerConfig.highlightLimit()) break;
        }
        selectedEntityId = firstId;
    }

    private static float renderPartialTick(Minecraft client, Entity entity) {
        return client.getDeltaTracker().getGameTimeDeltaPartialTick(!client.level.tickRateManager().isEntityFrozen(entity));
    }

    /** Draws only the AABB surface that lies within interaction reach. */
    private static boolean drawReachableSurface(Minecraft client, Entity viewer, Vec3 camera,
            EntityHighlightSelector.Bounds box, double reach, int rgb) {
        List<ReachableSurface.Triangle> mesh = ReachableSurface.mesh(box, vector(camera), reach);
        if (mesh.isEmpty()) return false;
        List<EntityHighlightSelector.Bounds> blockers = new ArrayList<>();
        var context = net.minecraft.world.phys.shapes.CollisionContext.of(viewer);
        // Collect actual targeting shapes once; subtract their projected shadows
        // from each face instead of inferring holes from sparse ray samples.
        for (int x = (int) Math.floor(Math.min(camera.x, box.minX)) - 1;
                x <= Math.floor(Math.max(camera.x, box.maxX)) + 1; x++) {
            for (int y = (int) Math.floor(Math.min(camera.y, box.minY)) - 1;
                    y <= Math.floor(Math.max(camera.y, box.maxY)) + 1; y++) {
                for (int z = (int) Math.floor(Math.min(camera.z, box.minZ)) - 1;
                        z <= Math.floor(Math.max(camera.z, box.maxZ)) + 1; z++) {
                    var pos = new net.minecraft.core.BlockPos(x, y, z);
                    var state = client.level.getBlockState(pos);
                    if (state.isAir() || state.is(BlockTags.LEAVES)) continue;
                    for (AABB part : state.getShape(client.level, pos, context).toAabbs()) {
                        blockers.add(bounds(part.move(pos)));
                    }
                }
            }
        }
        List<dev.briefestboxer.core.Vec3[]> visibleQuads =
                dev.briefestboxer.core.SurfaceOcclusion.quads(mesh, vector(camera), blockers,
                        BriefestBoxerConfig.showPartiallyObscuredHitboxes,
                        BriefestBoxerConfig.showPartiallyObscuredHitboxes
                                ? ReachableSurface.mesh(box, vector(camera), Double.POSITIVE_INFINITY) : mesh);
        if (visibleQuads.isEmpty()) return false;
        final int alpha = BriefestBoxerConfig.hitboxAlpha() << 24;
        final int color = alpha | (rgb & 0xFFFFFF);
        final List<dev.briefestboxer.core.HighlightGradient.ColoredQuad> gradient =
                BriefestBoxerConfig.multicolorHighlights
                        ? dev.briefestboxer.core.HighlightGradient.quads(visibleQuads, vector(camera)) : null;
        // Submit the reachable face geometry once for this frame. Partial cover
        // can be revealed, but fully hidden targets have already been rejected.
        Gizmos.addGizmo((primitives, progress) -> {
            if (gradient != null) {
                for (dev.briefestboxer.core.HighlightGradient.ColoredQuad patch : gradient) {
                    var q = patch.points;
                    primitives.addQuad(gameVec(q[0]), gameVec(q[1]), gameVec(q[2]), gameVec(q[3]), alpha | patch.rgb);
                }
                return;
            }
            for (dev.briefestboxer.core.Vec3[] quad : visibleQuads) {
                primitives.addQuad(gameVec(quad[0]), gameVec(quad[1]), gameVec(quad[2]), gameVec(quad[3]), color);
            }
        }).setAlwaysOnTop();
        return true;
    }

    private static Vec3 gameVec(dev.briefestboxer.core.Vec3 p) { return new Vec3(p.x, p.y, p.z); }

    static boolean isPointVisible(Minecraft client, Entity viewer, Vec3 camera, Vec3 point) {
        double pointDistance = camera.distanceToSqr(point);
        if (pointDistance < 1.0E-8) return true;
        return !hasOpaqueBlockBetween(client, viewer, camera, point, pointDistance);
    }

    static AABB interpolatedBounds(Entity entity, float partialTick) {
        // EntityRenderer interpolates xOld/yOld/zOld. getPosition() instead
        // interpolates xo/yo/zo, which can differ after network movement.
        double backstep = 1.0 - partialTick;
        return entity.getBoundingBox().move((entity.xOld - entity.getX()) * backstep,
                (entity.yOld - entity.getY()) * backstep, (entity.zOld - entity.getZ()) * backstep);
    }

    /** Includes the targeting-margin overspill Minecraft uses when ray picking entities. */
    private static AABB hittableBounds(Entity entity, float partialTick) {
        AABB bounds = interpolatedBounds(entity, partialTick);
        float pickRadius = entity.getPickRadius();
        return pickRadius > 0.0F ? bounds.inflate(pickRadius) : bounds;
    }

    private static EntityHighlightSelector.Bounds bounds(AABB box) {
        return new EntityHighlightSelector.Bounds(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    /** Leaves can have collider shapes even though their sparse foliage should not hide a target. */
    private static boolean hasOpaqueBlockBetween(Minecraft client, Entity viewer, Vec3 camera,
            Vec3 point, double pointDistance) {
        Vec3 ray = point.subtract(camera);
        double rayLength = ray.length();
        if (rayLength < 1.0E-4) return false;
        Vec3 direction = ray.scale(1.0 / rayLength);
        Vec3 start = camera;
        // Skip leaf blocks one at a time, but keep ordinary solid blocks as occluders.
        // This avoids treating the first leaf in a dense shrub canopy as a wall.
        for (int skippedLeaves = 0; skippedLeaves < 64; skippedLeaves++) {
            HitResult obstruction = client.level.clip(new ClipContext(start, point,
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, viewer));
            if (obstruction.getType() != HitResult.Type.BLOCK
                    || camera.distanceToSqr(obstruction.getLocation()) >= pointDistance - 0.01) return false;
            if (!client.level.getBlockState(((net.minecraft.world.phys.BlockHitResult) obstruction).getBlockPos())
                    .is(BlockTags.LEAVES)) return true;
            var leafPos = ((net.minecraft.world.phys.BlockHitResult) obstruction).getBlockPos();
            double passed = nextBlockExitDistance(camera, direction, leafPos);
            if (passed >= rayLength) return false;
            start = camera.add(direction.scale(passed));
        }
        // A long run of foliage should not hide a hittable part. The configured
        // scan range caps this loop's ray length, and non-leaf solids still stop it.
        return false;
    }

    private static double nextBlockExitDistance(Vec3 origin, Vec3 direction,
            net.minecraft.core.BlockPos block) {
        double distance = Double.POSITIVE_INFINITY;
        if (direction.x > 1.0E-9) distance = Math.min(distance, (block.getX() + 1.0 - origin.x) / direction.x);
        else if (direction.x < -1.0E-9) distance = Math.min(distance, (block.getX() - origin.x) / direction.x);
        if (direction.y > 1.0E-9) distance = Math.min(distance, (block.getY() + 1.0 - origin.y) / direction.y);
        else if (direction.y < -1.0E-9) distance = Math.min(distance, (block.getY() - origin.y) / direction.y);
        if (direction.z > 1.0E-9) distance = Math.min(distance, (block.getZ() + 1.0 - origin.z) / direction.z);
        else if (direction.z < -1.0E-9) distance = Math.min(distance, (block.getZ() - origin.z) / direction.z);
        return Double.isFinite(distance) ? distance + 0.001 : 0.001;
    }

    private static void renderSulfurPrediction(Minecraft client) {
        if (!BriefestBoxerConfig.showSulfurTrajectory) {
            trajectoryTargetGrace.clear();
            predictionCache.clear();
            clearAlternates();
            return;
        }
        long now = System.nanoTime();
        SulfurCube cube = null;
        if (client.hitResult instanceof EntityHitResult entityHit
                && entityHit.getEntity() instanceof SulfurCube targetedCube
                && isAdultSulfurCube(targetedCube)) {
            cube = targetedCube;
            trajectoryTargetGrace.remember(cube, now);
        } else if (client.hitResult == null || client.hitResult.getType() == HitResult.Type.MISS) {
            cube = trajectoryTargetGrace.duringMiss(now, TRAJECTORY_MISS_GRACE_NANOS);
            if (cube != null && (!cube.isAlive() || cube.isBaby() || cube.level() != client.level)) {
                trajectoryTargetGrace.clear();
                cube = null;
            }
        } else {
            trajectoryTargetGrace.clear();
        }
        if (cube == null) {
            predictionCache.clear();
            clearAlternates();
            aimSolver.clear();
            return;
        }

        ItemStack bodyItem = cube.getItemBySlot(EquipmentSlot.BODY);
        ItemStack weapon = client.player.getWeaponItem();
        // Player.attack samples its cooldown at a fixed half tick in 26.2.
        float charge = client.player.getAttackStrengthScale(0.5F);
        AABB renderBounds = interpolatedBounds(cube, renderPartialTick(client, cube));
        Vec3 renderCenter = renderBounds.getCenter();
        // Start from the server's state at attack time, not the lagging,
        // interpolated client copy with its stale, client-decayed velocity.
        SulfurSyncedState.Start start = syncedState.start(cube);
        SulfurCube targetCube = cube;
        Trajectory path = predictionCache.get(client, cube, bodyItem, weapon, charge, start,
                () -> calculateSulfurTrajectory(client, targetCube, bodyItem, weapon, charge, start));
        // Draw the ribbon from the visible cube to the predicted hit-time path.
        Vec3 renderOffset = renderCenter.subtract(gameVec(path.getPositions().getFirst()));
        int pathColor = 0xFF000000 | BriefestBoxerConfig.trajectoryColor();
        renderTrajectoryRibbon(client, path, renderOffset, BriefestBoxerConfig.trajectoryColor());
        dev.briefestboxer.core.Vec3 endPosition = path.getPositions().get(path.getPositions().size() - 1);
        Vec3 end = new Vec3(endPosition.x, endPosition.y, endPosition.z);
        AABB predictedBounds = cube.getBoundingBox().move(end.subtract(cube.getBoundingBox().getCenter()));
        int translucent = (0x44 << 24) | BriefestBoxerConfig.trajectoryColor();
        Gizmos.cuboid(predictedBounds, GizmoStyle.strokeAndFill(pathColor, 2.0F, translucent))
                .setAlwaysOnTop();
        Gizmos.point(end, pathColor, 12.0F).setAlwaysOnTop();
        // With a route set, mark the spots on the cube that send it along it.
        AimRoute route = AimDestination.route();
        if (route.isEmpty()) {
            aimSolver.clear();
        } else {
            // The cached path is reused across frames; so is its route check.
            if (path != previewPath || !route.equals(previewRoute)) {
                previewPath = path;
                previewRoute = route;
                cachedPreviewProgress = route.evaluate(path.getPositions(),
                        cube.getBbWidth() * 0.5, cube.getBbHeight() * 0.5);
            }
            previewProgress = cachedPreviewProgress;
            aimSolver.update(client, cube, bodyItem, weapon, charge, start, route,
                    aimSolver.frameBudgetNanos());
            AABB physicsAim = SulfurAimSolver.aimBounds(cube);
            aimSolver.render(physicsAim.move(renderBounds.getCenter().subtract(cube.getBoundingBox().getCenter())));
            reportFailedSolve(client, route);
        }
        // When the click could land on the neighbouring server tick too, show
        // that outcome faintly so the real path is always on screen.
        var alternates = syncedState.alternates();
        for (int i = 0; i < alternateCaches.length; i++) {
            if (i >= alternates.size()) {
                alternateCaches[i].clear();
                continue;
            }
            SulfurSyncedState.Start alternate = alternates.get(i);
            Trajectory other = alternateCaches[i].get(client, cube, bodyItem, weapon, charge, alternate,
                    () -> calculateSulfurTrajectory(client, targetCube, bodyItem, weapon, charge, alternate));
            if (SulfurSyncedState.samePath(path, other)) continue;
            renderTrajectoryRibbon(client, other, renderCenter.subtract(gameVec(other.getPositions().getFirst())),
                    BriefestBoxerConfig.trajectoryColor(), 0x40);
            dev.briefestboxer.core.Vec3 otherEnd = other.getPositions().getLast();
            Gizmos.point(new Vec3(otherEnd.x, otherEnd.y, otherEnd.z), (0x60 << 24) | BriefestBoxerConfig.trajectoryColor(), 8.0F)
                    .setAlwaysOnTop();
        }
    }

    /**
     * Once per finished search that found no spot, says why in the action bar:
     * which stage the best spot misses and by how much.
     */
    private static void reportFailedSolve(Minecraft client, AimRoute route) {
        if (!aimSolver.complete() || aimSolver.completedSolves() == reportedSolves) return;
        reportedSolves = aimSolver.completedSolves();
        if (aimSolver.landingCells() > 0) return;
        SulfurAimSolver.Cell best = aimSolver.best();
        String message;
        if (best == null) {
            message = "No spot on this Sulfur Cube is in reach and in view.";
        } else {
            int stage = Math.min(best.progress.reached, route.stages() - 1);
            String goal = route.isDestinationStage(stage) ? "lands it in the destination"
                    : "sends it through waypoint " + (stage + 1);
            message = String.format(java.util.Locale.ROOT,
                    "No spot on this Sulfur Cube %s (closest miss: %.1f blocks).", goal, best.progress.miss);
        }
        client.player.sendOverlayMessage(Component.literal(message));
    }

    static boolean isAdultSulfurCube(SulfurCube cube) {
        return cube != null && !cube.isBaby() && cube.getSize() == 2;
    }

    /** Use the game's screen-width line primitive so the path remains visible. */
    private static void renderTrajectoryRibbon(Minecraft client, Trajectory path, Vec3 renderOffset, int rgb) {
        renderTrajectoryRibbon(client, path, renderOffset, rgb, 0x99);
    }

    private static void renderTrajectoryRibbon(Minecraft client, Trajectory path, Vec3 renderOffset, int rgb, int alpha) {
        int color = (alpha << 24) | (rgb & 0xFFFFFF);
        Gizmos.addGizmo((primitives, progress) -> {
            var positions = path.getPositions();
            // Smooth the starting point with the visible cube, while keeping
            // future collision/landing coordinates anchored to the world.
            Vec3 from = gameVec(positions.getFirst()).add(renderOffset);
            for (int i = 1; i <= path.getLastMovingSampleIndex(); i++) {
                Vec3 to = gameVec(positions.get(i));
                if (from.distanceToSqr(to) > 1.0E-12) primitives.addLine(from, to, color, 2.0F);
                from = to;
            }
        }).setAlwaysOnTop();
    }

    /** Forecasts a hit on the cube's current client state, with no sync catch-up. */
    static Trajectory calculateSulfurTrajectory(Minecraft client, SulfurCube cube,
            ItemStack bodyItem, ItemStack weapon, float charge, AABB physicsBounds) {
        return calculateSulfurTrajectory(client, cube, bodyItem, weapon, charge,
                SulfurSyncedState.Start.current(cube, physicsBounds));
    }

    static SulfurSyncedState.Start syncedStart(SulfurCube cube) {
        return syncedState.start(cube);
    }

    /** Alternate starts from the last {@link #syncedStart} call, nearest first. */
    static java.util.List<SulfurSyncedState.Start> syncedAlternates() {
        return syncedState.alternates();
    }

    private static void clearAlternates() {
        for (SulfurPredictionCache cache : alternateCaches) cache.clear();
    }

    static Trajectory calculateSulfurTrajectory(Minecraft client, SulfurCube cube,
            ItemStack bodyItem, ItemStack weapon, float charge, SulfurSyncedState.Start start) {
        return calculateSulfurTrajectory(client, cube, bodyItem, weapon, charge, start,
                BriefestBoxerConfig.trajectorySteps);
    }

    static Trajectory calculateSulfurTrajectory(Minecraft client, SulfurCube cube,
            ItemStack bodyItem, ItemStack weapon, float charge, SulfurSyncedState.Start start, int steps) {
        return calculateSulfurTrajectory(client, cube, bodyItem, weapon, charge, start, steps, false);
    }

    static Trajectory calculateSulfurTrajectory(Minecraft client, SulfurCube cube,
            ItemStack bodyItem, ItemStack weapon, float charge, SulfurSyncedState.Start start, int steps,
            boolean stopWhenSettled) {
        float unscaledDamage = (float) effectiveAttribute(client.player, weapon, net.minecraft.world.entity.EquipmentSlot.MAINHAND, Attributes.ATTACK_DAMAGE);
        var damageSource = weapon.getDamageSource(client.player);
        float enchantmentDamage = (ClientEnchantmentValues.apply(weapon, cube, damageSource,
                net.minecraft.world.item.enchantment.EnchantmentEffectComponents.DAMAGE, unscaledDamage)
                - unscaledDamage) * charge;
        float baseDamage = unscaledDamage * (0.2F + charge * charge * 0.8F);
        boolean fullStrength = charge > 0.9F;
        double weaponBonus = weapon.getItem().getAttackDamageBonus(cube, baseDamage, damageSource);
        double damage = Math.max(0.0, baseDamage + weaponBonus);
        boolean critical = fullStrength && client.player.fallDistance > 0.0 && !client.player.onGround()
                && !client.player.onClimbable() && !client.player.isInWater()
                && !client.player.isMobilityRestricted() && !client.player.isPassenger() && !client.player.isSprinting();
        if (weapon.is(net.minecraft.world.item.Items.MACE)
                && net.minecraft.world.item.MaceItem.canSmashAttack(client.player)) {
            // MaceItem only adds Density on ServerLevel; reproduce the synced
            // fall-distance effect here for the client forecast.
            weaponBonus += ClientEnchantmentValues.apply(weapon, cube, damageSource,
                    net.minecraft.world.item.enchantment.EnchantmentEffectComponents.SMASH_DAMAGE_PER_FALLEN_BLOCK,
                    0.0F) * client.player.fallDistance;
            damage = Math.max(0.0, baseDamage + weaponBonus);
        }
        if (critical) damage *= 1.5;
        damage = Math.max(0.0, damage + enchantmentDamage);
        // Apply the synced enchantment value effects in the same order as
        // LivingEntity.getKnockback, then add Player.attack's sprint bonus.
        double extraKnockback = ClientEnchantmentValues.apply(weapon, cube, damageSource,
                net.minecraft.world.item.enchantment.EnchantmentEffectComponents.KNOCKBACK,
                (float) effectiveAttribute(client.player, weapon, net.minecraft.world.entity.EquipmentSlot.MAINHAND, Attributes.ATTACK_KNOCKBACK))
                * 0.5 + (client.player.isSprinting() && fullStrength ? 0.5 : 0.0);
        return SulfurMovementForecast.calculate(cube, bodyItem, start, client.player,
                damageSource, (float) damage, extraKnockback, steps, stopWhenSettled);
    }

    /**
     * Uses the equipped weapon's attribute modifiers even if the server has not yet
     * sent its equipment attribute packet to the client. Existing modifiers are
     * detected by ID so normal synced attributes are never counted twice.
     */
    private static double effectiveAttribute(net.minecraft.world.entity.LivingEntity player, ItemStack weapon,
            net.minecraft.world.entity.EquipmentSlot slot,
            net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute) {
        var current = player.getAttribute(attribute);
        var effective = new net.minecraft.world.entity.ai.attributes.AttributeInstance(attribute, ignored -> {});
        effective.setBaseValue(current.getBaseValue());
        for (var modifier : current.getModifiers()) effective.addTransientModifier(modifier);
        if (slot == net.minecraft.world.entity.EquipmentSlot.MAINHAND) {
            effective.removeModifier(net.minecraft.world.item.Item.BASE_ATTACK_DAMAGE_ID);
            effective.removeModifier(net.minecraft.world.item.Item.BASE_ATTACK_SPEED_ID);
        }
        var itemModifiers = weapon.getOrDefault(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS,
                net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY);
        itemModifiers.forEach(slot, (modifiedAttribute, modifier) -> {
            if (modifiedAttribute.equals(attribute)) {
                effective.addOrUpdateTransientModifier(modifier);
            }
        });
        return effective.getValue();
    }

    private record TargetDistance(Entity entity, AABB bounds, double distanceSquared) {}

    private static dev.briefestboxer.core.Vec3 vector(Vec3 point) {
        return new dev.briefestboxer.core.Vec3(point.x, point.y, point.z);
    }

    private static double clamp(double value, double minimum, double maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

}
