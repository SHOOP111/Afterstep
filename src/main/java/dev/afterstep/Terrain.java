package dev.afterstep;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

final class Terrain {
    private static final EnumSet<Material> HAZARDS = EnumSet.of(Material.LAVA, Material.FIRE,
            Material.SOUL_FIRE, Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.MAGMA_BLOCK,
            Material.CACTUS, Material.SWEET_BERRY_BUSH, Material.WITHER_ROSE, Material.POWDER_SNOW,
            Material.COBWEB, Material.POINTED_DRIPSTONE, Material.NETHER_PORTAL, Material.END_PORTAL,
            Material.END_GATEWAY, Material.BUBBLE_COLUMN, Material.TURTLE_EGG, Material.LILY_PAD);

    private Terrain() {}

    static Vector flat(Vector v) {
        v = v.clone().setY(0);
        return v.lengthSquared() < 0.000001 ? new Vector(0, 0, 1) : v.normalize();
    }

    static Vector toward(Location from, Location to) {
        return flat(to.toVector().subtract(from.toVector()));
    }

    static Vector facing(Location loc) {
        double yaw = Math.toRadians(loc.getYaw());
        return new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
    }

    // Positive angles turn to the observer's right in Minecraft coordinates.
    static Vector turn(Vector forward, double radians) {
        double c = Math.cos(radians), s = Math.sin(radians);
        return new Vector(c * forward.getX() - s * forward.getZ(), 0,
                s * forward.getX() + c * forward.getZ());
    }

    static double yaw(Vector forward) {
        return Math.atan2(-forward.getX(), forward.getZ());
    }

    static double wrap(double radians) {
        return Math.atan2(Math.sin(radians), Math.cos(radians));
    }

