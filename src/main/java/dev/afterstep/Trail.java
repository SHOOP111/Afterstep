package dev.afterstep;

import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/** The director sees a fallible estimate. It never receives the target's live position. */
final class Trail {
    private final MotionModel motion;
    private final Attention attention;
    private final Routes routes;
    private Routes.Hint hint = Routes.EMPTY;
    private final Echoes echoes;
    private final boolean learn;
    private Location spot;
    private Location foot;
    private Vector facing, travel;
    private Location lastSound;
    private int heardAt = -1000, noiseTick = -1, noises;
    private double stride;
    private int light, sensedAt, seenAt = -1000, distractedUntil;
    private boolean visible, watched, peripheral, visualClue;
    private int stareTicks;
    private boolean interrupted, eyesVisible;

    Trail(Player player, Memory memory, Echoes echoes, Settings settings) {
        this.motion = memory.motion;
        this.attention = memory.attention;
        this.routes = settings.routes() ? memory.routes : null;
        this.echoes = echoes;
        this.learn = settings.learning();
        foot = player.getLocation();
        // The first clue is a patch of ground, not continuing access to the player's coordinates.
        spot = noisy(foot, 3.5);
        facing = Terrain.facing(foot);
        travel = facing.clone();
        light = foot.getBlock().getLightLevel();
    }

    void sample(Husk hunter, Player player, Vector gaze, int now) {
        Location feet = player.getLocation();
        double dx = feet.getX() - foot.getX(), dz = feet.getZ() - foot.getZ();
        double walked = Math.hypot(dx, dz);
        boolean jumped = interrupted || walked > 1.3 || Math.abs(feet.getY() - foot.getY()) > 2.1;
        interrupted = false;
        foot = feet;
        if (jumped) {
            spot = guess(now, 0);
            visualClue = false;
            resetRoute();
            motion.reset();
            lastSound = null;
            attention.observe(false, false, now, learn);
            stareTicks = 0;
        }
        if (jumped || player.isSneaking() || player.isInsideVehicle() || player.isFlying() || player.isGliding()) {
            stride = 0;
        } else if (walked > 0.001) {
            var ground = Terrain.footing(feet);
            if (ground != null) stride += walked;
            if (ground != null && stride >= 1.68) {
                stride %= 1.68;
                Sound step = ground.getBlockData().getSoundGroup().getStepSound();
                if (noise(hunter, feet, player.isSprinting() ? 25 : 13, step, false, now)) {
                    echoes.walked(step, now);
                }
            }
        }
        if (jumped || now % 3 == 1) {
            Location eye = hunter.getEyeLocation();
            Location targetEye = player.getEyeLocation();
            double d = eye.distance(targetEye);
            int brightness = feet.getBlock().getLightLevel();
            double range = (25 + brightness) * (player.isSneaking() ? 0.68 : 1) * (player.isInvisible() ? 0.16 : 1);
            boolean inCone = d < 4 || gaze.dot(Terrain.toward(eye, targetEye)) > -0.18;
            boolean eyes = inCone && d < range && Terrain.clear(eye, targetEye);
            eyesVisible = eyes;
            boolean oldSight = visible;
            visible = eyes || (inCone && d < range && Terrain.clear(eye, feet.clone().add(0, player.getHeight() * 0.55, 0)));
            if (visible) {
                double dot = Terrain.gaze(targetEye, eye);
                watched = eyes && dot > (d < 4 ? 0.80 : 0.933);
                peripheral = eyes && dot > 0.53;
                if (now - seenAt > 3) motion.reset();
                motion.see(feet, now, learn);
                if (routes != null) {
                    if (learn) routes.see(feet, now);
                    hint = routes.recall(feet);
                }
                spot = feet.clone();
                light = brightness;
                facing = Terrain.facing(feet);
                if (motion.moving()) travel = motion.direction();
                else if (!visualClue || now - seenAt > 3) travel = facing.clone();
                visualClue = true;
                lastSound = null;
                seenAt = sensedAt = now;
                distractedUntil = 0;
            } else {
                watched = peripheral = false;
                if (routes != null && oldSight && learn) {
                    if (!jumped && inCone && d < range) routes.lost(spot, now);
                    else routes.interrupt();
                }
            }
            attention.observe(eyes, watched, now, learn);
        }
        stareTicks = watched ? Math.min(200, stareTicks + 1) : 0;
    }

