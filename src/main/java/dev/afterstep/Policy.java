package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.BitSet;

/** Per-player Dyna-style learner. Only real experience may change the model or the learning rate. */
final class Policy {
    private static final Tactic[] MOVES = Tactic.values();
    // Three ranges, four kinds of contact, two light levels, plus an absorbing terminal state.
    static final int END = 3 * 4 * 2;
    private static final double DISCOUNT = 0.76;
    private static final double LIMIT = 6;
    private final Cell[] table = new Cell[END * MOVES.length];
    // Ephemeral replacing traces. An escape can penalize its setup even if untried moves
    // keep the maximum value of the ending context at zero.
    private final int[] recent = new int[6];
    private int history;
    private int decisions;
    private int replays;

    static int context(double range, boolean visible, boolean watched, boolean moving, boolean dark) {
        int band = range < 5 ? 0 : range < 13 ? 1 : 2;
        int contact = !visible ? 0 : watched ? 1 : moving ? 2 : 3;
        return (band * 4 + contact) * 2 + (dark ? 1 : 0);
    }

    private static int index(int state, Tactic move) {
        return state * MOVES.length + move.ordinal();
    }

    double value(int state, Tactic move) {
        Cell cell = table[index(state, move)];
        return cell == null ? 0 : cell.q;
    }

    int samples(int state, Tactic move) {
        Cell cell = table[index(state, move)];
        return cell == null ? 0 : cell.samples;
    }

    int decisions() { return decisions; }
    int replays() { return replays; }

    String strongest() {
        double best = 0;
        String result = "still observing";
        for (Tactic move : MOVES) {
            double sum = 0;
            int weight = 4;
            for (int s = 0; s < END; s++) {
                int evidence = Math.min(16, samples(s, move));
                sum += value(s, move) * evidence;
                weight += evidence;
            }
            if (weight > 5 && sum / weight > best) {
                best = sum / weight;
                result = move.label();
            }
        }
        return result;
    }

    private double best(int state) {
        if (state == END) return 0;
        double v = -LIMIT;
        for (Tactic move : MOVES) v = Math.max(v, value(state, move));
        return v;
    }

    void observe(int state, Tactic move, double reward, int next, int depth) {
        int i = index(state, move);
        Cell cell = table[i];
        if (cell == null) table[i] = cell = new Cell();
        decisions = increment(decisions);
        double old = best(state);
        reward = Math.clamp(reward, -2.5, 2.5);
        double error = Math.clamp(reward + DISCOUNT * best(next), -LIMIT, LIMIT) - cell.q;
        // Stable errors of the same sign speed adaptation. Oscillating ones slow it down.
        double agreement = Math.tanh(error) * cell.trend;
        cell.rate = Math.clamp(cell.rate * Math.exp(0.35 * agreement) + 0.008 * (0.25 - cell.rate), 0.09, 0.55);
        cell.trend = 0.64 * cell.trend + 0.36 * Math.tanh(error);
        cell.q = Math.clamp(cell.q + cell.rate * error, -LIMIT, LIMIT);
        cell.record(reward, next);
        if (depth == 0) return;
        BitSet touched = new BitSet(table.length);
        touched.set(i);
        BitSet traced = (BitSet) touched.clone();
        double trace = 0.38;
        int budget = 18;
        for (int j = 0; j < Math.min(depth, history); j++) {
            int previous = recent[j];
            if (!traced.get(previous)) {
                Cell earlier = table[previous];
                double update = earlier.rate * trace * Math.clamp(error, -1.5, 1.5);
                earlier.q = Math.clamp(earlier.q + update, -LIMIT, LIMIT);
                traced.set(previous);
                budget--;
            }
            trace *= 0.54;
        }
        if (Math.abs(best(state) - old) >= 0.005) propagate(state, depth, touched, budget);
        if (next == END) history = 0;
        else {
            System.arraycopy(recent, 0, recent, 1, Math.min(history, recent.length - 1));
            recent[0] = i;
            history = Math.min(history + 1, recent.length);
        }
    }

    // Back up the two most surprising predecessors at each level. No simulated visit is
    // counted as new evidence. A shared budget and visited set bound cycles and fan-out.
    private int propagate(int changed, int depth, BitSet touched, int budget) {
        if (depth == 0 || budget == 0) return budget;
        for (int branch = 0; branch < 2 && budget > 0; branch++) {
            int winner = -1;
            double priority = 0.012;
            double correction = 0;
            for (int i = 0; i < table.length; i++) {
                Cell c = table[i];
                if (c == null || c.count[changed] == 0 || touched.get(i)) continue;
                double target = c.mean;
                for (int n = 0; n < END; n++) {
                    if (c.count[n] != 0) target += DISCOUNT * c.count[n] * best(n) / c.total;
                }
                double delta = Math.clamp(target, -LIMIT, LIMIT) - c.q;
                double importance = Math.abs(delta) * c.count[changed] / (c.total + 2.0);
                if (importance > priority) {
                    winner = i;
                    priority = importance;
                    correction = delta;
                }
            }
            if (winner < 0) break;
            touched.set(winner);
            int previous = winner / MOVES.length;
            double old = best(previous);
            Cell c = table[winner];
            c.q = Math.clamp(c.q + 0.42 * c.rate * correction, -LIMIT, LIMIT);
            replays = increment(replays);
            budget--;
            if (Math.abs(best(previous) - old) > 0.005) {
                budget = propagate(previous, depth - 1, touched, budget);
            }
        }
        return budget;
    }

    private static final class Cell {
        double q, mean, trend;
        double rate = 0.33;
        int samples, total;
        final int[] count = new int[END + 1];

        void record(double reward, int next) {
            samples = increment(samples);
            if (total >= 48) {
                total = 0;
                for (int i = 0; i < count.length; i++) total += (count[i] /= 2);
            }
            count[next]++;
            total++;
            mean += (reward - mean) / total;
        }
    }

    static int increment(int n) { return n < Integer.MAX_VALUE ? n + 1 : n; }

    void write(DataOutput out) throws IOException {
        out.writeInt(decisions);
        out.writeInt(replays);
        for (Cell c : table) {
            out.writeBoolean(c != null);
            if (c == null) continue;
            out.writeInt(c.samples);
            out.writeFloat((float) c.q);
            out.writeFloat((float) c.mean);
            out.writeFloat((float) c.trend);
            out.writeFloat((float) c.rate);
            for (int n : c.count) out.writeByte(n);
        }
    }

    void read(DataInput in) throws IOException {
        decisions = Memory.nonnegative(in.readInt());
        replays = Memory.nonnegative(in.readInt());
        for (int i = 0; i < table.length; i++) {
            int present = in.readUnsignedByte();
            if (present == 0) continue;
            if (present != 1) throw new IOException("Invalid policy marker");
            Cell c = table[i] = new Cell();
            c.samples = Memory.nonnegative(in.readInt());
            c.q = Memory.bounded(in.readFloat(), -LIMIT, LIMIT);
            c.mean = Memory.bounded(in.readFloat(), -2.5, 2.5);
            c.trend = Memory.bounded(in.readFloat(), -1, 1);
            c.rate = Memory.bounded(in.readFloat(), 0.08, 0.56);
            for (int j = 0; j < c.count.length; j++) c.total += (c.count[j] = in.readUnsignedByte());
            if (c.total < 1 || c.total > 48 || c.samples < c.total) throw new IOException("Invalid experience counts");
        }
    }
}
