package dev.afterstep;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.util.Vector;

/** A small map of witnessed departures, last sightings and defended ground. Never retain worlds,
 * absolute positions or an ordered track in a profile. Queries cannot cross worlds or floor bands. */
final class Routes {
    static final int LIMIT = 48;
    private static final int WIDTH = 5;
    private final LinkedHashMap<Long, Site> sites = new LinkedHashMap<>();
    private Location anchor;
    private int tick = -100, defended = -100, lost = -100;
    private static final class Site {
        final int[] exits = new int[8];
        int hiding, defense;
        int total() {
            int n = 0;
            for (int count : exits) n += count;
            return n;
        }
    }
    record Hint(Vector exit, double confidence, double cover, double defense) {
        Vector offset(double distance) { return exit.clone().multiply(distance * confidence); }
    }
    static final Hint EMPTY = new Hint(new Vector(), 0, 0, 0);

    private static long key(Location at) {
        UUID world = at.getWorld().getUID();
        long h = world.getMostSignificantBits() ^ Long.rotateLeft(world.getLeastSignificantBits(), 21);
        h = 0x9E3779B97F4A7C15L * (h ^ Math.floorDiv(at.getBlockX(), WIDTH));
        h = 0xC2B2AE3D27D4EB4FL * (Long.rotateLeft(h, 23) ^ Math.floorDiv(at.getBlockZ(), WIDTH));
        return Long.rotateLeft(h, 17) ^ Math.floorDiv(at.getBlockY(), 4);
    }

    private Site touch(Location at) {
        long index = key(at);
        Site site = sites.remove(index);
        if (site == null) {
            if (sites.size() == LIMIT) sites.remove(sites.keySet().iterator().next());
            site = new Site();
        }
        sites.put(index, site);
        return site;
    }

    void interrupt() { anchor = null; }
    int size() { return sites.size(); }

    void see(Location feet, int now) {
        if (anchor == null || now - tick > 4 || anchor.getWorld() != feet.getWorld()) anchor = feet.clone();
        tick = now;
        Vector delta = feet.toVector().subtract(anchor.toVector()).setY(0);
        if (delta.lengthSquared() < 10) return;
        if (delta.lengthSquared() <= 36 && Math.abs(feet.getY() - anchor.getY()) <= 2.5) {
            Site s = touch(anchor);
            if (s.total() >= 20) for (int i = 0; i < 8; i++) s.exits[i] /= 2;
            int direction = Math.floorMod((int) Math.round(Terrain.yaw(delta) * 4 / Math.PI), 8);
            s.exits[direction]++;
        }
        anchor = feet.clone();
    }

    void lost(Location lastSeen, int now) {
        if (anchor != null && now - lost >= 50) {
            Site s = touch(lastSeen);
            s.hiding = Math.min(12, s.hiding + 1);
            lost = now;
        }
        interrupt();
    }

    void defended(Location seen, int now) {
        if (now - defended < 40) return;
        Site s = touch(seen);
        s.defense = Math.min(12, s.defense + 1);
        defended = now;
    }

    Hint recall(Location at) {
        Site s = sites.get(key(at));
        if (s == null) return EMPTY;
        int first = 0, second = 0, direction = 0;
        for (int i = 0; i < 8; i++) {
            int n = s.exits[i];
            if (n > first) { second = first; first = n; direction = i; }
            else second = Math.max(second, n);
        }
        double confidence = first < 2 ? 0 : (first - second) / (s.total() + 1.5);
        double yaw = direction * Math.PI / 4;
        return new Hint(new Vector(-Math.sin(yaw), 0, Math.cos(yaw)), confidence,
                s.hiding < 2 ? 0 : s.hiding / (s.hiding + 2.0), s.defense < 2 ? 0 : s.defense / (s.defense + 2.0));
    }

    void write(DataOutput out) throws IOException {
        out.writeByte(size());
        for (var entry : sites.entrySet()) {
            out.writeLong(entry.getKey());
            Site s = entry.getValue();
            for (int count : s.exits) out.writeByte(count);
            out.writeByte(s.hiding);
            out.writeByte(s.defense);
        }
    }
    void read(DataInput in) throws IOException {
        int n = Memory.index(in, LIMIT + 1);
        for (int i = 0; i < n; i++) {
            long key = in.readLong();
            Site site = new Site();
            for (int j = 0; j < 8; j++) site.exits[j] = in.readUnsignedByte();
            site.hiding = Memory.index(in, 13);
            site.defense = Memory.index(in, 13);
            if (sites.put(key, site) != null || site.total() > 20) throw new IOException("Invalid route history");
        }
    }
}
