package dev.afterstep;

import org.bukkit.Location;
import org.bukkit.util.Vector;

/** A single look around a corner. The same two spots are used on the way out and back. */
final class Vantage {
    private Location hidden, edge;
    private boolean exposed, done;
    private int atCover = -1, reveal;

    void reset() {
        hidden = edge = null;
        exposed = done = false;
        atCover = -1;
    }

    void prepare(Location here, Location clue, int side) {
        reset();
        Vector toward = Terrain.toward(here, clue);
        Vector across = Terrain.turn(toward, side * Math.PI / 2);
        Location eye = clue.clone().add(0, 1.55, 0);
        // Probe two short strips across the approach for the boundary of an occluder. Neither
        // this nor the fallback performs a native path query. Navigation still owns that budget.
        for (int row = 0; row < 2; row++) {
            Location root = here.clone().add(toward.clone().multiply(row * 2.4));
            Location previous = null;
            boolean clear = false;
            for (int step = 0; step < 6; step++) {
                Location probe = root.clone().add(across.clone().multiply(3.5 - 1.4 * step));
                Location candidate = Terrain.floor(probe, 1, 1);
                if (candidate == null || candidate.distanceSquared(clue) < 24) {
                    previous = null;
                    continue;
                }
                boolean visible = Terrain.clear(eye, candidate.clone().add(0, 1.8, 0));
                if (previous != null && visible != clear && Terrain.stepClear(previous, candidate)
                        && Terrain.clear(previous.clone().add(0, 1.1, 0), candidate.clone().add(0, 1.1, 0))) {
                    hidden = visible ? previous : candidate;
                    edge = visible ? candidate : previous;
                    return;
                }
                previous = candidate;
                clear = visible;
            }
        }
        // In open terrain make a short lateral probe. Fixed anchors prevent drifting in circles.
        hidden = here.clone().add(across.clone().multiply(1.6));
        edge = here.clone().subtract(across.multiply(1.35));
    }

    boolean exposed() { return exposed; }
    Location goal(Location here, int now, boolean patient, int stare) {
        if (hidden == null) return here.clone();
        if (atCover < 0 && here.distanceSquared(hidden) < 3.2) atCover = now;
        if (!done && !exposed && atCover >= 0 && now - atCover >= (patient ? 15 : 7)) {
            exposed = true;
            reveal = now;
        }
        if (exposed && (stare >= 6 || now - reveal >= 24)) {
            done = true;
            exposed = false;
        }
        return (exposed ? edge : hidden).clone();
    }
}
