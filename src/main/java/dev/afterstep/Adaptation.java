package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/** Prequential comparison of two predictors. Score on the real outcome before fitting either one. */
final class Adaptation {
    private static final int ROWS = Tactic.ALL.length;
    private final double[] fast = new double[ROWS], slow = new double[ROWS];
    private final int[] visits = new int[ROWS];
    private final int[][] reactions = new int[ROWS][Reaction.ALL.length];
    private double advantage, surprise;

    void observe(Tactic move, Reaction response, double reward) {
        int i = move.ordinal();
        reward = Math.clamp(reward, -2.5, 2.5);
        if (visits[i] == 0) {
            fast[i] = slow[i] = reward;
        } else {
            double errFast = Math.abs(reward - fast[i]);
            double errSlow = Math.abs(reward - slow[i]);
            advantage += 0.18 * (Math.clamp(errSlow - errFast, -1, 1) - advantage);
            surprise += 0.16 * (Math.min(1, errSlow / 1.6) - surprise);
            fast[i] += 0.51 * (reward - fast[i]);
            slow[i] += 0.065 * (reward - slow[i]);
        }
        visits[i] = Policy.increment(visits[i]);
        if (response == Reaction.UNKNOWN) return;
        int[] row = reactions[i];
        if (sum(row) >= 24) {
            for (int j = 0; j < row.length; j++) row[j] /= 2;
        }
        row[response.ordinal()]++;
    }

    double plasticity() { return Math.clamp(1 + advantage * 1.4, 0.65, 1.6); }
    double explore(double base) {
        return Math.clamp(base * (0.72 + surprise + 0.8 * Math.max(0, advantage)), 0, 0.5);
    }

    double likelihood(Tactic move, Reaction response) {
        int[] row = reactions[move.ordinal()];
        return (double) row[response.ordinal()] / (sum(row) + 3);
    }

    double responsiveness(Tactic move) {
        int[] row = reactions[move.ordinal()];
        int n = sum(row);
        return (n - 2.0 * row[Reaction.STEADY.ordinal()]) / (n + 4);
    }

    String tendency() {
        double high = 0;
        String best = "Still observing reactions.";
        for (Tactic move : Tactic.ALL) {
            int[] row = reactions[move.ordinal()];
            int total = sum(row);
            if (total < 3) continue;
            for (Reaction reaction : Reaction.ALL) {
                double strength = likelihood(move, reaction);
                if (strength <= high) continue;
                high = strength;
                best = "After " + move.label() + " · " + reaction.description() + " in "
                        + row[reaction.ordinal()] + "/" + total + " retained observations";
            }
        }
        return best;
    }

    private static int sum(int[] row) {
        int n = 0;
        for (int count : row) n += count;
        return n;
    }

    void write(DataOutput out) throws IOException {
        out.writeFloat((float) advantage);
        out.writeFloat((float) surprise);
        for (int i = 0; i < ROWS; i++) {
            out.writeInt(visits[i]);
            out.writeFloat((float) fast[i]);
            out.writeFloat((float) slow[i]);
            for (int n : reactions[i]) out.writeByte(n);
        }
    }

    void read(DataInput in) throws IOException {
        advantage = Memory.bounded(in.readFloat(), -1, 1);
        surprise = Memory.bounded(in.readFloat(), 0, 1);
        for (int i = 0; i < ROWS; i++) {
            visits[i] = Memory.nonnegative(in.readInt());
            fast[i] = Memory.bounded(in.readFloat(), -2.5, 2.5);
            slow[i] = Memory.bounded(in.readFloat(), -2.5, 2.5);
            for (int j = 0; j < reactions[i].length; j++) reactions[i][j] = in.readUnsignedByte();
            if (reactions[i][0] != 0 || sum(reactions[i]) > Math.min(visits[i], 24)) {
                throw new IOException("Invalid reaction counts");
            }
        }
    }
}
