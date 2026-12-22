package dev.afterstep;

import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Foot targets stay in world space as the pelvis moves. A step is triggered by reach, not a clock. */
final class Gait {
    private final Foot left = new Foot(-1), right = new Foot(1);
    private int preferred = -1;
    private int airborne;

    void update(Location root, Vector forward, Vector velocity, int now, Echoes echoes, boolean rush, boolean grounded) {
        Vector lateral = Terrain.turn(forward, Math.PI / 2);
        if (!grounded) {
            airborne++;
            left.tuck(root, lateral, forward, preferred);
            right.tuck(root, lateral, forward, preferred);
            return;
        }
        if (airborne > 0) {
            left.current = right.current = null;
            if (airborne >= 4) echoes.step(root.clone().add(0, 0.077, 0), now, rush);
            airborne = 0;
        }
        left.advance(root, lateral, now, echoes, rush);
        right.advance(root, lateral, now, echoes, rush);
        double speed = velocity.length();
        double threshold = speed > 0.05 ? 0.27 : 0.21;
        Foot first = preferred < 0 ? left : right;
        Foot second = preferred < 0 ? right : left;
        if (first.needsStep(threshold) && second.freeToLiftPartner(now, speed)) {
            first.start(root, velocity, now);
            preferred = second.side;
        } else if (second.needsStep(threshold + 0.11) && first.freeToLiftPartner(now, speed)) {
            second.start(root, velocity, now);
            preferred = first.side;
        }
    }

    Vector ankle(int side, Vector root) {
        return (side < 0 ? left : right).current.clone().subtract(root);
    }

    private static final class Foot {
        final int side;
        Vector rest, current, start, landing;
        int lifted, duration;

        Foot(int side) { this.side = side; }

        void tuck(Location root, Vector lateral, Vector forward, int preferred) {
            landing = null;
            boolean lead = side == preferred;
            current = root.toVector().add(lateral.clone().multiply(0.14 * side))
                    .add(forward.clone().multiply(lead ? 0.19 : -0.28)).setY(root.getY() + (lead ? 0.18 : 0.29));
        }

        boolean needsStep(double threshold) {
            if (landing != null) return false;
            double dx = rest.getX() - current.getX(), dz = rest.getZ() - current.getZ();
            return dx * dx + dz * dz > threshold * threshold;
        }

        boolean freeToLiftPartner(int now, double speed) {
            return landing == null || (speed > 0.16 && now - lifted >= duration * 0.63);
        }

        void advance(Location root, Vector lateral, int now, Echoes echoes, boolean rush) {
            rest = root.toVector().add(lateral.clone().multiply(0.132 * side)).add(new Vector(0, 0.077, 0));
            if (current == null || current.distanceSquared(rest) > 2.56
                    || (landing == null && Math.abs(current.getY() - rest.getY()) > 0.5)) {
                current = rest.clone();
                landing = null;
            }
            if (landing == null) return;
            double t = Math.min(1.0, (double) (now - lifted) / duration);
            double ease = t * t * (3 - 2 * t);
            current = start.clone().multiply(1 - ease).add(landing.clone().multiply(ease));
            current.setY(current.getY() + Math.sin(t * Math.PI) * (rush ? 0.27 : 0.17));
            if (t >= 1) {
                landing = null;
                Location ground = Terrain.floor(current.toLocation(root.getWorld()), 0, 1);
                if (ground == null || Math.abs(ground.getY() - root.getY()) > 0.5) {
                    current = rest.clone();
                    return;
                }
                current.setY(ground.getY() + 0.077);
                echoes.step(current.toLocation(root.getWorld()), now, rush);
            }
        }

        void start(Location root, Vector delta, int now) {
            start = current.clone();
            lifted = now;
            duration = (int) Math.clamp(0.63 / Math.max(0.06, delta.length()), 2, 8);
            Vector lead = delta.clone().multiply(duration * 1.27);
            if (lead.lengthSquared() > 0.81) lead.normalize().multiply(0.9);
            landing = rest.clone().add(lead);
            Location floor = Terrain.floor(landing.toLocation(root.getWorld()), 1, 1);
            if (floor != null && Math.abs(floor.getY() - root.getY()) <= 0.5) landing.setY(floor.getY() + 0.077);
            else landing = rest.clone();
        }
    }

    static Vector limitReach(Vector base, Vector end, double length) {
        Vector offset = end.clone().subtract(base);
        if (offset.lengthSquared() <= length * length) return end;
        return base.clone().add(offset.normalize().multiply(length));
    }

    /** Equal length two-bone inverse kinematics, with a bend direction projected off the limb axis. */
    static Vector joint(Vector base, Vector end, Vector bend, double length) {
        Vector axis = end.clone().subtract(base);
        double distance = axis.length();
        if (distance < 0.0001) return base.clone().add(bend.clone().normalize().multiply(length));
        axis.multiply(1 / distance);
        Vector pole = bend.clone().subtract(axis.clone().multiply(bend.dot(axis)));
        if (pole.lengthSquared() < 0.0001) {
            pole = axis.clone().crossProduct(Math.abs(axis.getY()) > 0.9 ? new Vector(1, 0, 0) : new Vector(0, 1, 0));
        }
        double bow = Math.sqrt(Math.max(0, length * length - 0.25 * distance * distance));
        return base.clone().add(end).multiply(0.5).add(pole.normalize().multiply(bow));
    }
}
