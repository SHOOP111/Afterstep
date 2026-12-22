package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.StringJoiner;
import java.util.random.RandomGenerator;

/** Discover interruptible options from real play. An option contains 2–4 moves, the responses
 * that linked them, and a side and tempo for each move. A trial earns no evidence until executed. */
final class Playbook {
    static final int LIMIT = 40, HORIZON = 4;
    private static final int TRIALS = 6;
    private final ArrayList<Skill> skills = new ArrayList<>(LIMIT);
    private final Frame[] history = new Frame[HORIZON];
    private int count, clock, attempted, completed, variants;
    private Plan active;
    private int cursor, startedIn;
    private double returnSoFar, discount;
    private Skill source;
    private boolean waiting;
    private record Frame(int state, Tactic move, int style, Reaction response, double reward) {}
    record Choice(Tactic move, int style) {}

    // Little-endian nibbles for tactics and response gates, two bits per movement style.
    record Plan(int actions, int gates, int styles) {
        int length() { return (35 - Integer.numberOfLeadingZeros(actions)) / 4; }
        Tactic move(int i) { return Tactic.ALL[((actions >>> (i * 4)) & 15) - 1]; }
        Reaction after(int i) { return Reaction.ALL[(gates >>> (i * 4)) & 15]; }
        int style(int i) { return (styles >>> (i * 2)) & 3; }
        String label() {
            var name = new StringJoiner(" → ");
            for (int i = 0; i < length(); i++) name.add(move(i).label());
            return name.toString();
        }
        boolean valid() {
            int size = length();
            if (size < 2 || size > HORIZON || gates >>> (4 * (size - 1)) != 0 || styles >>> (2 * size) != 0) return false;
            for (int i = 0; i < size; i++) {
                int code = (actions >>> (i * 4)) & 15;
                if (code == 0 || code > Tactic.ALL.length || ((gates >>> (i * 4)) & 15) >= Reaction.ALL.length) return false;
            }
            return true;
        }
        static Plan of(Tactic... moves) {
            int bits = 0;
            for (int i = 0; i < moves.length; i++) bits |= (1 + moves[i].ordinal()) << (4 * i);
            return new Plan(bits, 0, 0);
        }
    }

    private static final class Skill {
        final int context;
        Plan plan;
        int trials, last;
        double mean, deviation;
        Skill(int context, Plan plan) { this.context = context; this.plan = plan; }
        void update(Plan actual, double reward, int now, double plasticity) {
            reward = Math.clamp(reward, -4, 4);
            if (reward >= mean || trials == 0) plan = actual;
            last = now;
            trials = Policy.increment(trials);
            double rate = trials == 1 ? 1 : Math.clamp(plasticity / Math.min(5, trials), 0.14, 0.65);
            if (trials > 1) deviation += rate * (Math.abs(reward - mean) - deviation);
            mean += rate * (reward - mean);
        }
        double merit(int now) {
            return (mean - 0.27 * deviation) * trials / (trials + 1.2) / (1 + (now - last) * 0.004);
        }
    }

    int size() { return skills.size(); }
    int attempted() { return attempted; }
    int completed() { return completed; }
    int variants() { return variants; }
    boolean active() { return active != null; }
    String progress() { return active == null ? "" : " · plan " + (cursor + 1) + "/" + active.length(); }
    String favorite() {
        Skill best = null;
        for (Skill s : skills) if (s.merit(clock) > (best == null ? 0.12 : best.merit(clock))) best = s;
        return best == null ? "still observing" : best.plan.label();
    }

    String insights() {
        var top = skills.stream().filter(s -> s.merit(clock) > 0.12)
                .sorted((a, b) -> Double.compare(b.merit(clock), a.merit(clock))).limit(3).toList();
        if (top.isEmpty()) return "No favored sequences yet.";
        var lines = new StringJoiner("\n");
        for (Skill skill : top) {
            String range = switch (skill.context / 8) {
                case 0 -> "Close";
                case 1 -> "Midrange";
                default -> "Distant";
            };
            Plan plan = skill.plan;
            StringBuilder detail = new StringBuilder(range).append(" · ").append(plan.move(0).label());
            for (int i = 1; i < plan.length(); i++) {
                Reaction gate = plan.after(i - 1);
                if (gate != Reaction.UNKNOWN) detail.append(" [").append(gate.description()).append(']');
                detail.append(" → ").append(plan.move(i).label());
            }
            lines.add(detail.append(" · seen ").append(skill.trials).append('×'));
        }
        return lines.toString();
    }

    void reset() {
        count = 0;
        cancel();
    }
    void lostSight(boolean learn) {
        if (learn && source != null && expected() != Reaction.UNKNOWN) {
            source.mean *= 0.86;
            source.last = clock;
        }
        reset();
    }
    void cancel() {
        active = null;
        source = null;
        waiting = false;
    }

