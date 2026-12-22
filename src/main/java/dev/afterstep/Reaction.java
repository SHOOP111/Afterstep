package dev.afterstep;

import org.bukkit.Location;
import org.bukkit.util.Vector;

/** A response is an observed change after a particular stimulus. Never infer one from a hidden position. */
enum Reaction {
    UNKNOWN, STEADY, GLANCE, RETREAT, ADVANCE, HESITATE, BAITED;
    static final Reaction[] ALL = values();

    String description() {
        return switch (this) {
            case UNKNOWN -> "no required reaction";
            case STEADY -> "continued as before";
            case GLANCE -> "turned to look";
            case RETREAT -> "moved away";
            case ADVANCE -> "moved closer";
            case HESITATE -> "stopped moving";
            case BAITED -> "turned toward the lure";
        };
    }

    static final class Window {
        private Location origin;
        private Vector away, facing;
        private boolean watched, moving, turned;
        private double displacement, peak;
        private int start, last;

        void begin(Location hunter, Location target, Vector look, boolean staring, boolean walking, int now) {
            origin = target.clone();
            away = Terrain.toward(hunter, origin);
            facing = look.clone();
            watched = staring;
            moving = walking;
            turned = false;
            displacement = peak = 0;
            start = last = now;
        }

        void clear() { origin = null; }
        boolean active() { return origin != null; }

        void see(Location target, Vector look, boolean staring, int now) {
            if (origin == null) return;
            if (now < last || now - last > 5 || origin.getWorld() != target.getWorld()) {
                clear();
                return;
            }
            last = now;
            // Project the player's own travel against the original bearing. The hunter backing up
            // should never be interpreted as evidence that the player ran away.
            Vector delta = target.toVector().subtract(origin.toVector()).setY(0);
            displacement = delta.dot(away);
            peak = Math.max(peak, delta.lengthSquared());
            turned |= (!watched && staring) || facing.dot(look) < 0.42;
        }

        Reaction result(boolean walking) {
            if (origin == null || last - start < 6) return UNKNOWN;
            if (displacement > 1.65) return RETREAT;
            if (displacement < -1.65) return ADVANCE;
            if (turned) return GLANCE;
            if (last - start < 15) return UNKNOWN;
            if (moving && !walking && peak < 2.25) return HESITATE;
            return STEADY;
        }
    }
}
