package dev.afterstep;

import static dev.afterstep.Rig.Part.*;
import static dev.afterstep.Rig.offset;
import static dev.afterstep.Rig.rotation;

import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;

/** Independent damped joints keep the silhouette alive even while pathfinding is suspended. */
final class Puppet {
    private static final class Spring {
        double value, velocity;
        double approach(double target, double stiffness, double damping) {
            velocity = (velocity + (target - value) * stiffness) * damping;
            return value += velocity;
        }
        void angle(double target, double stiffness, double damping) {
            approach(value + Terrain.wrap(target - value), stiffness, damping);
            value = Terrain.wrap(value);
        }
    }

    private final Spring hips = new Spring(), chest = new Spring(), head = new Spring();
    private final Spring lean = new Spring(), pitch = new Spring(), cant = new Spring(), jaw = new Spring();
    private final Spring listening = new Spring(), tilt = new Spring();
    private final Spring leftWrist = new Spring(), rightWrist = new Spring();
    private final Gait gait = new Gait();
    private final Vector velocity = new Vector();
    private final Rig rig;
    private final Echoes echoes;
    private final Trail trail;
    private final Director brain;
    private final int frameTicks;
    private Vector last;
    private double phase = ThreadLocalRandom.current().nextDouble(6.28);
    private int nextFrame;
    private double crouch, knock;

    Puppet(Location start, Echoes echoes, Trail trail, Director brain, int frameTicks) {
        this.frameTicks = frameTicks;
        this.echoes = echoes;
        this.trail = trail;
        this.brain = brain;
        last = start.toVector();
        hips.value = chest.value = head.value = Terrain.yaw(Terrain.facing(start));
        rig = new Rig(start);
    }

    Vector gaze() { return new Vector(-Math.sin(head.value), 0, Math.cos(head.value)); }
    boolean valid() { return rig.valid(); }
    void remove() { rig.remove(); }