    // Conditional continuation has priority only while the next move is still legal and reasonable.
    Choice follow(double[] scores) {
        if (active == null || !waiting) return null;
        Tactic next = active.move(cursor + 1);
        double best = Double.NEGATIVE_INFINITY;
        for (double score : scores) best = Math.max(best, score);
        if (!Double.isFinite(scores[next.ordinal()]) || scores[next.ordinal()] < best - 1.55) {
            cancel();
            return null;
        }
        waiting = false;
        cursor++;
        return new Choice(next, active.style(cursor));
    }

    Reaction expected() {
        return active == null || cursor + 1 >= active.length() ? Reaction.UNKNOWN : active.after(cursor);
    }

    Choice select(int state, double[] scores, Policy model, Adaptation reactions, boolean experiment,
                  boolean learn, boolean allowLure, RandomGenerator random) {
        Choice continued = follow(scores);
        if (continued != null) return continued;
        Skill winner = null;
        double best = Double.NEGATIVE_INFINITY;
        for (double score : scores) best = Math.max(best, score);
        for (Skill skill : skills) {
            Plan plan = skill.plan;
            double base = scores[plan.move(0).ordinal()];
            if (!Double.isFinite(base) || skill.merit(clock) < 0.10 || !allowed(plan, allowLure)) continue;
            if (state / 2 % 4 != skill.context / 2 % 4) continue;
            double similarity = state / 8 == skill.context / 8 ? 1 : 0.48;
            if (state % 2 != skill.context % 2) similarity *= 0.84;
            double reliability = reactions.likelihood(plan.move(0), plan.after(0));
            double predicted = Math.tanh(model.forecast(state, plan) * 0.7);
            double bonus = similarity * (0.96 * Math.tanh(skill.merit(clock)) + 0.31 * predicted + 0.2 * reliability);
            double score = base + bonus - 0.14 - 0.035 * (plan.length() - 2);
            if (score > best) { best = score; winner = skill; }
        }
        // When no retained option wins, the model may compose a new pair out of separately
        // witnessed moves. It receives no preference in the library until tried in the world.
        Plan selected = winner == null ? null : winner.plan;
        if (winner == null && experiment && learn) selected = compose(state, scores, model, allowLure, random);
        if (selected == null) return null;
        boolean vary = experiment && learn && winner != null;
        if (vary) {
            Plan trial = evolve(selected, state, model, allowLure, random);
            if (trial == null) return null;
            selected = trial;
            variants = Policy.increment(variants);
        }
        active = selected;
        source = vary ? null : winner;
        startedIn = state;
        returnSoFar = 0;
        discount = 1;
        cursor = 0;
        waiting = false;
        if (learn) attempted = Policy.increment(attempted);
        return new Choice(active.move(0), active.style(0));
    }

    private Plan compose(int state, double[] scores, Policy model, boolean allowLure, RandomGenerator random) {
        Tactic first = null;
        double high = Double.NEGATIVE_INFINITY;
        for (Tactic move : Tactic.ALL) {
            if (model.samples(state, move) < 2 || !Double.isFinite(scores[move.ordinal()])) continue;
            if (move == Tactic.LURE && !allowLure) continue;
            double score = scores[move.ordinal()] + random.nextDouble(0.45);
            if (score > high) { first = move; high = score; }
        }
        if (first == null) return null;
        Plan best = null;
        double baseline = model.forecast(state, Plan.of(first));
        high = 0.10;
        for (Tactic second : Tactic.ALL) {
            Plan proposal = Plan.of(first, second);
            if (first == second || !allowed(proposal, allowLure)) continue;
            double gain = model.forecast(state, proposal) - baseline;
            if (gain > high) { best = proposal; high = gain; }
        }
        if (best == null) return null;
        variants = Policy.increment(variants);
        return new Plan(best.actions, 0, random.nextInt(16));
    }

    private static boolean allowed(Plan plan, boolean allowLure) {
        for (int i = 0; i < plan.length(); i++) {
            Tactic move = plan.move(i);
            if (move == Tactic.LURE && !allowLure) return false;
            if (i > 0 && move == plan.move(i - 1) && (move == Tactic.RUSH || move == Tactic.LURE)) return false;
        }
        return true;
    }

