package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;
import org.bukkit.Location;

/** Space out brief, interruptible performances. A response requires a continuous visual track. */
final class Suspense {
    enum Cue { STILL, MIRROR, EXHALE, SCRAPE, RECEDING }
    private static final Cue[] CUES = Cue.values();
    private final int[] trials = new int[2 * CUES.length];
    private final double[] effect = new double[trials.length];
    private final Reaction.Window window = new Reaction.Window();
    private int next = 75, started, hush, last = -1, performed, index;
    private Cue cue;
    private double pitch, previousPitch, attention;

    int performances() { return performed; }
    double attention() { return attention; }
    boolean holding() { return cue != null; }
    boolean quiet(int now) { return now < hush; }
    double mirror() { return cue == Cue.MIRROR ? pitch : 0; }
    double gesture(int now) {
        if (cue == null) return 0;
        return Math.clamp(Math.min((now - started) / 7.0, (29 - (now - started)) / 9.0), 0, 1);
    }
    String label() {
        if (cue == null) return "listening";
        return label(cue);
    }

    String preference() {
        int best = -1;
        double score = 0;
        for (int i = 0; i < trials.length; i++) {
            if (trials[i] < 3) continue;
            double merit = effect[i] * trials[i] / (trials[i] + 3.0);
            if (merit > score) { score = merit; best = i; }
        }
        if (best < 0) return "Still observing scare responses.";
        return "Strongest observed response · " + label(CUES[best % CUES.length])
                + (best >= CUES.length ? " while watched" : " while unwatched") + " · " + trials[best] + " observations";
    }

    private String label(Cue cue) {
        return switch (cue) {
            case STILL -> "holding still";
            case MIRROR -> "imitating your gaze";
            case EXHALE -> "breathing";
            case SCRAPE -> "scraping the ground";
            case RECEDING -> "throwing its footsteps";
        };
    }

    void cancel() {
        cue = null;
        window.clear();
        hush = 0;
    }

    void tick(Location here, Trail trail, int now, double distance, boolean allow, Settings settings, Echoes echoes) {
        attention *= 0.995;
        if (!allow || !settings.suspense() || !trail.visible() || distance < 5 || distance > 15) {
            if (cue != null) cancel();
            return;
        }
        if (!trail.freshSight(now)) return;
        var random = ThreadLocalRandom.current();
        if (cue == null) {
            if (now < next || (now < 180 && distance < 7)) return;
            boolean watched = trail.watched();
            cue = choose(watched, settings.volume() > 0, echoes.canCopy(), random);
            index = slot(cue, watched);
            last = cue.ordinal();
            started = now;
            next = now + random.nextInt(150, 271) + (int) (attention * 105);
            hush = now + 60;
            previousPitch = trail.observedPitch();
            pitch = 0;
            window.begin(here, trail.sight(), trail.facing(), watched, trail.moving(now), now);
            echoes.perform(cue, here, Terrain.toward(trail.sight(), here), now);
            return;
        }
        window.see(trail.sight(), trail.facing(), trail.watched(), now);
        pitch += 0.38 * (Math.clamp(previousPitch, -0.65, 0.65) - pitch);
        previousPitch = trail.observedPitch();
        if (now - started < 27) return;
        Reaction response = window.result(trail.moving(now));
        if (response != Reaction.UNKNOWN) {
            double change = switch (response) {
                case RETREAT -> 1;
                case GLANCE, BAITED -> 0.85;
                case HESITATE -> 0.72;
                case ADVANCE -> 0.28;
                default -> 0;
            };
            attention += 0.72 * (change - attention);
            if (settings.learning()) record(index, change);
        }
        window.clear();
        cue = null;
    }

    static int slot(Cue cue, boolean watched) { return cue.ordinal() + (watched ? CUES.length : 0); }
    void record(int slot, double change) {
        performed = Policy.increment(performed);
        trials[slot] = Policy.increment(trials[slot]);
        effect[slot] += (change - effect[slot]) / Math.min(6, trials[slot]);
    }

    Cue choose(boolean watched, boolean audible, boolean mimic, RandomGenerator random) {
        Cue chosen = Cue.STILL;
        double best = Double.NEGATIVE_INFINITY;
        for (Cue candidate : CUES) {
            if (candidate == Cue.MIRROR && !watched) continue;
            if (candidate == Cue.RECEDING && (!audible || !mimic || watched)) continue;
            if (!audible && candidate != Cue.STILL && candidate != Cue.MIRROR) continue;
            int i = slot(candidate, watched);
            double score = (effect[i] * trials[i] + 0.9) / (trials[i] + 2.0)
                    + 0.55 / Math.sqrt(1.0 + trials[i]) + random.nextDouble(0.25);
            if (candidate.ordinal() == last) score -= 0.58;
            if (candidate == Cue.STILL && !watched) score -= 0.23;
            if (score > best) { chosen = candidate; best = score; }
        }
        return chosen;
    }

    void write(DataOutput out) throws IOException {
        out.writeInt(performed);
        for (int i = 0; i < trials.length; i++) {
            out.writeInt(trials[i]);
            out.writeFloat((float) effect[i]);
        }
    }
    void read(DataInput in) throws IOException {
        performed = Memory.nonnegative(in.readInt());
        long total = 0;
        for (int i = 0; i < trials.length; i++) {
            total += trials[i] = Memory.nonnegative(in.readInt());
            effect[i] = Memory.bounded(in.readFloat(), 0, 1);
        }
        if (Math.min(Integer.MAX_VALUE, total) != performed) throw new IOException("Invalid performance counts");
    }
}
