package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.destroystokyo.paper.entity.Pathfinder;
import com.destroystokyo.paper.entity.ai.MobGoals;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Difficulty;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.SoundGroup;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.bukkit.util.VoxelShape;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Drive the real hunt loop. The fixed ground, sight obstruction and native entities are simulated. */
class HuntSimulationTest {
    @TempDir Path dir;
    private final NamespacedKey key = new NamespacedKey("afterstep", "memory");
    private final List<BlockDisplay> parts = new ArrayList<>();
    private World world;
    private Player player;
    private Husk body;
    private Pathfinder path;
    private Location hunter, target;
    private Block stone, air;
    private boolean occluded;
    private int warnings, failAtPiece = -1;
    private double health = 20;

    @BeforeEach void setUp() {
        var server = MockBukkit.mock(new ServerMock() {
            @Override public MobGoals getMobGoals() { return mock(MobGoals.class); }
        });
        var data = server.addPlayer("Subject").getPersistentDataContainer();
        world = mock(World.class);
        WorldBorder border = mock(WorldBorder.class);
        when(world.getWorldBorder()).thenReturn(border);
        when(border.isInside(any(Location.class))).thenReturn(true);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getDifficulty()).thenReturn(Difficulty.NORMAL);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.rayTraceBlocks(any(Location.class), any(Vector.class), anyDouble(), any(FluidCollisionMode.class), anyBoolean()))
                .thenAnswer(call -> occluded ? new RayTraceResult(new Vector(0, 65, 1), stone, null) : null);
        air = mock(Block.class);
        stone = mock(Block.class);
        when(air.isEmpty()).thenReturn(true);
        when(air.isPassable()).thenReturn(true);
        when(air.getType()).thenReturn(Material.AIR);
        when(stone.getType()).thenReturn(Material.STONE);
        BlockData stoneData = mock(BlockData.class);
        SoundGroup sounds = mock(SoundGroup.class);
        when(stone.getBlockData()).thenReturn(stoneData);
        when(stoneData.getSoundGroup()).thenReturn(sounds);
        when(sounds.getStepSound()).thenReturn(Sound.BLOCK_STONE_STEP);
        VoxelShape full = mock(VoxelShape.class);
        when(full.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0, 0, 0, 1, 1, 1)));
        when(stone.getCollisionShape()).thenReturn(full);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> (int) call.getArgument(1) < 64 ? stone : air);
        when(world.getBlockAt(any(Location.class))).thenAnswer(call -> call.getArgument(0, Location.class).getY() < 64 ? stone : air);

        hunter = new Location(world, 0.5, 64, 0.5);
        target = hunter.clone().add(0, 0, 2);
        player = mock(Player.class);
        when(player.getPersistentDataContainer()).thenReturn(data);
        when(player.getWorld()).thenReturn(world);
        when(player.isOnline()).thenReturn(true);
        when(player.isOnGround()).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getLocation()).thenAnswer(call -> target.clone());
        when(player.getEyeLocation()).thenAnswer(call -> target.clone().add(0, 1.62, 0));
        when(player.getHeight()).thenReturn(1.8);
        when(player.getHealth()).thenAnswer(call -> health);
        doAnswer(call -> { warnings++; return null; }).when(player).playSound(any(Location.class),
                eq(Sound.BLOCK_CHAIN_BREAK), eq(SoundCategory.HOSTILE), anyFloat(), anyFloat());

        body = mock(Husk.class);
        path = mock(Pathfinder.class);
        var equipment = mock(EntityEquipment.class);
        var attribute = mock(AttributeInstance.class);
        when(body.getEquipment()).thenReturn(equipment);
        when(body.getAttribute(any(Attribute.class))).thenReturn(attribute);
        when(body.getUniqueId()).thenReturn(UUID.randomUUID());
        when(body.getWorld()).thenReturn(world);
        when(body.getPathfinder()).thenReturn(path);
        when(body.isValid()).thenReturn(true);
        when(body.isOnGround()).thenReturn(true);
        when(body.getLocation()).thenAnswer(call -> hunter.clone());
        when(body.getEyeLocation()).thenAnswer(call -> hunter.clone().add(0, 1.74, 0));
        when(world.spawn(any(Location.class), eq(Husk.class), eq(SpawnReason.CUSTOM), eq(false), any()))
                .thenAnswer(call -> { call.<Consumer<Husk>>getArgument(4).accept(body); return body; });
        when(world.spawn(any(Location.class), eq(BlockDisplay.class), any(Consumer.class))).thenAnswer(call -> {
            BlockDisplay part = mock(BlockDisplay.class);
            parts.add(part);
            Location anchor = call.getArgument(0, Location.class).clone();
            when(part.isValid()).thenReturn(parts.size() != failAtPiece);
            when(part.getWorld()).thenReturn(world);
            when(part.getLocation()).thenAnswer(ignored -> anchor.clone());
            when(part.teleport(any(Location.class))).thenAnswer(move -> {
                Location to = move.getArgument(0);
                anchor.set(to.getX(), to.getY(), to.getZ());
                return true;
            });
            call.<Consumer<BlockDisplay>>getArgument(2).accept(part);
            return part;
        });
    }

    @AfterEach void tearDown() { MockBukkit.unmock(); }

    private Hunt spawn() throws Exception {
        Path config = dir.resolve("config.yml");
        Files.writeString(config, "hunt: {lose-trail-after: 6, lunge: false, darkness: false}");
        return Hunt.create(player, hunter.clone(), Settings.load(config.toFile()), key);
    }

    private Hunt windUp() throws Exception {
        Hunt hunt = spawn();
        hunt.hurt(1, true);
        for (int i = 0; warnings == 0 && i < 25; i++) assertNull(hunt.tick(new PathBudget(2)));
        assertEquals(1, warnings, "player should hear exactly one warning before the strike");
        return hunt;
    }

    @Test void fullyTrackedSwingWaitsTenTicksAndCreditsOnlyRealDamage() throws Exception {
        Hunt hunt = windUp();
        doAnswer(hit -> {
            assertTrue(hunt.delivering());
            health -= hit.getArgument(0, Double.class);
            return null;
        }).when(player).damage(anyDouble(), same(body));
        for (int i = 1; i < Strike.WINDUP; i++) assertNull(hunt.tick(new PathBudget(2)));
        assertEquals(20, health);
        assertNull(hunt.tick(new PathBudget(2)));
        assertFalse(hunt.delivering());
        assertEquals(14, health);
        assertTrue(hunt.memory().contains("1 hits"));
        hunt.close(Hunt.End.CANCELLED);
        assertEquals(1, Memory.load(player, key).dodge.observations());
    }

    @Test void takingCoverDuringWindupBlocksDamageAndCancelsDodgeObservation() throws Exception {
        Hunt hunt = windUp();
        occluded = true;
        for (int i = 0; i < Strike.WINDUP; i++) assertNull(hunt.tick(new PathBudget(2)));
        verify(player, never()).damage(anyDouble(), same(body));
        hunt.close(Hunt.End.CANCELLED);
        assertEquals(0, Memory.load(player, key).dodge.observations());
    }

    @Test void aStrongHitInterruptsTheSwingAndSuppressesImmediateRetaliation() throws Exception {
        Hunt hunt = windUp();
        hunt.hurt(2, true);
        for (int i = 0; i < 20; i++) assertNull(hunt.tick(new PathBudget(2)));
        assertEquals(1, warnings);
        verify(player, never()).damage(anyDouble(), same(body));
        hunt.close(Hunt.End.SLAIN);
        assertTrue(Memory.load(player, key).summary().contains("1 hunters slain"));
    }

    @Test void losingTheTrailEndsOneSearchAndRemovesEveryPieceOnlyOnce() throws Exception {
        occluded = true;
        target.add(0, 0, 15);
        Hunt hunt = spawn();
        for (int age = 1; age < 120; age++) {
            if (age < 10) hunter.add(0, 0, 0.2);
            assertNull(hunt.tick(new PathBudget(1)));
            if (age == 90) assertTrue(hunt.status().contains("searching"));
        }
        assertEquals(Hunt.End.ESCAPED, hunt.tick(new PathBudget(1)));
        verify(path, atLeastOnce()).findPath(any(Location.class));
        hunt.close(Hunt.End.ESCAPED);
        hunt.close(Hunt.End.CANCELLED);
        assertEquals(24, parts.size());
        for (BlockDisplay part : parts) {
            verify(part, atLeastOnce()).setTransformation(any());
            verify(part).remove();
        }
        verify(body).remove();
        assertTrue(Memory.load(player, key).summary().contains("1 escapes"));
    }

    @Test void missingPieceEndsHuntBeforeAnyAttack() throws Exception {
        Hunt hunt = spawn();
        when(parts.getFirst().isValid()).thenReturn(false);
        assertEquals(Hunt.End.CANCELLED, hunt.tick(new PathBudget(1)));
        verify(player, never()).damage(anyDouble(), same(body));
        hunt.close(Hunt.End.CANCELLED);
    }

    @Test void refusedDisplayCleansUpPartialRigAndBody() {
        failAtPiece = 9;
        assertThrows(IllegalStateException.class, this::spawn);
        assertEquals(9, parts.size());
        for (BlockDisplay part : parts) verify(part).remove();
        verify(body).remove();
        assertFalse(player.getPersistentDataContainer().has(key));
    }
}
