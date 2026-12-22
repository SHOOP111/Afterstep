package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Locale;

/** Salient decisions, newest first. Remember the setup that preceded an outcome, never a location. */
final class Episodes {
    enum Event { CAUGHT, ESCAPED, SLAIN, HIT, MISS, BLOCKED, HURT, DECOY, REACTION }
    private record Moment(int context, Tactic before, Reaction response, Tactic move, Event event, double reward) {}
    private static final int CAPACITY = 20;
    private final ArrayDeque<Moment> memories = new ArrayDeque<>();
    private Tactic previous;
    private Reaction reaction = Reaction.UNKNOWN;

    void observe(int context, Tactic move, Reaction result, Event event, double score, boolean learn) {
        if (learn && event != null) {
            if (memories.size() == CAPACITY) memories.removeLast();
            memories.addFirst(new Moment(context, previous, reaction, move, event, Math.clamp(score, -2.5, 2.5)));
        }
        previous = move;
        reaction = result;
    }

    void interrupt() { previous = null; reaction = Reaction.UNKNOWN; }
    int size() { return memories.size(); }
    String latest() {
        Moment m = memories.peekFirst();
        if (m == null) return "none yet";
        String setup = m.before == null ? "" : m.before.label() + " / " + m.response.name().toLowerCase(Locale.ROOT) + " → ";
        return setup + m.move.label() + " / " + m.event.name().toLowerCase(Locale.ROOT);
    }

    double recall(int context, Tactic move) {
        double recency = 1, total = 1.5, score = 0;
        for (Moment m : memories) {
            double weight = recency;
            recency *= 0.88;
            if (m.move != move || m.context / 2 % 4 != context / 2 % 4) continue;
            if (m.context / 8 != context / 8) weight *= 0.4;
            if (m.context % 2 != context % 2) weight *= 0.8;
            if (previous != m.before) weight *= 0.3;
            else if (previous != null) weight *= reaction == m.response ? 2 : 0.12;
            score += weight * Math.tanh(m.reward);
            total += weight;
        }
        return score / total;
    }

    void write(DataOutput out) throws IOException {
        out.writeByte(size());
        for (Moment m : memories) {
            out.writeByte(m.context);
            out.writeByte(m.before == null ? 0 : 1 + m.before.ordinal());
            out.writeByte(m.response.ordinal());
            out.writeByte(m.move.ordinal());
            out.writeByte(m.event.ordinal());
            out.writeFloat((float) m.reward);
        }
    }

    void read(DataInput in) throws IOException {
        int n = Memory.index(in, CAPACITY + 1);
        for (int i = 0; i < n; i++) {
            int context = Memory.index(in, Policy.END);
            int before = Memory.index(in, Tactic.ALL.length + 1);
            Reaction response = Reaction.ALL[Memory.index(in, Reaction.ALL.length)];
            Tactic move = Tactic.ALL[Memory.index(in, Tactic.ALL.length)];
            Event event = Event.values()[Memory.index(in, Event.values().length)];
            memories.addLast(new Moment(context, before == 0 ? null : Tactic.ALL[before - 1], response,
                    move, event, Memory.bounded(in.readFloat(), -2.5, 2.5)));
        }
    }
}