    static boolean loaded(Location at) {
        return at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4);
    }

    // Don't ask a ray trace to enter an unloaded chunk. Range is also bounded for sound events.
    static boolean clear(Location a, Location b) {
        World w = a.getWorld();
        if (w != b.getWorld()) return false;
        Vector ray = b.toVector().subtract(a.toVector());
        double length = ray.length();
        if (length > 72) return false;
        if (length < 0.05) return true;
        return loadedBetween(w, a, b) && w.rayTraceBlocks(a, ray.multiply(1 / length), length,
                FluidCollisionMode.NEVER, true) == null;
    }

    private static boolean loadedBetween(World w, Location a, Location b) {
        int ax = a.getBlockX() >> 4, az = a.getBlockZ() >> 4;
        int bx = b.getBlockX() >> 4, bz = b.getBlockZ() >> 4;
        for (int x = Math.min(ax, bx); x <= Math.max(ax, bx); x++) {
            for (int z = Math.min(az, bz); z <= Math.max(az, bz); z++) {
                if (!w.isChunkLoaded(x, z)) return false;
            }
        }
        return true;
    }

    static Block barrier(Location here, Location clue) {
        Location chest = here.clone().add(0, 1.3, 0);
        Vector reach = toward(here, clue).multiply(1.65);
        World world = here.getWorld();
        if (!loadedBetween(world, chest, chest.clone().add(reach))) return null;
        var first = world.rayTraceBlocks(chest, reach.normalize(), 1.65, FluidCollisionMode.NEVER, true);
        return first == null ? null : first.getHitBlock();
    }

    static double gaze(Location eye, Location point) {
        Vector ray = point.toVector().subtract(eye.toVector());
        return ray.lengthSquared() < 0.001 ? 1 : eye.getDirection().dot(ray.normalize());
    }

    private static boolean open(Block b) {
        if (b.isEmpty()) return true;
        return b.isPassable() && !b.isLiquid() && !HAZARDS.contains(b.getType())
                && !(b.getBlockData() instanceof Waterlogged wet && wet.isWaterlogged());
    }

    /** Return the surface carrying a footstep, including partial blocks and ledge edges. */
    static Block footing(Location feet) {
        final double width = 0.295;
        double x = feet.getX(), z = feet.getZ();
        World world = feet.getWorld();
        int y = (int) Math.floor(feet.getY() - 0.001);
        if (y < world.getMinHeight() || y >= world.getMaxHeight()) return null;
        for (int bx = (int) Math.floor(x - width); bx <= (int) Math.floor(x + width); bx++) {
            for (int bz = (int) Math.floor(z - width); bz <= (int) Math.floor(z + width); bz++) {
                if (!world.isChunkLoaded(bx >> 4, bz >> 4)) continue;
                for (int by = y; by >= Math.max(world.getMinHeight(), y - 1); by--) {
                    Block support = world.getBlockAt(bx, by, bz);
                    if (support.isEmpty() || support.isLiquid()) continue;
                    for (BoundingBox box : support.getCollisionShape().getBoundingBoxes()) {
                        if (Math.abs(by + box.getMaxY() - feet.getY()) > 0.025) continue;
                        if (box.getMinX() + bx < x + width && box.getMaxX() + bx > x - width
                                && box.getMinZ() + bz < z + width && box.getMaxZ() + bz > z - width) return support;
                    }
                }
            }
        }
        return null;
    }

    // Paper exposes collision boxes in block-local space. A fence's outline, for example,
    // is shorter than its collision height. Only surfaces under a centered body count.
    private static double supportHeight(Block support) {
        if (support.isEmpty() || support.isLiquid() || HAZARDS.contains(support.getType())) return -1;
        double top = 0;
        boolean centered = false;
        for (BoundingBox b : support.getCollisionShape().getBoundingBoxes()) {
            if (b.getMaxX() <= 0.19 || b.getMinX() >= 0.81 || b.getMaxZ() <= 0.19 || b.getMinZ() >= 0.81) continue;
            if (b.getMaxY() > top) {
                top = b.getMaxY();
                centered = false;
            }
            if (b.getMaxY() == top && b.getMinX() <= 0.5 && b.getMaxX() >= 0.5
                    && b.getMinZ() <= 0.5 && b.getMaxZ() >= 0.5) centered = true;
        }
        if (!centered || top > 1 || top <= 0) return -1;
        if (top < 1 && support.getBlockData() instanceof Waterlogged wet && wet.isWaterlogged()) return -1;
        return top;
    }

    static boolean stepClear(Location a, Location b) {
        double rise = Math.abs(a.getY() - b.getY());
        if (rise > 1.01) return false;
        if (rise < 0.01) return true;
        Location low = a.getY() < b.getY() ? a : b;
        return open(low.clone().add(0, rise + 1.94, 0).getBlock());
    }

    /** Find a dry, two-block-tall standing column near the requested height. */
    static Location floor(Location near, int up, int down) {
        if (!loaded(near)) return null;
        World w = near.getWorld();
        int x = near.getBlockX(), z = near.getBlockZ();
        for (int i = 0; i <= 2 * Math.max(up + 1, down); i++) {
            int dy = (i % 2 == 0) ? -i / 2 : (i + 1) / 2;
            int y = near.getBlockY() + dy;
            if (dy > up + 1 || dy < -down || y <= w.getMinHeight() || y + 1 >= w.getMaxHeight()) continue;
            Block support = w.getBlockAt(x, y - 1, z);
            if (support.isEmpty()) continue;
            if (!open(w.getBlockAt(x, y, z)) || !open(w.getBlockAt(x, y + 1, z))) continue;
            double h = supportHeight(support);
            if (h <= 0) continue;
            double top = y - 1 + h;
            if (top > near.getY() + up + 0.13 || top < near.getY() - down - 0.13) continue;
            Location spot = new Location(w, x + 0.5, top, z + 0.5);
            if (w.getWorldBorder().isInside(spot)) return spot;
        }
        return null;
    }

    private record Site(Location at, int steps, double priority) {}
    private static final int[][] NEIGHBORS = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    static Location spawnSite(Player prey) {
        var random = ThreadLocalRandom.current();
        Location origin = prey.getLocation();
        Location eye = prey.getEyeLocation();
        Vector forward = facing(origin);
        List<Location> witnesses = prey.getWorld().getNearbyPlayers(origin, 50).stream().filter(p -> p != prey)
                .map(Player::getLocation).filter(p -> p.distanceSquared(origin) < 2500).toList();
        // Explore outwards from the player. An isolated cave can have perfect cover and still
        // be useless. Only consider sites connected by a chain of plausible ground steps.
        Location root = floor(origin, 1, 4);
        if (root == null) return null;
        Vector behind = turn(forward, Math.PI + random.nextDouble(-1.03, 1.03));
        Location desired = origin.clone().add(behind.multiply(random.nextDouble(18, 25)));
        var queue = new PriorityQueue<Site>(Comparator.comparingDouble(Site::priority));
        var visited = new HashSet<Location>();
        queue.add(new Site(root, 0, 0));
        visited.add(root);
        Location best = null;
        double bestScore = -Double.MAX_VALUE;
        int probes = 0;
        for (int i = 0; i < 168 && !queue.isEmpty() && probes < 45; i++) {
            Site current = queue.remove();
            Location spot = current.at();
            double range = origin.distance(spot);
            if (current.steps() < 38 && range < 28) {
                for (int[] delta : NEIGHBORS) {
                    Location column = spot.clone().add(delta[0], 0, delta[1]);
                    if (visited.contains(column)) continue;
                    Location next = floor(column, 1, 1);
                    if (next == null || visited.contains(next) || !stepClear(spot, next)) continue;
                    visited.add(next);
                    double priority = next.distance(desired) + current.steps() * 0.19 + random.nextDouble(0.6);
                    queue.add(new Site(next, current.steps() + 1, priority));
                }
            }
            if (range < 10 || spot.clone().subtract(0, 0.1, 0).getBlock().getType().name().endsWith("LEAVES")) continue;
            probes++;
            Location face = spot.clone().add(0, 1.7, 0);
            boolean exposed = clear(eye, face) || clear(eye, spot.clone().add(0, 0.85, 0));
            if (exposed && (gaze(eye, face) > 0.08 || range < 12)) continue;
            if (witnesses.stream().anyMatch(p -> p.distanceSquared(spot) < 81)) continue;
            double score = (exposed ? 0 : 5) - forward.dot(toward(origin, spot)) * 3 - spot.getBlock().getLightLevel() * 0.45
                    - Math.abs(spot.getY() - origin.getY()) * 1.2 - Math.abs(range - 21) * 0.2 + random.nextDouble();
            if (score > bestScore) {
                best = spot;
                bestScore = score;
            }
            if (probes >= 14 && bestScore > 3) break;
        }
        if (best != null) best.setDirection(toward(best, origin));
        return best;
    }
}
