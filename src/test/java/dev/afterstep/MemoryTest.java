package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.zip.CRC32;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

class MemoryTest {
    private final NamespacedKey key = new NamespacedKey("afterstep", "memory");
    private Player player;
    private PersistentDataContainer data;

    @BeforeEach void setup() {
        player = MockBukkit.mock().addPlayer("Scout");
        data = player.getPersistentDataContainer();
    }

    @AfterEach void teardown() { MockBukkit.unmock(); }

    @Test void saveRestoresPlayerSpecificProfileAndDoesNotLeakToOthers() {
        Memory source = Memory.load(player, key);
        source.begin();
        source.struck();
        source.escaped();
        source.defeated();
        source.policy.observe(2, Tactic.LURE, 1.4, Policy.END, 4);
        source.dodge.observe(false, new Location(null, 1, 0, 0), new Location(null, 0, 0, 0), new Vector(0, 0, 1));
        source.save(player, key);
        Memory loaded = Memory.load(player, key);
        assertEquals(source.summary(), loaded.summary());
        assertEquals(1, loaded.dodge.observations());
        assertEquals(1, loaded.policy.samples(2, Tactic.LURE));
        assertTrue(Memory.load(MockBukkit.getMock().addPlayer("Other"), key).summary().startsWith("0 hunts"));
    }

    // Reproduce the previous wire layouts independently of the new serializer. The populated
    // last slot catches accidental row shifts after adding two columns to the policy.
    private byte[] legacy(int format) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(format);
            for (int v : new int[]{5, 3, 2, 1, 6, 4}) out.writeInt(v);
            for (int i = 0; i < 191; i++) out.writeBoolean(false);
            out.writeBoolean(true);
            out.writeInt(6);
            for (float f : new float[]{1.3f, 0.45f, 0.1f, 0.33f}) out.writeFloat(f);
            out.write(new byte[24]);
            out.writeByte(6);
            out.write(new byte[4 + 71 * 5 + 4 + 32]);
            if (format == 2) {
                out.writeInt(4);
                out.write(new byte[20]);
                CRC32 crc = new CRC32();
                crc.update(bytes.toByteArray());
                out.writeInt((int) crc.getValue());
            }
        }
        return bytes.toByteArray();
    }

    @ParameterizedTest @ValueSource(ints = {1, 2})
    void oldProfilesUpgradeWithoutShiftingTacticColumns(int version) throws Exception {
        byte[] legacy = legacy(version);
        data.set(key, PersistentDataType.BYTE_ARRAY, legacy);
        Memory old = Memory.load(player, key);
        assertTrue(old.summary().contains("5 hunts"));
        assertEquals(6, old.policy.samples(23, Tactic.AMBUSH));
        assertEquals(0, old.policy.samples(23, Tactic.PEEK));
        assertEquals(version == 2 ? 4 : 0, old.dodge.observations());
        old.policy.observe(23, Tactic.FADE, 0.9, Policy.END, 4);
        old.save(player, key);
        assertEquals(3, data.get(key, PersistentDataType.BYTE_ARRAY)[0]);
        Memory upgraded = Memory.load(player, key);
        assertEquals(old.summary(), upgraded.summary());
        assertEquals(1, upgraded.policy.samples(23, Tactic.FADE));
        assertEquals(6, upgraded.policy.samples(23, Tactic.AMBUSH));
    }

    @Test void unknownCorruptAndTruncatedDataAreNeverOverwritten() {
        Memory.load(player, key).save(player, key);
        byte[] damaged = data.get(key, PersistentDataType.BYTE_ARRAY);
        damaged[4] ^= 1;
        for (byte[] payload : new byte[][]{damaged, {}, {4}, {3}, {1, 0}, new byte[16385]}) {
            data.set(key, PersistentDataType.BYTE_ARRAY, payload);
            Memory temp = Memory.load(player, key);
            assertTrue(temp.summary().contains("temporary"));
            temp.begin();
            temp.save(player, key);
            assertArrayEquals(payload, data.get(key, PersistentDataType.BYTE_ARRAY));
        }
        data.set(key, PersistentDataType.STRING, "future profile");
        Memory.load(player, key).save(player, key);
        assertEquals("future profile", data.get(key, PersistentDataType.STRING));
    }

    @Test void denselyTrainedModelFitsTheProfileSizeBound() {
        Memory memory = Memory.load(player, key);
        for (int state = 0; state < Policy.END; state++) {
            for (Tactic tactic : Tactic.values()) memory.policy.observe(state, tactic, 0.3, Policy.END, 0);
        }
        for (int i = 0; i < 150; i++) {
            Tactic move = Tactic.ALL[i % Tactic.ALL.length];
            memory.plans.observe(2 + i % 6, move, i % 4, Reaction.RETREAT, 1.2, false, false, true, 1);
            memory.episodes.observe(i % 24, move, Reaction.RETREAT, Episodes.Event.HIT, 1.3, true);
            memory.routes.defended(new Location(player.getWorld(), i * 15, 64, 0), i * 50);
            memory.adaptation.observe(move, Reaction.RETREAT, 1.2);
            memory.suspense.record(i % 10, 0.8);
        }
        assertEquals(Playbook.LIMIT, memory.plans.size());
        assertEquals(Routes.LIMIT, memory.routes.size());
        assertEquals(20, memory.episodes.size());
        memory.save(player, key);
        assertTrue(data.get(key, PersistentDataType.BYTE_ARRAY).length <= 16384);
        Memory copy = Memory.load(player, key);
        assertEquals(memory.policy.decisions(), copy.policy.decisions());
        assertEquals(memory.summary(), copy.summary());
        assertEquals(Playbook.LIMIT, copy.plans.size());
        assertTrue(copy.adaptation.likelihood(Tactic.PEEK, Reaction.RETREAT) > 0.5);
        assertFalse(copy.plans.active());
    }

    @Test void routesRespectFloorsWorldsInterruptionsAndChangedExitPreferences() {
        Memory m = Memory.load(player, key);
        Routes routes = m.routes;
        Location junction = new Location(player.getWorld(), -20.1, 64, -9.8);
        routes.see(junction, 0);
        routes.interrupt();
        routes.see(junction.clone().add(4, 0, 0), 3);
        assertEquals(0, routes.size());
        for (int i = 1; i <= 4; i++) {
            routes.see(junction, i * 12);
            routes.see(junction.clone().add(3.5, 0, 0), i * 12 + 3);
            if (i == 1) assertEquals(0, routes.recall(junction).confidence());
        }
        assertTrue(routes.recall(junction).offset(5).getX() > 3);
        assertEquals(0, routes.recall(junction.clone().add(0, 4, 0)).confidence());
        var other = junction.clone();
        other.setWorld(MockBukkit.getMock().addSimpleWorld("another"));
        assertEquals(0, routes.recall(other).confidence());
        for (int i = 0; i < 16; i++) {
            int now = 100 + i * 60;
            routes.see(junction, now);
            routes.see(junction.clone().add(0, 0, -4), now + 3);
            routes.lost(junction, now + 4);
            routes.defended(junction, now + 5);
            if (i == 3) assertEquals(0, routes.recall(junction).confidence());
        }
        m.save(player, key);
        Routes.Hint hint = Memory.load(player, key).routes.recall(junction);
        assertTrue(hint.offset(4).getZ() < -2);
        assertTrue(hint.cover() > 0.5 && hint.defense() > 0.5);
        assertTrue(hint.offset(4).getZ() < -2, "queries cannot mutate the remembered exit");
    }
}
