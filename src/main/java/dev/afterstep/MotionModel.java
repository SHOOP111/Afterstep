package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** Predict the next movement relative to the last observed heading. No coordinates are saved. */
final class MotionModel {
    private static final int STRAIGHT = 0, LEFT = 1, RIGHT = 2, BACK = 3, STOP = 4;
    private static final double[] ANGLES = {0, -Math.PI / 2, Math.PI / 2, Math.PI};
    private static final double[] PRIOR = {0.62, 0.12, 0.12, 0.04, 0.10};
    private final int[][] counts = new int[1 + 5 + 25 + 8 * 5][5];
    private int observations;
    // Everything below belongs to one uninterrupted visual track.
    private Vector heading = new Vector(0, 0, 1);
    private Location sample;
    private int sampledAt;
    private int older = -1, last = -1, walls;
    private double speed;
    private Vector prediction = new Vector();

    int observations() { return observations; }
    boolean moving() { return speed > 0.065; }
    Vector direction() { return prediction.lengthSquared() > 0.001 ? Terrain.flat(prediction) : heading.clone(); }

    void reset() {
        sample = null;
        older = last = -1;
        speed = 0;
        prediction = new Vector();
    }

    void see(Location at, int now, boolean learn) {
        if (sample == null) {
            sample = at.clone();
            sampledAt = now;
            heading = Terrain.facing(at);
            return;
        }
        int dt = now - sampledAt;
        if (dt < 8) return;
        Vector movement = at.toVector().subtract(sample.toVector()).setY(0);
        double measured = movement.length() / dt;
        if (dt > 14 || measured > 0.75 || Math.abs(at.getY() - sample.getY()) > 4) {
            reset();
            return;
        }
        boolean stopped = measured < 0.045;
        Vector next = stopped ? heading : Terrain.flat(movement);
        if (speed >= 0.045) {
            int label = stopped ? STOP : classify(Terrain.wrap(Terrain.yaw(next) - Terrain.yaw(heading)));
            if (learn) {
                train(0, label);
                if (last != -1) {
                    train(1 + last, label);
                    if (older != -1) train(6 + older * 5 + last, label);
                    train(31 + (walls & 7) * 5 + last, label);
                }
                observations = Policy.increment(observations);
            }
            older = last;
            last = label;
        } else if (stopped) {
            older = last = -1;
        }
        heading = next;
        speed = stopped ? 0 : Math.min(0.34, measured * 0.8 + speed * 0.2);
        walls = 0;
        if (!stopped) {
            for (int i = 0; i < ANGLES.length; i++) {
                Vector step = Terrain.turn(heading, ANGLES[i]).multiply(2.25);
                Location far = Terrain.floor(at.clone().add(step), 1, 2);
                Location near = Terrain.floor(at.clone().add(step.multiply(0.5)), 1, 1);
                if (near == null || far == null || !Terrain.stepClear(at, near) || !Terrain.stepClear(near, far)
                        || !Terrain.clear(at.clone().add(0, 1.3, 0), far.clone().add(0, 1.3, 0))) walls |= 1 << i;
            }
        }
        prediction = forecast();
        sample = at.clone();
        sampledAt = now;
    }

    private static int classify(double delta) {
        if (Math.abs(delta) < 0.62) return STRAIGHT;
        if (Math.abs(delta) > 2.42) return BACK;
        return delta < 0 ? LEFT : RIGHT;
    }

    private void train(int row, int outcome) {
        int[] stats = counts[row];
        stats[outcome]++;
        int total = 0;
        for (int n : stats) total += n;
        if (total >= 96) {
            for (int i = 0; i < stats.length; i++) stats[i] /= 2;
        }
    }

    private void blend(double[] p, int row, double priorWeight) {
        double total = priorWeight;
        for (int n : counts[row]) total += n;
        for (int i = 0; i < p.length; i++) p[i] = (priorWeight * p[i] + counts[row][i]) / total;
    }

    private Vector forecast() {
        double[] p = PRIOR.clone();
        blend(p, 0, 14);
        if (last != -1) {
            blend(p, 1 + last, 9);
            if (older != -1) blend(p, 6 + older * 5 + last, 7);
            blend(p, 31 + (walls & 7) * 5 + last, 5);
        }
        Vector mean = new Vector();
        double mass = p[STOP], peak = 0;
        int likely = 0;
        for (int i = 0; i < ANGLES.length; i++) {
            if ((walls & (1 << i)) != 0) p[i] *= 0.03;
            mass += p[i];
            mean.add(Terrain.turn(heading, ANGLES[i]).multiply(p[i]));
            if (p[i] > peak) {
                likely = i;
                peak = p[i];
            }
        }
        // Avoid averaging left and right into a wall at a T-junction.
        if ((walls & 1) != 0 && peak > p[STOP] * 0.8) {
            return Terrain.turn(heading, ANGLES[likely]).multiply(speed * (0.4 + 0.6 * peak / mass));
        }
        return mean.multiply(speed / mass);
    }

    Vector extrapolate(double ticks) {
        Vector v = prediction.clone().multiply(Math.clamp(ticks, 0, 36));
        return v.lengthSquared() > 64 ? v.normalize().multiply(8) : v;
    }

    void write(DataOutput out) throws IOException {
        out.writeInt(observations);
        for (int[] row : counts) for (int count : row) out.writeByte(count);
    }

    void read(DataInput in) throws IOException {
        observations = Memory.nonnegative(in.readInt());
        for (int[] row : counts) {
            int total = 0;
            for (int i = 0; i < row.length; i++) total += (row[i] = in.readUnsignedByte());
            if (total >= 96) throw new IOException("Invalid movement history");
        }
    }
}
