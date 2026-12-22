package dev.afterstep;

import com.destroystokyo.paper.entity.Pathfinder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.entity.Husk;
import org.bukkit.util.Vector;

/** Only walking paths move the body. Every native path search spends a shared tick permit. */
final class Navigation {
    private record Option(Location spot, double cost) {}
    private final Husk body;
    private final Pathfinder path;
    private final Trail trail;
    private final Director brain;
    private final double speed;
    private int nextPath, checkedAt, failures, searchStep, clueTick = -1, nextSearch, searchSide;
    private Location lastCheck, destination, search;
    private boolean walking, hadSight, diverted;
    private double lastPace;

    Navigation(Husk body, Trail trail, Director brain, double speed) {
        this.body = body;
        this.trail = trail;
        this.brain = brain;
        this.speed = speed;
        path = body.getPathfinder();
        path.setCanFloat(true);
        path.setCanOpenDoors(false);
        path.setCanPassDoors(true);
    }

    void tick(Location here, int now, boolean halt, PathBudget paths) {
        Tactic move = brain.tactic();
        boolean fresh = brain.elapsed(now) == 0 || hadSight != trail.visible() || diverted != trail.diverted(now);
        hadSight = trail.visible();
        diverted = trail.diverted(now);
        if (halt || brain.paused(now) || fresh) {
            stop();
            failures = nextPath = 0;
            if (halt || brain.paused(now)) return;
        }
        if (now < nextPath && (hadSight || clueTick == trail.lastClue())) return;
        if (!hadSight && clueTick != trail.lastClue() && walking) stop();
        if (!paths.available()) {
            nextPath = now + 1;
            return;
        }
        boolean rushing = brain.charging(now);
        nextPath = now + (rushing ? 6 : ThreadLocalRandom.current().nextInt(10, 16));
        Location clue = trail.guess(now, 0);
        double range = here.distance(clue);
        boolean circling = hadSight && !brain.canAttack(now) && range < 7;
        boolean close = hadSight && range < 5 && brain.canAttack(now) && move != Tactic.FEINT && move != Tactic.FADE;
        boolean searching = brain.searching();
        boolean revealing = move == Tactic.PEEK && peeking(now);
        boolean hidden = !searching && !rushing && !close && move != Tactic.INTERCEPT && !revealing;
        if (clueTick != trail.lastClue()) {
            clueTick = trail.lastClue();
            searchStep = 0;
            searchSide = brain.side();
            search = null;
        }
        Location goal;
        if (circling) {
            Vector outward = Terrain.turn(Terrain.toward(clue, here), brain.side() * 0.52);
            goal = clue.clone().add(outward.multiply(7.6));
            hidden = true;
        } else if (close) goal = clue;
        else if (searching) goal = searchGoal(here, clue, now, range);
        else goal = goal(here, clue, now, range);
        if (goal.distanceSquared(here) < (hidden ? 3.1 : 0.48)) {
            stop();
            failures = 0;
            nextPath = now + 6;
            return;
        }
        if (walking && lastCheck != null && now - checkedAt >= 22) {
            if (lastCheck.distanceSquared(here) < 0.38) failures++;
            else failures = 0;
            lastCheck = here.clone();
            checkedAt = now;
        }
        if (failures >= 4) {
            brain.blocked(now);
            stop();
            failures = 0;
            nextSearch = now;
            return;
        }
        if (failures >= 2) {
            Vector away = Terrain.turn(Terrain.toward(here, goal), brain.side() * (failures == 2 ? 1.22 : -1.46));
            goal = here.clone().add(away.multiply(4));
            nextPath = now + 14;
        }
        double pace = close ? 1.23 : switch (move) {
            case RUSH -> 1.51;
            case INTERCEPT -> 1.22;
            case FEINT -> 1.15;
            case FADE -> brain.patient() ? 0.92 : 1.16;
            case PEEK -> revealing ? 0.72 : 0.95;
            case HOOK_LEFT, HOOK_RIGHT -> 1.08;
            case LURE -> 0.89;
            case AMBUSH -> 0.94;
            case SHADOW -> range > 14 ? 1.04 : 0.66;
        };
        if (rushing) pace = 1.51;
        if (searching && !diverted) pace = 0.83;
        if (walking && path.hasPath() && failures == 0 && lastPace == pace && goal.distanceSquared(destination) < 0.85) return;
        if (route(here, clue, goal, hidden, speed * pace, paths)) {
            if (lastCheck == null) {
                lastCheck = here.clone();
                checkedAt = now;
            }
            destination = goal;
            lastPace = pace;
            walking = true;
        } else {
            failures++;
            stop();
            if (searching) nextSearch = now;
        }
    }