    boolean tick(Location here, int now, double windup, double swipe, Vector locked,
                 double distanceSquared, boolean grounded, Location searchFocus) {
        Vector root = here.toVector();
        Vector delta = root.clone().subtract(last).setY(0);
        last = root;
        if (delta.lengthSquared() > 0.36) delta.normalize().multiply(0.6);
        velocity.multiply(0.55).add(delta.multiply(0.45));
        double speed = velocity.length();
        phase += 0.085 + speed * 0.26;
        DoorEncounter door = brain.door();
        knock = door.reach(now);
        Location cue = searchFocus == null ? trail.guess(now, 2) : searchFocus;
        if (door.active()) cue = door.focus();
        double distance = here.distance(cue);
        double aim = Terrain.yaw(locked == null ? Terrain.toward(here, cue) : locked);
        double strideYaw = speed > 0.043 && locked == null ? Terrain.yaw(velocity) : aim;
        boolean rush = brain.charging(now);
        double gestureWeight = locked != null || door.active() ? 0 : brain.suspense().gesture(now);
        listening.approach(gestureWeight, 0.21, 0.57);
        tilt.approach(brain.suspense().mirror() * gestureWeight, 0.24, 0.56);
        double scan = locked != null || door.active() ? 0 : trail.age(now) > 42
                ? Math.sin(phase * 0.52) * 1.17 : Math.sin(phase * 0.31) * 0.045;
        double turn = Terrain.wrap(aim + scan - strideYaw);
        // Backpedal on a feint without snapping the neck through 180 degrees.
        if ((brain.tactic() == Tactic.FEINT || brain.tactic() == Tactic.FADE) && Math.abs(turn) > 2.1) strideYaw = aim;
        hips.angle(strideYaw, 0.16, 0.58);
        chest.angle(hips.value + Math.clamp(Terrain.wrap(aim - hips.value), -0.85, 0.85) * 0.58
                - windup * 0.38 + swipe * 0.57, 0.23, 0.59);
        head.angle(chest.value + Math.clamp(Terrain.wrap(aim + scan - chest.value), -1.38, 1.38), 0.36, 0.56);
        double vertical = Math.atan2(here.getY() - cue.getY() + (door.active() ? 1.83 : 0.26), Math.max(1, distance));
        pitch.approach(Math.clamp(vertical + tilt.value, -0.65, 0.8) + Math.sin(phase) * 0.046, 0.22, 0.61);
        double stare = Math.clamp(trail.stareTicks() / 18.0, 0, 1);
        cant.approach((stare * (0.39 + 0.12 * Math.sin(phase * 0.47)) + 0.19 * listening.value) * brain.side()
                + Math.sin(0.7 * phase) * 0.07, 0.18, 0.65);
        jaw.approach(rush || locked != null ? 0.135 : 0.015 + 0.018 * Math.sin(phase * 1.3) + stare * 0.04, 0.28, 0.58);
        lean.approach(Math.min(0.38, speed * 1.1) + swipe * 0.3 - windup * 0.17
                - (brain.recoiling(now) ? 0.26 : 0), 0.22, 0.55);
        Vector forward = new Vector(-Math.sin(hips.value), 0, Math.cos(hips.value));
        gait.update(here, forward, velocity, now, echoes, rush, grounded);
        Vector lf = gait.ankle(-1, root), rf = gait.ankle(1, root);
        leftWrist.approach(-lf.dot(forward) * 0.61, 0.29, 0.6);
        rightWrist.approach(-rf.dot(forward) * 0.61, 0.29, 0.6);
        // Strike frames have priority even on a server configured for slower poses.
        boolean gesture = locked != null || door.active();
        int interval = gesture ? 1 : distanceSquared > 23 * 23 ? Math.min(8, 2 * frameTicks) : frameTicks;
        if (now < nextFrame && !gesture) return true;
        if (!rig.frame(here, nextFrame == 0 ? 0 : interval)) return false;
        nextFrame = now + interval;
        double low = here.clone().add(0, 2.12, 0).getBlock().isPassable() ? 0 : 0.29;
        crouch = low > crouch ? low : Math.max(0, crouch - 0.025 * interval);
        pose(forward, lf, rf, windup, swipe, rush, gesture ? aim : chest.value);
        return true;
    }

    private void pose(Vector forward, Vector left, Vector right, double windup, double swipe, boolean rush, double aim) {
        double breath = (0.024 * Math.sin(phase) + 0.008 * Math.sin(phase * 2.22)) * (1 - listening.value * 0.85);
        double sway = Math.clamp((left.dot(forward) - right.dot(forward)) * 0.095, -0.09, 0.09);
        double lift = Math.clamp(Math.max(left.getY(), right.getY()) - 0.08, 0, 0.25);
        Quaternionf lower = rotation(hips.value, 0, sway);
        Quaternionf upper = rotation(chest.value, 0.18 + lean.value, -sway * 0.84 + breath);
        Vector pelvis = new Vector(0, 0.91 - crouch * 0.44 - lift * 0.14 - Math.abs(lean.value) * 0.12, 0);
        Vector ribs = offset(pelvis, upper, 0, 0.46 + breath - crouch * 0.32, -0.02);
        Vector shoulders = offset(ribs, upper, 0, 0.155, 0);
        Vector neck = offset(shoulders, upper, 0, 0.16 - crouch * 0.19, 0.072);
        Quaternionf mask = rotation(head.value, pitch.value, cant.value);
        Vector skull = offset(neck, mask, 0, 0.176, 0.045);
        rig.box(HIPS, pelvis, 0.33, 0.19, 0.235, lower);
        rig.bone(WAIST, pelvis, ribs, 0.21, 0.19);
        rig.box(CHEST, ribs, 0.408 + breath, 0.349, 0.245, upper);
        rig.box(YOKE, shoulders, 0.546, 0.122, 0.23, upper);
        rig.bone(NECK, shoulders, neck, 0.123, 0.135);
        face(skull, mask);
        limb(-1, pelvis, shoulders, left, forward, lower, upper, windup, swipe, rush, aim);
        limb(1, pelvis, shoulders, right, forward, lower, upper, windup, swipe, rush, aim);
    }

