package dev.afterstep;

import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Chooses commitments lasting seconds. The navigator and the pose controller react more frequently. */
final class Director {
    private final Settings settings;
    private final Policy policy;
    private final Trail trail;
    private final Echoes echoes;
    private final DoorEncounter door = new DoorEncounter();
    private final int opening;
    private final int[] lastUse = new int[Tactic.values().length];
    private Tactic tactic;
    private int state, since, until, side, quietUntil, provokedUntil, recoilUntil, frozenUntil, nextFreeze;
    private int rushReady, lureReady, watchedTicks, nextPrediction;
    private double initialDistance, initialAlignment, reward, stamina = 1;
    private boolean sawTarget, startedWatched, fooled, stuck, hadSight, searching;
    private Location lure, ambush;
    private Vector lureFacing;

    Director(Settings settings, Policy policy, Trail trail, Echoes echoes) {
        this.settings = settings;
        this.policy = policy;
        this.trail = trail;
        this.echoes = echoes;
        this.opening = ThreadLocalRandom.current().nextInt(135, 225);
        java.util.Arrays.fill(lastUse, -1000);
    }

    void think(Location here, int now) {
        Location clue = trail.guess(now, 0);
        double range = here.distance(clue);
        boolean moving = trail.moving(now);
        boolean watched = trail.watched();
        int context = Policy.context(range, trail.visible(), watched, moving, trail.dark());
        stamina = Math.clamp(stamina + (charging(now) ? -0.011 : 0.0038), 0, 1);
        boolean listen = settings.knock() && tactic != null && !trail.visible() && trail.age(now) <= 85
                && range < 12 && tactic != Tactic.RUSH && !recoiling(now) && now >= quietUntil;
        if (door.tick(here, clue, now, listen, echoes)) {
            hadSight = false;
            until++;
            return;
        }
        // An uninterrupted cold trail is one investigation. Repeated timeouts would train
        // the same forced decision over and over and displace the choices that actually lost sight.
        if (!trail.visible() && (trail.age(now) >= 42 || trail.diverted(now))) {
            if (!searching) {
                settle(here, now, context, 0);
                start(Tactic.INTERCEPT, here, clue, now, context);
                searching = true;
            }
            hadSight = false;
            return;
        }
        boolean recovered = searching;
        searching = false;
        if (watched) watchedTicks++;
        if (trail.visible()) sawTarget = true;
        if (tactic == Tactic.LURE && !fooled && now - since >= 6 && trail.visible()
                && initialAlignment < 0.45 && trail.facing().dot(Terrain.toward(clue, lure)) > 0.86) {
            fooled = true;
            reward += 0.56;
        }
        if (trail.visible() && !watched && range > 4 && range < 17 && now >= nextPrediction
                && now >= frozenUntil && now > provokedUntil && tactic != Tactic.RUSH && trail.anticipate(now)) {
            frozenUntil = now + 16;
            nextPrediction = now + 75;
            nextFreeze = Math.max(nextFreeze, now + 35);
        }
        // A stare interrupts the approach once. Holding it longer favors a charge.
        if (watched && trail.stareTicks() == 3 && now >= nextFreeze && tactic != Tactic.RUSH && now > provokedUntil) {
            frozenUntil = now + ThreadLocalRandom.current().nextInt(11, 27);
            nextFreeze = now + 120;
        }
        boolean found = !hadSight && trail.visible() && range < 8 && now - since > 24;
        hadSight = trail.visible();
        boolean broken = tactic == Tactic.RUSH && (stamina <= 0.04 || trail.age(now) > 24);
        boolean staredDown = trail.stareTicks() >= 42 && tactic != Tactic.RUSH && now >= rushReady
                && now - since > 26 && canAttack(now) && stamina >= 0.52;
        if (tactic != null && now < until && !broken && !found && !staredDown && !recovered) return;
        if (tactic != null) settle(here, now, context, recovered && trail.visible() ? 0.32 : 0);
        Tactic next = choose(now, context, range, watched, moving);
        start(next, here, clue, now, context);
    }

    private Tactic choose(int now, int context, double range, boolean watched, boolean moving) {
        var random = ThreadLocalRandom.current();
        boolean experiment = settings.learning() && random.nextDouble() < settings.exploration();
        double pressure = Math.clamp((now - opening) / 530.0, 0, 1);
        boolean angry = now < provokedUntil;
        double best = -Double.MAX_VALUE;
        Tactic choice = Tactic.INTERCEPT;
        for (Tactic move : Tactic.values()) {
            if (move == Tactic.RUSH && (!canAttack(now) || stamina < 0.52 || now < rushReady
                    || trail.age(now) > 16 || range > 25)) continue;
            if (move == Tactic.LURE && (!echoes.canCopy() || now < lureReady || range < 4 || range > 19
                    || trail.age(now) > 20)) continue;
            if (move == Tactic.AMBUSH && (range > 15 || watched)) continue;
            if (move == Tactic.FEINT && (range > 11 || !trail.visible())) continue;
            double prior = switch (move) {
                case SHADOW -> 0.62 + (now < opening ? 0.5 : 0) - pressure - (watched ? 0.5 : 0);
                case HOOK_LEFT, HOOK_RIGHT -> 0.55 + (trail.peripheral() ? 0.24 : 0) - (range > 17 ? 0.4 : 0);
                case INTERCEPT -> 0.32 + (moving ? 0.55 : 0) + (range > 16 ? 0.65 : 0)
                        + (!trail.visible() ? 0.45 : 0) + pressure * 0.4;
                case LURE -> 0.54 + (watched ? 0.45 : 0) + (now < opening ? 0.25 : 0);
                case FEINT -> watched ? 1.06 - 0.54 * pressure : -0.32;
                case RUSH -> 0.28 + 1.12 * pressure + (range < 9 ? 0.51 : 0) + (angry ? 0.86 : 0)
                        + (trail.stareTicks() >= 42 ? 1.3 : 0);
                case AMBUSH -> 0.59 + (trail.dark() ? 0.23 : 0) - (angry ? 0.4 : 0);
            };
            // Learned preferences are soft. Evidence, endurance and the opening still constrain them.
            double q = 1.3 * Math.tanh(policy.value(context, move) * 0.9);
            double curiosity = 0.18 / Math.sqrt(1.0 + policy.samples(context, move));
            double repeat = Math.max(0, 1 - (now - lastUse[move.ordinal()]) / 205.0);
            double score = experiment ? random.nextDouble() : prior + q + curiosity
                    - repeat * 0.7 + random.nextDouble(-0.34, 0.34);
            if (score > best) {
                choice = move;
                best = score;
            }
        }
        return choice;
    }

