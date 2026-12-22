package dev.afterstep;

import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Impact uses full 3D reach and the horizontal direction committed to at the warning. */
final class Strike {
    static final double START_RANGE = 2.35;
    static final int WINDUP = 10;
    private static final double REACH = 2.76;

    private Strike() {}

    static boolean connects(Location here, Location target, Vector aim, boolean clear) {
        if (!clear || here.getWorld() != target.getWorld() || here.distanceSquared(target) > REACH * REACH) return false;
        Vector offset = target.toVector().subtract(here.toVector()).setY(0);
        return offset.lengthSquared() < 0.09 || aim.dot(offset.normalize()) > 0.46;
    }
}
