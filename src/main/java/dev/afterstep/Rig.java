package dev.afterstep;

import java.util.EnumMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** World-oriented segments, all posed relative to a common zero-yaw origin. */
final class Rig {
    enum Part {
        HIPS(Material.GRAY_TERRACOTTA), WAIST(Material.BLACK_CONCRETE),
        CHEST(Material.POLISHED_BLACKSTONE), YOKE(Material.DEEPSLATE_TILES),
        NECK(Material.GRAY_TERRACOTTA), HEAD(Material.BLACK_CONCRETE),
        BROW_L(Material.BONE_BLOCK), BROW_R(Material.CALCITE),
        EYE_L(Material.OCHRE_FROGLIGHT), EYE_R(Material.PEARLESCENT_FROGLIGHT),
        MOUTH(Material.NETHER_WART_BLOCK), JAW(Material.BONE_BLOCK),
        THIGH_L(Material.POLISHED_BLACKSTONE), THIGH_R(Material.POLISHED_BLACKSTONE),
        SHIN_L(Material.BLACK_CONCRETE), SHIN_R(Material.BLACK_CONCRETE),
        FOOT_L(Material.COAL_BLOCK), FOOT_R(Material.COAL_BLOCK),
        ARM_L(Material.BLACK_CONCRETE), ARM_R(Material.BLACK_CONCRETE),
        FOREARM_L(Material.GRAY_TERRACOTTA), FOREARM_R(Material.GRAY_TERRACOTTA),
        CLAW_L(Material.BONE_BLOCK), CLAW_R(Material.BONE_BLOCK);

        final Material material;
        Part(Material material) { this.material = material; }
    }

    private static final Part[] PARTS = Part.values();
    private final EnumMap<Part, BlockDisplay> pieces = new EnumMap<>(Part.class);
    private final Vector3f displacement = new Vector3f();
    private Location anchor;
    private int blend;
    private boolean closed;

    Rig(Location at) {
        anchor = at.toVector().toLocation(at.getWorld());
        try {
            for (Part part : PARTS) {
                BlockDisplay piece = anchor.getWorld().spawn(anchor, BlockDisplay.class, display -> {
                    display.setBlock(part.material.createBlockData());
                    display.setPersistent(false);
                    display.setInvulnerable(true);
                    display.setGravity(false);
                    display.setSilent(true);
                    display.setBillboard(Display.Billboard.FIXED);
                    display.setShadowRadius(0);
                    display.setDisplayHeight(3.1f);
                    display.setDisplayWidth(5.2f);
                    if (part == Part.EYE_L || part == Part.EYE_R) {
                        display.setBrightness(new Display.Brightness(14, 11));
                    }
                    display.setTransformation(new Transformation(new Vector3f(), new Quaternionf(),
                            new Vector3f(0.001f), new Quaternionf()));
                });
                pieces.put(part, piece);
                if (!piece.isValid()) throw new IllegalStateException("Display spawn was denied");
            }
        } catch (RuntimeException failure) {
            try { remove(); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    boolean valid() {
        if (closed || pieces.size() != PARTS.length) return false;
        for (BlockDisplay piece : pieces.values()) {
            if (!piece.isValid() || piece.getWorld() != anchor.getWorld()) return false;
        }
        return true;
    }

    boolean frame(Location feet, int duration) {
        if (!valid() || feet.getWorld() != anchor.getWorld()) return false;
        // Small movements fit in the pose translation. Keep tracking and lighting near the body.
        boolean move = feet.distanceSquared(anchor) > 0.81 || Math.abs(feet.getY() - anchor.getY()) > 0.28
                || (feet.getBlockX() >> 4) != (anchor.getBlockX() >> 4)
                || (feet.getBlockZ() >> 4) != (anchor.getBlockZ() >> 4);
        displacement.set((float) (feet.getX() - anchor.getX()), (float) (feet.getY() - anchor.getY()),
                (float) (feet.getZ() - anchor.getZ()));
        if (!move && duration == blend) return true;
        if (move) {
            anchor = feet.toVector().toLocation(feet.getWorld());
            displacement.zero();
        }
        for (BlockDisplay display : pieces.values()) {
            if (!display.isValid()) return false;
            if (duration != blend) {
                display.setTeleportDuration(duration);
                display.setInterpolationDuration(duration);
            }
            if (move && (!display.teleport(anchor.clone()) || closed || !display.isValid()
                    || display.getWorld() != feet.getWorld() || display.getLocation().distanceSquared(anchor) > 0.01)) return false;
        }
        blend = duration;
        return true;
    }

    void box(Part part, Vector center, double x, double y, double z, Quaternionf rotation) {
        // BlockDisplay transforms use the block corner. Move it to the rotated center pivot.
        Vector3f scale = new Vector3f((float) x, (float) y, (float) z);
        Vector3f offset = new Vector3f(scale).mul(-0.5f).rotate(rotation)
                .add((float) center.getX(), (float) center.getY(), (float) center.getZ()).add(displacement);
        BlockDisplay display = pieces.get(part);
        display.setTransformation(new Transformation(offset, rotation, scale, new Quaternionf()));
        display.setInterpolationDelay(0);
    }

    void bone(Part part, Vector a, Vector b, double width, double depth) {
        Vector axis = b.clone().subtract(a);
        double length = Math.max(0.0001, axis.length());
        // A fixed axis per part prevents a half-turn when a forearm crosses horizontal.
        axis.multiply((part == Part.WAIST || part == Part.NECK ? 1 : -1) / length);
        Quaternionf align = length < 0.001 ? new Quaternionf() : new Quaternionf().rotationTo(0, 1, 0,
                (float) axis.getX(), (float) axis.getY(), (float) axis.getZ());
        box(part, a.clone().add(b).multiply(0.5), width, length + 0.035, depth, align);
    }

    static Quaternionf rotation(double yaw, double pitch, double roll) {
        return new Quaternionf().rotationYXZ((float) -yaw, (float) pitch, (float) roll);
    }

    static Vector offset(Vector origin, Quaternionf rotation, double x, double y, double z) {
        Vector3f v = new Vector3f((float) x, (float) y, (float) z).rotate(rotation);
        return origin.clone().add(new Vector(v.x, v.y, v.z));
    }

    void remove() {
        if (closed) return;
        closed = true;
        RuntimeException error = null;
        for (BlockDisplay piece : pieces.values()) {
            try {
                piece.remove();
            } catch (RuntimeException failure) {
                if (error == null) error = failure;
                else if (failure != error) error.addSuppressed(failure);
            }
        }
        pieces.clear();
        if (error != null) throw error;
    }
}
