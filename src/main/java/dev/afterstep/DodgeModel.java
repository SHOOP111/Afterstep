package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Estimate the signed sidestep after a warning. Walking and rushing have different timing. */
final class DodgeModel {
    private final int[] samples = new int[2];
    private final double[] mean = new double[2], secondMoment = new double[2];

    double lead(boolean rush, double distance) {
        int i = rush ? 1 : 0;
        if (samples[i] < 3) return 0;
        double variance = Math.max(0, secondMoment[i] - mean[i] * mean[i]);
        double confidence = samples[i] / (samples[i] + 5.0) / (1 + variance);
        return Math.clamp(Math.atan2(mean[i] * confidence, Math.max(1, distance)), -0.39, 0.39);
    }

    void observe(boolean rush, Location from, Location to, Vector initialBearing) {
        Vector movement = to.toVector().subtract(from.toVector());
        if (movement.lengthSquared() > 16) return;
        int i = rush ? 1 : 0;
        double lateral = Math.clamp(movement.dot(Terrain.turn(initialBearing, Math.PI / 2)), -2.5, 2.5);
        samples[i] = Policy.increment(samples[i]);
        double rate = 1.0 / Math.min(samples[i], 10);
        mean[i] += rate * (lateral - mean[i]);
        secondMoment[i] += rate * (lateral * lateral - secondMoment[i]);
    }

    long observations() { return (long) samples[0] + samples[1]; }

    void write(DataOutput out) throws IOException {
        for (int i = 0; i < 2; i++) {
            out.writeInt(samples[i]);
            out.writeFloat((float) mean[i]);
            out.writeFloat((float) secondMoment[i]);
        }
    }

    void read(DataInput in) throws IOException {
        for (int i = 0; i < 2; i++) {
            samples[i] = Memory.nonnegative(in.readInt());
            mean[i] = Memory.bounded(in.readFloat(), -2.5, 2.5);
            secondMoment[i] = Memory.bounded(in.readFloat(), 0, 6.25);
            if (secondMoment[i] + 0.00001 < mean[i] * mean[i]) throw new IOException("Invalid sidestep history");
        }
    }
}
