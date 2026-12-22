package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

    @Test void versionOneCanBeReadAndUpgradedWithoutLosingStatistics() {
        Memory memory = Memory.load(player, key);
        memory.begin();
        memory.struck();
        memory.policy.observe(3, Tactic.RUSH, 0.9, Policy.END, 4);
        memory.save(player, key);
        byte[] v2 = data.get(key, PersistentDataType.BYTE_ARRAY);
        // The two dodge estimates (12 bytes each) and checksum were added in version 2.
        byte[] legacy = Arrays.copyOf(v2, v2.length - 28);
        legacy[0] = 1;
        data.set(key, PersistentDataType.BYTE_ARRAY, legacy);
        Memory old = Memory.load(player, key);
        assertEquals(memory.summary(), old.summary());
        assertEquals(1, old.policy.samples(3, Tactic.RUSH));
        old.save(player, key);
        assertArrayEquals(v2, data.get(key, PersistentDataType.BYTE_ARRAY));
    }

    @Test void unknownCorruptAndTruncatedDataAreNeverOverwritten() {
        Memory.load(player, key).save(player, key);
        byte[] damaged = data.get(key, PersistentDataType.BYTE_ARRAY);
        damaged[4] ^= 1;
        for (byte[] payload : new byte[][]{damaged, {}, {3}, {1, 0}, new byte[16385]}) {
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
        memory.save(player, key);
        assertTrue(data.get(key, PersistentDataType.BYTE_ARRAY).length <= 16384);
        assertEquals(memory.policy.decisions(), Memory.load(player, key).policy.decisions());
    }
}