    private void start(Tactic move, Location here, Location clue, int now, int context) {
        var random = ThreadLocalRandom.current();
        tactic = move;
        since = now;
        lastUse[move.ordinal()] = now;
        state = context;
        side = switch (move) {
            case HOOK_LEFT -> -1;
            case HOOK_RIGHT -> 1;
            default -> random.nextBoolean() ? -1 : 1;
        };
        initialDistance = here.distance(clue);
        sawTarget = trail.visible();
        startedWatched = trail.watched();
        watchedTicks = 0;
        reward = 0;
        fooled = stuck = false;
        until = now + switch (move) {
            case RUSH -> random.nextInt(50, 86);
            case SHADOW, AMBUSH -> random.nextInt(70, 116);
            case LURE -> random.nextInt(66, 90);
            case FEINT -> random.nextInt(42, 65);
            default -> random.nextInt(40, 75);
        };
        if (move == Tactic.LURE) {
            // Keep flanking the original side even if the player turns toward the sound.
            lureFacing = trail.facing();
            Vector walk = Terrain.turn(lureFacing, -side * 1.9);
            lure = clue.clone().add(walk.clone().multiply(5.5));
            initialAlignment = trail.facing().dot(Terrain.toward(clue, lure));
            echoes.lure(lure, walk, now);
            lureReady = now + random.nextInt(240, 420);
        } else if (move == Tactic.RUSH) {
            echoes.charge(here);
            frozenUntil = now;
            rushReady = until + random.nextInt(54, 100);
        } else if (move == Tactic.AMBUSH) {
            ambush = trail.guess(now, 32).add(Terrain.turn(trail.facing(), side * 1.85).multiply(3.2));
        }
    }

    private void settle(Location here, int now, int next, double outcome) {
        if (!settings.learning() || tactic == null) return;
        double end = here.distance(trail.guess(now, 0));
        double progress = Math.clamp((initialDistance - end) / 9, -0.6, 0.6);
        double exposure = (double) watchedTicks / Math.max(1, now - since);
        double score = reward + outcome - 0.08;
        if (sawTarget) score += progress * (tactic == Tactic.FEINT ? 0.18 : 0.71);
        if (sawTarget && trail.visible() && !trail.peripheral() && end < 6) score += 0.33;
        if (tactic == Tactic.FEINT && startedWatched && !trail.watched()) score += 0.35;
        if (tactic == Tactic.RUSH && reward <= 0 && end > 4) score -= 0.34;
        if (tactic != Tactic.RUSH && tactic != Tactic.FEINT) score -= 0.22 * exposure;
        if (!sawTarget && trail.age(now) > 50) score -= 0.18;
        if (stuck) score -= 0.36;
        policy.observe(state, tactic, score, next, settings.depth());
    }

    void finish(Location here, int now, double outcome) { settle(here, now, Policy.END, outcome); }

    void hurt(int now, double damage, boolean attacked) {
        door.cancel();
        frozenUntil = now;
        recoilUntil = now + 5;
        if (!attacked) return;
        provokedUntil = now + 145;
        reward -= Math.min(1.0, damage / 8);
        until = Math.min(until, now + 7);
    }

    void strike(int now, boolean landed) {
        reward += landed ? 1.45 : -0.52;
        recover(now);
        if (landed) quietUntil = now + 24;
    }

    void recover(int now) {
        quietUntil = now + 13;
        until = Math.min(until, now + 3);
    }

    void blocked(int now) {
        stuck = true;
        until = Math.min(until, now + 6);
    }

    Tactic tactic() { return tactic; }
    boolean searching() { return searching; }
    DoorEncounter door() { return door; }
    int side() { return side; }
    int elapsed(int now) { return now - since; }
    Location ambush() { return ambush.clone(); }
    Vector approachFacing() { return tactic == Tactic.LURE ? lureFacing.clone() : trail.facing(); }
    boolean recoiling(int now) { return now < recoilUntil; }
    boolean canAttack(int now) { return (now >= opening || now < provokedUntil) && now >= quietUntil; }
    boolean charging(int now) { return tactic == Tactic.RUSH && elapsed(now) >= 9; }
    boolean paused(int now) {
        return door.active() || now < recoilUntil || now < quietUntil || now < frozenUntil
                || (tactic == Tactic.RUSH && !charging(now));
    }
}
