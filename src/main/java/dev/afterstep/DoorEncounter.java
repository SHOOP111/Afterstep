package dev.afterstep;

import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Door;

/** A short gesture at a real obstruction. Never opens, powers, or damages a door. */
final class DoorEncounter {
    private Block door;
    private int nextProbe, start, lastTap;

    boolean tick(Location here, Location clue, int now, boolean allowed, Echoes sound) {
        if (!allowed) {
            cancel();
            return false;
        }
        if (door == null) {
            if (now < nextProbe) return false;
            nextProbe = now + 6;
            Block first = Terrain.barrier(here, clue);
            if (first == null || !(first.getBlockData() instanceof Door data) || data.isOpen()) return false;
            door = first;
            start = now;
            lastTap = ThreadLocalRandom.current().nextInt(19, 26);
            nextProbe = now + ThreadLocalRandom.current().nextInt(260, 460);
        }
        int elapsed = now - start;
        if (elapsed > lastTap + 7 || !Terrain.loaded(door.getLocation()) || !door.equals(Terrain.barrier(here, clue))
                || !(door.getBlockData() instanceof Door data) || data.isOpen()) {
            cancel();
            return false;
        }
        if (elapsed == 5 || elapsed == 11 || elapsed == lastTap) {
            sound.knock(focus(), data.getSoundGroup().getHitSound(), elapsed == lastTap);
        }
        return true;
    }

    void cancel() { door = null; }
    boolean active() { return door != null; }
    Location focus() { return door.getLocation().add(0.5, 0.5, 0.5); }

    double reach(int now) {
        if (door == null) return 0;
        int elapsed = now - start;
        int nearest = Math.min(Math.abs(elapsed - 5), Math.min(Math.abs(elapsed - 11), Math.abs(elapsed - lastTap)));
        double raise = Math.clamp(Math.min(elapsed, lastTap + 7 - elapsed) / 4.0, 0, 1);
        return raise * (0.52 + 0.48 * Math.max(0, 1 - nearest / 3.0));
    }
}
