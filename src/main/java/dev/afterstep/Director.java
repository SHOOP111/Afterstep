package dev.afterstep;

import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Chooses commitments lasting seconds. The navigator and the pose controller react more frequently. */
final class Director {
    private final Settings settings;
    private final Memory memory;
    private final Suspense suspense;
    private final Reaction.Window reaction = new Reaction.Window();
    private final double[] scores = new double[Tactic.ALL.length];
    private final Policy policy;
    private final Trail trail;
    private final Echoes echoes;
    private final DoorEncounter door = new DoorEncounter();
    private final int opening;
    private final int[] lastUse = new int[Tactic.values().length];
    private Tactic tactic;
    private int state, since, until, side, style, quietUntil, provokedUntil, recoilUntil, frozenUntil, nextFreeze;
    private int rushReady, lureReady, watchedTicks, nextPrediction;
    private double initialDistance, initialAlignment, reward, stamina = 1;
    private boolean sawTarget, startedWatched, fooled, stuck, hadSight, searching;
    private boolean hurt, interrupted, withdrew;
    private Episodes.Event incident;
    private double pursuit, caution;
    private Location lure, ambush;
    private Vector lureFacing;

    Director(Settings settings, Memory memory, Trail trail, Echoes echoes) {
        this.settings = settings;
        this.memory = memory;
        this.policy = memory.policy;
        this.suspense = memory.suspense;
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
        pursuit *= 0.996;
        caution *= 0.995;
        if (!trail.visible()) {
            reaction.clear();
            if (hadSight) memory.plans.lostSight(settings.learning());
            if (tactic == Tactic.FADE && hadSight && now - since >= 10) withdrew = true;
        } else if (trail.freshSight(now) && reaction.active()) {
            reaction.see(trail.sight(), trail.facing(), watched, now);
        }
        boolean listen = settings.knock() && tactic != null && !trail.visible() && trail.age(now) <= 85
                && range < 12 && tactic != Tactic.RUSH && !recoiling(now) && now >= quietUntil;
        if (door.tick(here, clue, now, listen, echoes)) {
            suspense.cancel();
            hadSight = false;
            until++;
            return;
        }
        // An uninterrupted cold trail is one investigation. Repeated timeouts would train
        // the same forced decision over and over and displace the choices that actually lost sight.
        if (!trail.visible() && (trail.age(now) >= 42 || trail.diverted(now))) {
            suspense.cancel();
            if (!searching) {
                settle(here, now, context, 0);
                memory.plans.reset();
                memory.episodes.interrupt();
                start(new Playbook.Choice(Tactic.INTERCEPT, ThreadLocalRandom.current().nextInt(4)), here, clue, now, context);
                searching = true;
            }
            hadSight = false;
            return;
        }
        boolean recovered = searching;
        boolean perform = !recovered && !interrupted && tactic != null && tactic != Tactic.RUSH
                && tactic != Tactic.LURE && tactic != Tactic.FADE && tactic != Tactic.FEINT
                && !recoiling(now) && now >= quietUntil && now > provokedUntil && !stuck
                && trail.stareTicks() < 42 && (suspense.holding() || until - now > 12);
        suspense.tick(here, trail, now, range, perform, settings, echoes);
        if (suspense.holding()) until++;
        if (watched) watchedTicks++;
        if (trail.visible()) sawTarget = true;
        if (tactic == Tactic.LURE && !fooled && now - since >= 6 && reaction.active() && trail.freshSight(now)
                && initialAlignment < 0.45 && trail.facing().dot(Terrain.toward(clue, lure)) > 0.86) {
            fooled = true;
            reward += 0.56;
            incident = Episodes.Event.DECOY;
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
        Reaction expected = memory.plans.expected();
        boolean opportunity = expected != Reaction.UNKNOWN && expected == response(now) && now - since >= 20;
        if (suspense.holding() || (tactic != null && now < until && !broken && !found && !staredDown
                && !recovered && !opportunity && !interrupted)) return;
        if (tactic != null) settle(here, now, context, recovered && trail.visible() ? 0.32 : 0);
        searching = false;
        Playbook.Choice next = choose(now, context, range, watched, moving);
        start(next, here, clue, now, context);
    }

    private Reaction response(int now) {
        return fooled ? Reaction.BAITED : reaction.result(trail.moving(now));
    }

    private Playbook.Choice choose(int now, int context, double range, boolean watched, boolean moving) {
        var random = ThreadLocalRandom.current();
        boolean experiment = settings.learning() && random.nextDouble() < memory.adaptation.explore(settings.exploration());
        double pressure = Math.clamp((now - opening) / 530.0, 0, 1);
        boolean angry = now < provokedUntil;
        Routes.Hint route = trail.route(now);
        double hesitation = Math.min(1, caution + suspense.attention() * 0.35);
        double best = -Double.MAX_VALUE;
        Tactic choice = Tactic.INTERCEPT;
        java.util.Arrays.fill(scores, Double.NEGATIVE_INFINITY);
        for (Tactic move : Tactic.ALL) {
            if (move == Tactic.RUSH && (!canAttack(now) || stamina < 0.52 || now < rushReady
                    || trail.age(now) > 16 || range > 25)) continue;
            if (move == Tactic.LURE && (!echoes.canCopy() || now < lureReady || range < 4 || range > 19
                    || trail.age(now) > 20)) continue;
            if (move == Tactic.AMBUSH && (range > 15 || watched)) continue;
            if (move == Tactic.FEINT && (range > 11 || !trail.visible())) continue;
            if (move == Tactic.FADE && (!trail.visible() || range < 4 || range >= 13 || angry)) continue;
            if (move == Tactic.PEEK && (range < 5 || range > 18 || trail.age(now) > 18 || angry)) continue;
            double prior = switch (move) {
                case SHADOW -> 0.62 + (now < opening ? 0.5 : 0) - pressure - (watched ? 0.5 : 0)
                        + suspense.attention() * 0.53;
                case HOOK_LEFT, HOOK_RIGHT -> 0.55 + (trail.peripheral() ? 0.24 : 0) - (range > 17 ? 0.4 : 0)
                        + route.defense() * 0.78;
                case INTERCEPT -> 0.32 + (moving ? 0.55 : 0) + (range > 16 ? 0.65 : 0)
                        + (!trail.visible() ? 0.45 : 0) + pressure * 0.4 + pursuit * 0.42 + route.confidence() * 0.53;
                case LURE -> 0.54 + (watched ? 0.45 : 0) + (now < opening ? 0.25 : 0)
                        + memory.adaptation.likelihood(move, Reaction.BAITED) * 0.56;
                case FEINT -> watched ? 1.06 - 0.54 * pressure : -0.32;
                case RUSH -> 0.28 + 1.12 * pressure + (range < 9 ? 0.51 : 0) + (angry ? 0.86 : 0)
                        + (trail.stareTicks() >= 42 ? 1.3 : 0) - route.defense() * 0.82 - hesitation * 0.35;
                case AMBUSH -> 0.59 + (trail.dark() ? 0.23 : 0) - (angry ? 0.4 : 0) + route.cover() * 0.84;
                case FADE -> 0.22 + (watched ? 0.55 : 0) + hesitation * 0.83 - pressure * 0.52;
                case PEEK -> 0.46 + (now < opening ? 0.41 : 0) + route.cover() * 0.5 + hesitation * 0.32 - pressure * 0.4;
            };
            // Learned preferences are soft. Evidence, endurance and the opening still constrain them.
            double q = 1.3 * Math.tanh(policy.value(context, move) * 0.9);
            double curiosity = 0.18 / Math.sqrt(1.0 + policy.samples(context, move));
            double repeat = Math.max(0, 1 - (now - lastUse[move.ordinal()]) / 205.0);
            scores[move.ordinal()] = prior + q + curiosity + 0.67 * memory.episodes.recall(context, move)
                    + memory.adaptation.responsiveness(move) * (now < opening ? 0.47 : 0.18)
                    - repeat * 0.7 + random.nextDouble(-0.34, 0.34);
            double score = experiment ? random.nextDouble() : scores[move.ordinal()];
            if (score > best) {
                choice = move;
                best = score;
            }
        }
        if (settings.strategies() && trail.visible()) {
            Playbook.Choice planned = memory.plans.select(context, scores, policy, memory.adaptation,
                    experiment, settings.learning(), echoes.canCopy(), random);
            if (planned != null) return planned;
        }
        return new Playbook.Choice(choice, random.nextInt(4));
    }

    private void start(Playbook.Choice choice, Location here, Location clue, int now, int context) {
        var random = ThreadLocalRandom.current();
        Tactic move = choice.move();
        style = choice.style();
        tactic = move;
        since = now;
        lastUse[move.ordinal()] = now;
        state = context;
        side = switch (move) {
            case HOOK_LEFT -> -1;
            case HOOK_RIGHT -> 1;
            default -> (style & 1) == 0 ? -1 : 1;
        };
        initialDistance = here.distance(clue);
        sawTarget = trail.visible();
        startedWatched = trail.watched();
        watchedTicks = 0;
        reward = 0;
        fooled = stuck = false;
        hurt = interrupted = withdrew = false;
        incident = null;
        reaction.clear();
        if (sawTarget) reaction.begin(here, trail.sight(), trail.facing(), startedWatched, trail.moving(now), now);
        until = now + switch (move) {
            case RUSH -> random.nextInt(50, 86);
            case SHADOW, AMBUSH -> random.nextInt(70, 116);
            case LURE -> random.nextInt(66, 90);
            case FEINT -> random.nextInt(42, 65);
            case FADE -> random.nextInt(43, 69);
            case PEEK -> random.nextInt(62, 97);
            default -> random.nextInt(40, 75);
        };
        if (patient() && move != Tactic.RUSH) until += 13;
        if (move == Tactic.LURE) {
            // Keep flanking the original side even if the player turns toward the sound.
            lureFacing = trail.facing();
            Vector walk = Terrain.turn(lureFacing, -side * 1.9);
            lure = clue.clone().add(walk.clone().multiply(patient() ? 6.7 : 4.9));
            initialAlignment = trail.facing().dot(Terrain.toward(clue, lure));
            echoes.lure(lure, walk, now);
            lureReady = now + random.nextInt(240, 420);
        } else if (move == Tactic.RUSH) {
            echoes.charge(here);
            frozenUntil = now;
            rushReady = until + random.nextInt(54, 100);
        } else if (move == Tactic.AMBUSH) {
            Routes.Hint route = trail.route(now);
            ambush = trail.guess(now, 24).add(route.offset(4.5))
                    .add(Terrain.turn(trail.facing(), side * 1.85).multiply(patient() ? 4.2 : 2.8));
        }
    }

    private void settle(Location here, int now, int next, double outcome) {
        if (tactic == null || interrupted) return;
        boolean learn = settings.learning();
        Reaction observed = response(now);
        if (observed == Reaction.RETREAT) pursuit = Math.min(1, pursuit + 0.69);
        if (observed == Reaction.ADVANCE) caution = Math.min(1, caution + 0.56);
        double end = here.distance(trail.guess(now, 0));
        double progress = Math.clamp((initialDistance - end) / 9, -0.6, 0.6);
        double exposure = (double) watchedTicks / Math.max(1, now - since);
        double score = reward + outcome - 0.08;
        if (sawTarget) score += progress * (tactic == Tactic.FEINT || tactic == Tactic.FADE ? 0.18 : 0.71);
        if (tactic == Tactic.FADE && withdrew) score += 0.27;
        if (observed == Reaction.GLANCE || observed == Reaction.HESITATE) {
            if (incident == null) incident = Episodes.Event.REACTION;
            score += 0.16;
        }
        if (sawTarget && trail.visible() && !trail.peripheral() && end < 6) score += 0.33;
        if (tactic == Tactic.FEINT && startedWatched && trail.visible() && !trail.watched()) score += 0.35;
        if (tactic == Tactic.RUSH && reward <= 0 && end > 4) score -= 0.34;
        if (tactic != Tactic.RUSH && tactic != Tactic.FEINT) score -= 0.22 * exposure;
        if (!sawTarget && trail.age(now) > 50) score -= 0.18;
        if (stuck) score -= 0.36;
        if (learn) {
            policy.observe(state, tactic, score, next, settings.depth(), memory.adaptation.plasticity());
        }
        boolean terminal = next == Policy.END;
        if (terminal) incident = outcome > 0 ? Episodes.Event.CAUGHT
                : outcome < -1 ? Episodes.Event.SLAIN : Episodes.Event.ESCAPED;
        if (searching) {
            if (terminal) memory.episodes.observe(state, tactic, Reaction.UNKNOWN, incident, score, learn);
            memory.episodes.interrupt();
            return;
        }
        if (settings.strategies()) memory.plans.observe(state, tactic, style, observed, score, terminal,
                hurt || stuck || !trail.visible(), learn, memory.adaptation.plasticity());
        memory.episodes.observe(state, tactic, observed, incident, score, learn);
        if (learn) memory.adaptation.observe(tactic, observed, score);
    }

    void finish(Location here, int now, double outcome) { settle(here, now, Policy.END, outcome); }

    void interrupt(int now) {
        interrupted = true;
        searching = false;
        until = now;
        door.cancel();
        suspense.cancel();
        reaction.clear();
        memory.plans.reset();
        memory.episodes.interrupt();
        policy.interrupt();
    }

    void hurt(int now, double damage, boolean attacked) {
        door.cancel();
        suspense.cancel();
        frozenUntil = now;
        recoilUntil = now + 5;
        if (!attacked) return;
        trail.defended(now);
        incident = Episodes.Event.HURT;
        hurt = true;
        caution = Math.min(1, caution + 0.59);
        provokedUntil = now + 145;
        reward -= Math.min(1.0, damage / 8);
        until = Math.min(until, now + 7);
    }

    void strike(int now, boolean landed) {
        incident = landed ? Episodes.Event.HIT : Episodes.Event.MISS;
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
        if (incident == null) incident = Episodes.Event.BLOCKED;
        until = Math.min(until, now + 6);
    }

    Tactic tactic() { return tactic; }
    Suspense suspense() { return suspense; }
    boolean patient() { return (style & 2) != 0; }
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
        return door.active() || suspense.holding() || now < recoilUntil || now < quietUntil || now < frozenUntil
                || (tactic == Tactic.RUSH && !charging(now));
    }
}
