package dev.afterstep;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.zip.CRC32;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** Small versioned snapshots in the player's own save data. All access stays on the server thread. */
final class Memory {
    private static final int FORMAT = 3;
    static final int MAX_BYTES = 16384;
    final Policy policy = new Policy();
    final MotionModel motion = new MotionModel();
    final Attention attention = new Attention();
    final DodgeModel dodge = new DodgeModel();
    final Adaptation adaptation = new Adaptation();
    final Playbook plans = new Playbook();
    final Episodes episodes = new Episodes();
    final Routes routes = new Routes();
    final Suspense suspense = new Suspense();
    private boolean writable = true;
    private int encounters, strikes, escapes, defeats;

    static Memory load(Player player, NamespacedKey key) {
        var data = player.getPersistentDataContainer();
        Memory memory = new Memory();
        if (!data.has(key)) return memory;
        if (!data.has(key, PersistentDataType.BYTE_ARRAY)) return temporary();
        byte[] raw = data.get(key, PersistentDataType.BYTE_ARRAY);
        if (raw == null || raw.length > MAX_BYTES) return temporary();
        try (var in = new DataInputStream(new ByteArrayInputStream(raw))) {
            int version = in.readUnsignedByte();
            if (version < 1 || version > FORMAT) return temporary();
            memory.encounters = nonnegative(in.readInt());
            memory.strikes = nonnegative(in.readInt());
            memory.escapes = nonnegative(in.readInt());
            memory.defeats = nonnegative(in.readInt());
            memory.policy.read(in, version < 3 ? Tactic.LEGACY_COUNT : Tactic.ALL.length);
            memory.motion.read(in);
            memory.attention.read(in);
            if (version >= 2) memory.dodge.read(in);
            if (version >= 3) {
                memory.adaptation.read(in);
                memory.plans.read(in);
                memory.episodes.read(in);
                memory.routes.read(in);
                memory.suspense.read(in);
            }
            if (version >= 2 && in.readInt() != checksum(raw, raw.length - Integer.BYTES)) return temporary();
            if (in.available() != 0) throw new IOException("Unexpected memory data");
            return memory;
        } catch (IOException ignored) {
            return temporary();
        }
    }

    private static int checksum(byte[] bytes, int length) {
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, length);
        return (int) crc.getValue();
    }

    private static Memory temporary() {
        // Preserve damaged and future formats until their owner explicitly clears them.
        Memory memory = new Memory();
        memory.writable = false;
        return memory;
    }

    void save(Player player, NamespacedKey key) {
        if (!writable) return;
        var bytes = new ByteArrayOutputStream(1024);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(FORMAT);
            out.writeInt(encounters);
            out.writeInt(strikes);
            out.writeInt(escapes);
            out.writeInt(defeats);
            policy.write(out);
            motion.write(out);
            attention.write(out);
            dodge.write(out);
            adaptation.write(out);
            plans.write(out);
            episodes.write(out);
            routes.write(out);
            suspense.write(out);
            out.writeInt(checksum(bytes.toByteArray(), bytes.size()));
        } catch (IOException ex) {
            throw new IllegalStateException("Could not serialize hunter memory", ex);
        }
        if (bytes.size() > MAX_BYTES) throw new IllegalStateException("Hunter memory exceeds size limit");
        player.getPersistentDataContainer().set(key, PersistentDataType.BYTE_ARRAY, bytes.toByteArray());
    }

    static int index(DataInput in, int limit) throws IOException {
        int n = in.readUnsignedByte();
        if (n >= limit) throw new IOException("Invalid memory index");
        return n;
    }

    static int nonnegative(int n) throws IOException {
        if (n < 0) throw new IOException("Negative observation count");
        return n;
    }

    static double bounded(double n, double min, double max) throws IOException {
        if (!Double.isFinite(n) || n < min || n > max) throw new IOException("Invalid model parameter");
        return n;
    }

    void begin() { encounters = Policy.increment(encounters); }
    void struck() { strikes = Policy.increment(strikes); }
    void escaped() { escapes = Policy.increment(escapes); }
    void defeated() { defeats = Policy.increment(defeats); }

    String insights() {
        if (!writable) return summary();
        return "Learned sequences and observed reactions\n" + plans.insights()
                + "\n" + adaptation.tendency() + "\n" + suspense.preference();
    }

    String summary() {
        if (!writable) return "Unknown or damaged memory. Learning is temporary until you forget this profile.";
        return encounters + " hunts · " + strikes + " hits · " + escapes + " escapes · " + defeats + " hunters slain\n"
                + motion.observations() + " movements · " + attention.checks() + " glances · "
                + dodge.observations() + " swing responses\n"
                + policy.decisions() + " decisions · " + policy.replays()
                + " recursive updates\nMost successful approach · " + policy.strongest()
                + "\n" + plans.size() + " plans · " + plans.completed() + "/" + plans.attempted()
                + " followed through · " + plans.variants() + " variations tried"
                + "\nPreferred sequence · " + plans.favorite()
                + "\n" + routes.size() + " areas · " + suspense.performances() + " observed scare responses · "
                + Math.round(adaptation.plasticity() * 100) + "% learning rate multiplier"
                + "\nLast significant event · " + episodes.latest();
    }
}