    void interrupt() {
        interrupted = true;
        resetRoute();
        visible = watched = peripheral = eyesVisible = false;
    }

    private void resetRoute() {
        if (routes != null) routes.interrupt();
        hint = Routes.EMPTY;
    }

    void defended(int now) {
        if (visible && learn && routes != null) routes.defended(spot, now);
    }

    Routes.Hint route(int now) { return visualClue && now - seenAt <= 140 ? hint : Routes.EMPTY; }
    boolean freshSight(int now) { return visible && now == seenAt; }
    Location sight() { return visible ? spot.clone() : null; }
    double observedPitch() { return eyesVisible ? Math.toRadians(spot.getPitch()) : 0; }

    boolean noise(Husk hunter, Location source, double radius, Sound sound, boolean decoy, int now) {
        if (source.getWorld() != hunter.getWorld()) return false;
        if (noiseTick != now) {
            noiseTick = now;
            noises = 0;
        }
        if (++noises > 6) return false;
        Location ear = hunter.getEyeLocation();
        double distance = ear.distance(source);
        if (distance > radius) return false;
        boolean muffled = !Terrain.clear(ear, source.clone().add(0, 0.55, 0));
        if (muffled && distance > radius * 0.58) return false;
        if (!decoy) echoes.remember(sound, now);
        if (visible || (!decoy && now < distractedUntil && distance > 4)) return true;
        if (!decoy && now - seenAt < 6 && radius <= 14) return true;
        Location estimate = noisy(source, decoy ? 0.55 : Math.min(4, 0.12 * distance + (muffled ? 1.1 : 0.15)));
        if (decoy) {
            distractedUntil = now + 42;
            travel = Terrain.toward(ear, estimate);
            lastSound = null;
        } else {
            distractedUntil = 0;
            // Infer direction from two uncertain clues. A throw never trains the movement model.
            if (lastSound != null && now - heardAt <= 36 && now - heardAt >= 3) {
                Vector change = estimate.toVector().subtract(lastSound.toVector()).setY(0);
                if (change.lengthSquared() > 2.25) {
                    travel = Terrain.flat(travel.clone().multiply(0.38).add(change.normalize()));
                }
            }
            lastSound = estimate;
            heardAt = now;
        }
        spot = estimate;
        resetRoute();
        visualClue = false;
        sensedAt = now;
        motion.reset();
        return true;
    }

    private static Location noisy(Location at, double spread) {
        var random = ThreadLocalRandom.current();
        Location estimate = at.clone().add(random.nextDouble(-spread, spread), 0, random.nextDouble(-spread, spread));
        return Terrain.loaded(estimate) ? estimate : at.clone();
    }

    Location guess(int now, int lead) {
        if (!visualClue) return spot.clone();
        // Integrate decaying velocity. Multiplying the entire displacement by confidence
        // would drag the search back toward the last sighting as that confidence falls.
        double confidence = Math.exp(-(now - seenAt) / 22.0);
        double ahead = 22 * (1 - confidence) + lead * confidence;
        return spot.clone().add(motion.extrapolate(ahead));
    }

    Vector facing() { return facing.clone(); }
    Vector travel() { return travel.clone(); }
    boolean dark() { return light < 8; }
    boolean visible() { return visible; }
    boolean watched() { return watched; }
    boolean anticipate(int now) { return attention.anticipate(now); }
    boolean peripheral() { return peripheral; }
    boolean moving(int now) { return now - seenAt < 45 && motion.moving(); }
    int stareTicks() { return stareTicks; }
    int age(int now) { return now - sensedAt; }
    int lastClue() { return sensedAt; }
    boolean diverted(int now) { return now < distractedUntil; }
}