    // Retain the tested opener. Compete suffix crossovers, movement mutations and action substitutions.
    private Plan evolve(Plan parent, int context, Policy model, boolean allowLure, RandomGenerator random) {
        Plan best = null;
        double high = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < TRIALS; i++) {
            int pos = random.nextInt(1, parent.length());
            int shift = pos * 4;
            int moves = parent.actions, gates = parent.gates, styles = parent.styles;
            if (i % 3 == 0) {
                Skill other = skills.get(random.nextInt(skills.size()));
                if (other.merit(clock) <= 0 || other.plan.length() <= pos) continue;
                int prefix = (1 << shift) - 1;
                int styleMask = (1 << (2 * pos)) - 1;
                moves = (moves & prefix) | (other.plan.actions & ~prefix);
                gates = (gates & prefix) | (other.plan.gates & ~prefix);
                styles = (styles & styleMask) | (other.plan.styles & ~styleMask);
            } else if (i % 3 == 1) {
                moves = (moves & ~(15 << shift)) | ((1 + random.nextInt(Tactic.ALL.length)) << shift);
                gates &= ~(15 << shift);
            } else {
                styles ^= 1 << random.nextInt(2 * parent.length());
            }
            Plan trial = new Plan(moves, gates, styles);
            if (trial.equals(parent) || !allowed(trial, allowLure)) continue;
            double value = model.forecast(context, trial) + random.nextDouble(0.16);
            if (value > high) { best = trial; high = value; }
        }
        return best;
    }

    void observe(int state, Tactic move, int style, Reaction reaction, double score, boolean terminal,
                 boolean disrupted, boolean learn, double plasticity) {
        if (learn) clock = Policy.increment(clock);
        if (active != null) {
            returnSoFar += discount * Math.clamp(score, -2.5, 2.5);
            discount *= 0.83;
            if (active.move(cursor) != move || waiting) cancel();
            else if (cursor == active.length() - 1) {
                if (learn) completed = Policy.increment(completed);
                // A transferred option will be recorded locally by retain(). Its original context
                // gets a smaller correction when generalizing turned out worse than expected.
                if (learn && source != null && source.context != startedIn && returnSoFar < source.mean) {
                    source.mean += 0.24 * (Math.max(-4, returnSoFar) - source.mean);
                    source.last = clock;
                }
                cancel();
            } else if (disrupted || terminal || (expected() != Reaction.UNKNOWN && expected() != reaction)) {
                // A broken setup is evidence about its reliability. Never credit unexecuted moves.
                if (learn && source != null && (!terminal || score < 0)) {
                    source.mean = Math.max(-4, source.mean * 0.71 - 0.19);
                    source.last = clock;
                }
                cancel();
            } else waiting = true;
        }
        if (learn && state / 2 % 4 != 0) {
            System.arraycopy(history, 0, history, 1, Math.min(count, HORIZON - 1));
            history[0] = new Frame(state, move, style, reaction, Math.clamp(score, -2.5, 2.5));
            count = Math.min(count + 1, HORIZON);
            // Every suffix is a candidate, including a failed continuation of an older success.
            int actions = 0, gates = 0, styles = 0;
            double value = 0;
            for (int i = 0; i < count; i++) {
                Frame f = history[i];
                actions = (actions << 4) | (1 + f.move.ordinal());
                styles = (styles << 2) | f.style;
                value = f.reward + 0.83 * value;
                if (i == 0) continue;
                gates = (gates << 4) | f.response.ordinal();
                retain(f.state, new Plan(actions, gates, styles), value, plasticity);
            }
        }
        if (terminal || disrupted || state / 2 % 4 == 0) reset();
    }

    private void retain(int state, Plan plan, double value, double plasticity) {
        Skill worst = null;
        for (Skill s : skills) {
            if (s.context == state && s.plan.actions == plan.actions && s.plan.gates == plan.gates) {
                s.update(plan, value, clock, plasticity);
                return;
            }
            if (s != source && (worst == null || s.merit(clock) < worst.merit(clock))) worst = s;
        }
        if (value < 0.22) return;
        if (skills.size() == LIMIT) {
            if (worst == null || worst.merit(clock) >= value / 2.2) return;
            skills.remove(worst);
        }
        Skill created = new Skill(state, plan);
        created.update(plan, value, clock, plasticity);
        skills.add(created);
    }

    void write(DataOutput out) throws IOException {
        out.writeInt(clock);
        out.writeInt(attempted);
        out.writeInt(completed);
        out.writeInt(variants);
        out.writeByte(skills.size());
        for (Skill s : skills) {
            out.writeByte(s.context);
            out.writeShort(s.plan.actions);
            out.writeShort(s.plan.gates);
            out.writeByte(s.plan.styles);
            out.writeInt(s.trials);
            out.writeInt(s.last);
            out.writeFloat((float) s.mean);
            out.writeFloat((float) s.deviation);
        }
    }

    void read(DataInput in) throws IOException {
        clock = Memory.nonnegative(in.readInt());
        attempted = Memory.nonnegative(in.readInt());
        completed = Memory.nonnegative(in.readInt());
        variants = Memory.nonnegative(in.readInt());
        if (completed > attempted || variants > attempted) throw new IOException("Invalid plan counters");
        int n = Memory.index(in, LIMIT + 1);
        for (int i = 0; i < n; i++) {
            int context = Memory.index(in, Policy.END);
            Plan plan = new Plan(in.readUnsignedShort(), in.readUnsignedShort(), in.readUnsignedByte());
            if (!plan.valid()) throw new IOException("Invalid plan");
            Skill skill = new Skill(context, plan);
            skill.trials = Memory.nonnegative(in.readInt());
            skill.last = Memory.nonnegative(in.readInt());
            if (skill.trials < 1 || skill.trials > skill.last || skill.last > clock) throw new IOException("Invalid plan history");
            skill.mean = Memory.bounded(in.readFloat(), -4, 4);
            skill.deviation = Memory.bounded(in.readFloat(), 0, 8);
            skills.add(skill);
        }
    }
}