    private void face(Vector skull, Quaternionf mask) {
        rig.box(HEAD, skull, 0.376, 0.418, 0.331, mask);
        rig.box(BROW_L, offset(skull, mask, 0.098, 0.095, 0.169), 0.18, 0.216, 0.058, mask);
        rig.box(BROW_R, offset(skull, mask, -0.097, 0.127, 0.17), 0.165, 0.16, 0.049, mask);
        double blink = Math.sin(phase * 0.83) > 0.995 ? 0.004 : 0.026;
        rig.box(EYE_L, offset(skull, mask, 0.085, -0.058, 0.173), 0.052, blink, 0.019, mask);
        rig.box(EYE_R, offset(skull, mask, -0.085, -0.015, 0.173), 0.025, blink * 1.35, 0.017, mask);
        double open = Math.max(0.004, jaw.value);
        rig.box(MOUTH, offset(skull, mask, 0, -0.124 - open * 0.5, 0.157), 0.175, open, 0.035, mask);
        rig.box(JAW, offset(skull, mask, 0, -0.174 - open, 0.102), 0.261, 0.097, 0.19, mask);
    }

    private void limb(int side, Vector pelvis, Vector shoulders, Vector ankle, Vector forward,
                      Quaternionf lower, Quaternionf upper, double windup, double swipe, boolean rush, double aim) {
        boolean left = side < 0;
        // Local +X points to the creature's left when it faces +Z.
        double x = -side;
        Vector hip = offset(pelvis, lower, x * 0.111, 0, 0);
        ankle = Gait.limitReach(hip, ankle, 0.99);
        Vector knee = Gait.joint(hip, ankle, Terrain.turn(forward, 0.14 * side), 0.454);
        rig.bone(left ? THIGH_L : THIGH_R, hip, knee, 0.145, 0.151);
        rig.bone(left ? SHIN_L : SHIN_R, knee, ankle, 0.104, 0.103);
        rig.box(left ? FOOT_L : FOOT_R, offset(ankle, lower, 0, -0.014, 0.069), 0.131, 0.109, 0.276, lower);
        Vector shoulder = offset(shoulders, upper, x * 0.271, 0, 0);
        double swing = left ? leftWrist.value : rightWrist.value;
        double draw = left ? windup * 0.24 : windup;
        double strike = left ? swipe * 0.35 : swipe;
        double tap = left ? knock : 0;
        double listen = side == brain.side() ? Math.max(0, listening.value) : 0;
        double rest = 0.04 * Math.sin(phase + side) + swing + listen * 0.33;
        Quaternionf arms = rotation(aim, 0, -0.05 * side);
        Vector wrist = offset(shoulder, arms, x * (0.077 + draw * 0.36),
                -0.889 + 0.15 * Math.abs(swing) + 0.77 * draw + 0.72 * strike + (rush ? 0.13 : 0)
                        + Math.min(0.76, tap * 1.4) + listen * 0.61,
                rest + 0.09 - draw * 0.31 + strike * 0.91 + tap * 0.8);
        wrist = Gait.limitReach(shoulder, wrist, 1.01);
        Vector pole = Terrain.turn(forward, side * 2.65);
        Vector elbow = Gait.joint(shoulder, wrist, pole, 0.492);
        Vector claw = offset(wrist, arms, x * 0.025, -0.19 + strike * 0.13, 0.067 + strike * 0.2);
        rig.bone(left ? ARM_L : ARM_R, shoulder, elbow, 0.127, 0.129);
        rig.bone(left ? FOREARM_L : FOREARM_R, elbow, wrist, 0.096, 0.096);
        rig.bone(left ? CLAW_L : CLAW_R, wrist, claw, 0.073, 0.062);
    }
}