    // Visit the clue first, then likely exits. Keep the same sweep direction across tactic changes.
    private Location searchGoal(Location here, Location clue, int now, double range) {
        if (search == null && range > 2.8 && failures < 2) return clue;
        if (search != null && search.distanceSquared(here) >= 2 && now < nextSearch) return search.clone();
        Routes.Hint hint = trail.route(now);
        Vector direction = Terrain.flat(trail.travel().add(hint.offset(1.9)));
        Location best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        double radius = Math.min(10, 3.4 + searchStep * 1.12);
        for (int i = 0; i < 5; i++) {
            double turn = (searchStep * 2.39996 + (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * 0.77) * searchSide;
            Location probe = clue.clone().add(Terrain.turn(direction, turn).multiply(radius));
            Location option = Terrain.floor(probe, 2, 3);
            if (option == null || option.distanceSquared(here) < 3 || (search != null && option.distanceSquared(search) < 5)) continue;
            double cost = i * 0.72 + here.distance(option) * 0.08;
            if (!Terrain.clear(clue.clone().add(0, 1.3, 0), option.clone().add(0, 1.3, 0))) cost += 1.1 - 3.1 * hint.cover();
            if (cost < bestCost) {
                best = option;
                bestCost = cost;
            }
        }
        searchStep++;
        nextSearch = now + (best == null ? 18 : 58);
        search = best == null ? clue.clone() : best;
        return search.clone();
    }

    private boolean peeking(int now) {
        int phase = brain.elapsed(now) - (brain.patient() ? 36 : 23);
        return phase >= 0 && phase < 23 && trail.stareTicks() < 7;
    }

    private Location goal(Location here, Location clue, int now, double range) {
        int side = brain.side();
        Vector facing = brain.approachFacing();
        int elapsed = brain.elapsed(now);
        return switch (brain.tactic()) {
            case SHADOW -> clue.clone().add(Terrain.turn(facing, Math.PI + 0.38 * side).multiply(brain.patient() ? 8.4 : 6.5));
            case INTERCEPT -> trail.guess(now, (int) Math.clamp(range * 1.8, 5, 31))
                    .add(trail.route(now).offset(Math.min(4, range * 0.28)));
            case HOOK_LEFT, HOOK_RIGHT, LURE -> {
                double stage = Math.clamp(elapsed / (brain.patient() ? 73.0 : 52.0), 0, 1);
                double radius = (1 - stage) * 6.7 + (brain.canAttack(now) ? 1.1 : 4.5);
                yield trail.guess(now, 11).add(Terrain.turn(facing, side * (1.28 + stage * 1.45)).multiply(radius));
            }
            case FEINT -> elapsed < 30 ? here.clone().add(Terrain.turn(Terrain.toward(clue, here), 0.6 * side).multiply(5))
                    : clue.clone().add(Terrain.turn(facing, side * 2.2).multiply(3.7));
            case RUSH -> trail.guess(now, range < 6 ? 1 : 6);
            case AMBUSH -> brain.ambush();
            case FADE -> {
                Vector away = Terrain.toward(clue, here);
                double angle = elapsed < 26 ? 0.5 : 1.11;
                yield clue.clone().add(Terrain.turn(away, side * angle).multiply(brain.patient() ? 12.4 : 9.7));
            }
            case PEEK -> {
                // Move out laterally from cover, then duck back when caught looking.
                Vector out = Terrain.toward(clue, here);
                double lateral = peeking(now) ? -2.3 : 1.8;
                yield clue.clone().add(out.clone().multiply(Math.clamp(range, 6, 11)))
                        .add(Terrain.turn(out, side * Math.PI / 2).multiply(lateral));
            }
        };
    }

    private boolean route(Location here, Location clue, Location goal, boolean hide, double pace, PathBudget paths) {
        var options = new ArrayList<Option>(8);
        // Rate cheap local probes first. An obstructed first choice rotates out on a retry.
        for (int i = 0; i < (hide ? 8 : 5); i++) {
            double angle = 2.39996 * i + brain.side();
            double r = i == 0 ? 0 : (hide ? 1.5 : 0.65) + 0.34 * i;
            Location spot = Terrain.floor(goal.clone().add(Math.cos(angle) * r, 0, Math.sin(angle) * r), 2, 4);
            if (spot == null || here.distanceSquared(spot) < 0.3) continue;
            double cost = spot.distance(goal) + 0.12 * spot.distance(here);
            if (hide) {
                cost += 0.23 * spot.getBlock().getLightLevel();
                cost += 1.4 * trail.facing().dot(Terrain.toward(clue, spot));
                if (Terrain.clear(clue.clone().add(0, 1.55, 0), spot.clone().add(0, 1.7, 0))) cost += 2.0;
            }
            options.add(new Option(spot, cost));
            if (!hide && i == 0 && failures == 0) break;
        }
        options.sort(Comparator.comparingDouble(Option::cost));
        int offset = failures == 1 && options.size() > 1 ? 1 : 0;
        for (int i = 0; i < Math.min(2, options.size()) && paths.acquire(); i++) {
            Location point = options.get((i + offset) % options.size()).spot();
            Pathfinder.PathResult route = path.findPath(point);
            if (!body.isValid() || body.getWorld() != here.getWorld()) return false;
            if (route == null) continue;
            Location end = route.getFinalPoint();
            if (end == null || end.getWorld() != here.getWorld()) continue;
            if (!route.canReachFinalPoint() && (end.distanceSquared(here) < 1.5
                    || end.distanceSquared(point) >= here.distanceSquared(point))) continue;
            if (path.moveTo(route, pace)) return true;
        }
        return false;
    }

    Location searchFocus() {
        return brain.searching() && search != null && clueTick == trail.lastClue() ? search.clone() : null;
    }

    private void stop() {
        if (body.isValid() && (walking || path.hasPath())) path.stopPathfinding();
        walking = false;
        destination = lastCheck = null;
    }
}
