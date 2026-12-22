package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/** Conditional probability of a glance in the next half second, given none so far. */
final class Attention {
    private static final int BINS = 16, WIDTH = 10;
    private final int[] opportunities = new int[BINS];
    private final int[] returns = new int[BINS];
    private int awaySince = -1, nextBin, looking, checks;
    private boolean anticipated;

    int checks() { return checks; }

    void observe(boolean visible, boolean watched, int now, boolean learn) {
        if (!visible) {
            // A wall censors the unfinished observation. It is not a missed glance.
            awaySince = -1;
            looking = 0;
            return;
        }
        if (!watched && looking >= 2) {
            awaySince = now;
            nextBin = 0;
            anticipated = false;
        }
        looking = watched ? looking + 1 : 0;
        if (awaySince == -1) return;
        int elapsed = now - awaySince;
        while (nextBin < BINS && elapsed >= (nextBin + 1) * WIDTH) {
            if (learn) update(nextBin, false);
            nextBin++;
        }
        if (watched) {
            if (learn && nextBin < BINS && elapsed >= 6) {
                update(nextBin, true);
                checks = Policy.increment(checks);
            }
            awaySince = -1;
        }
    }

    private void update(int bin, boolean turned) {
        if (opportunities[bin] >= 40) {
            opportunities[bin] /= 2;
            returns[bin] /= 2;
        }
        opportunities[bin]++;
        if (turned) returns[bin]++;
    }

    boolean anticipate(int now) {
        if (anticipated || awaySince < 0) return false;
        int elapsed = now - awaySince;
        int lastBin = Math.min(BINS - 1, (elapsed + 6) / WIDTH);
        // The prediction window can straddle two bins, including when a flinch just ended.
        for (int bin = elapsed / WIDTH; bin <= lastBin; bin++) {
            if (opportunities[bin] < 3) continue;
            double probability = (returns[bin] + 0.5) / (opportunities[bin] + 3.0);
            if (probability < 0.42) continue;
            anticipated = true;
            return true;
        }
        return false;
    }

    void write(DataOutput out) throws IOException {
        out.writeInt(checks);
        for (int i = 0; i < BINS; i++) {
            out.writeByte(opportunities[i]);
            out.writeByte(returns[i]);
        }
    }

    void read(DataInput in) throws IOException {
        checks = Memory.nonnegative(in.readInt());
        for (int i = 0; i < BINS; i++) {
            opportunities[i] = in.readUnsignedByte();
            returns[i] = in.readUnsignedByte();
            if (opportunities[i] > 40 || returns[i] > opportunities[i]) throw new IOException("Invalid attention history");
        }
    }
}
