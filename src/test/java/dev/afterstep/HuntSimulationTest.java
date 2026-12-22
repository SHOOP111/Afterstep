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
import org.bukkit.block.data.type.Door;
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

    // MockBukkit 4.39 inherits a raw getBanList(Type) signature. This fixture never uses ban lists.
    @SuppressWarnings("unchecked")
    private static final class HuntServer extends ServerMock {
        @Override public MobGoals getMobGoals() { return mock(MobGoals.class); }
    }

    @BeforeEach void setUp() {
        var server = MockBukkit.mock(new HuntServer());
        var data = server.addPlayer("Subject").getPersistentDataContainer();
        world = mock(World.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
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
        when(world.spawn(any(Location.class), eq(BlockDisplay.class),
                org.mockito.ArgumentMatchers.<Consumer<BlockDisplay>>any())).thenAnswer(call -> {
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

    @Test void switchingToSpectatorAbortsAnAlreadyCommittedAttack() throws Exception {
        Hunt hunt = windUp();
        when(player.getGameMode()).thenReturn(GameMode.SPECTATOR);
        assertEquals(Hunt.End.CANCELLED, hunt.tick(new PathBudget(1)));
        hunt.close(Hunt.End.CANCELLED);
        verify(player, never()).damage(anyDouble(), same(body));
        assertEquals(0, Memory.load(player, key).dodge.observations());
    }

    @Test void refusedDisplayCleansUpPartialRigAndBody() {
        failAtPiece = 9;
        assertThrows(IllegalStateException.class, this::spawn);
        assertEquals(9, parts.size());
        for (BlockDisplay part : parts) verify(part).remove();
        verify(body).remove();
        assertFalse(player.getPersistentDataContainer().has(key));
    }

    @Test void footingFollowsTheCollisionSurfaceEvenOnASlabOrFence() {
        assertSame(stone, Terrain.footing(target));
        assertNull(Terrain.footing(target.clone().add(0, 0.4, 0)));
        VoxelShape shape = stone.getCollisionShape();
        when(shape.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0, 0, 0, 1, 0.5, 1)));
        assertNull(Terrain.footing(target));
        assertSame(stone, Terrain.footing(target.clone().subtract(0, 0.5, 0)));
        assertEquals(63.5, Terrain.floor(target, 1, 1).getY());
        when(shape.getBoundingBoxes()).thenReturn(List.of(new BoundingBox(0.4, 0, 0.4, 0.6, 1.5, 0.6)));
        assertSame(stone, Terrain.footing(target.clone().add(0, 0.5, 0)));
        assertNull(Terrain.floor(target, 1, 1), "narrow fences cannot be spawn sites");
    }

    @Test void missingChunksBlockSightAndFootstepsWithoutAWorldRead() {
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        assertNull(Terrain.footing(target));
        assertNull(Terrain.floor(target, 1, 2));
        assertFalse(Terrain.clear(hunter, target));
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        verify(world, never()).rayTraceBlocks(any(Location.class), any(Vector.class), anyDouble(), any(), anyBoolean());
    }

    @Test void uninterruptedMovementProjectsForwardThenSettlesAfterLosingSight() throws Exception {
        Memory memory = Memory.load(player, key);
        Path config = dir.resolve("trail.yml");
        Files.writeString(config, "hunt: {echoes: false}");
        Settings settings = Settings.load(config.toFile());
        Trail trail = new Trail(player, memory, new Echoes(player, settings), settings);
        Vector gaze = new Vector(0, 0, 1);
        for (int now = 1; now <= 31; now++) {
            target.add(0, 0, 0.18);
            trail.sample(body, player, gaze, now);
        }
        assertTrue(trail.visible());
        assertTrue(memory.motion.observations() >= 2);
        occluded = true;
        trail.sample(body, player, gaze, 34);
        assertFalse(trail.visible());
        assertTrue(trail.guess(54, 0).getZ() > target.getZ());
        assertTrue(trail.guess(160, 0).getZ() >= trail.guess(54, 0).getZ());
        assertTrue(trail.guess(160, 0).distance(trail.guess(310, 0)) < 0.1);
        assertTrue(trail.noise(body, hunter.clone().add(4, 0, 0), 27, Sound.ENTITY_ARROW_HIT, true, 161));
        assertTrue(trail.diverted(162));
        assertFalse(trail.diverted(203));
        assertTrue(trail.guess(162, 10).getX() > 3);
        occluded = false;
        trail.sample(body, player, gaze, 163);
        assertFalse(trail.diverted(163));
        assertEquals(0, trail.guess(163, 0).distance(target), 1e-8);
    }

    @Test void knockingOnlyContinuesWhileTheClosedDoorBlocksTheTrail() throws Exception {
        Block barrier = mock(Block.class);
        Door data = mock(Door.class);
        SoundGroup sounds = mock(SoundGroup.class);
        Location doorAt = hunter.clone().add(0, 1, 1);
        when(barrier.getBlockData()).thenReturn(data);
        when(barrier.getLocation()).thenAnswer(call -> doorAt.clone());
        when(data.getSoundGroup()).thenReturn(sounds);
        when(sounds.getHitSound()).thenReturn(Sound.BLOCK_WOOD_HIT);
        when(world.rayTraceBlocks(any(Location.class), any(Vector.class), anyDouble(), any(FluidCollisionMode.class), anyBoolean()))
                .thenReturn(new RayTraceResult(new Vector(0, 65, 1), barrier, null));
        Path config = dir.resolve("door.yml");
        Files.writeString(config, "hunt: {knock: true}");
        Echoes echoes = new Echoes(player, Settings.load(config.toFile()));
        DoorEncounter door = new DoorEncounter();
        for (int now = 0; now < 12; now++) assertTrue(door.tick(hunter, target, now, true, echoes));
        assertEquals(1, door.reach(11), 1e-8);
        verify(player, times(2)).playSound(any(Location.class), eq(Sound.BLOCK_WOOD_HIT),
                eq(SoundCategory.HOSTILE), anyFloat(), anyFloat());
        when(data.isOpen()).thenReturn(true);
        assertFalse(door.tick(hunter, target, 12, true, echoes));
        assertEquals(0, door.reach(12));
        verify(data, never()).setOpen(anyBoolean());
    }

    @Test void synchronousDeathIsResolvedAfterTheDamageCallReturns() throws Exception {
        Hunt hunt = windUp();
        doAnswer(call -> {
            hunt.death(false, true);
            return null;
        }).when(player).damage(anyDouble(), same(body));
        for (int i = 1; i < Strike.WINDUP; i++) assertNull(hunt.tick(new PathBudget(2)));
        assertEquals(Hunt.End.CAUGHT, hunt.tick(new PathBudget(2)));
        assertFalse(hunt.resolving());
        hunt.close(Hunt.End.CAUGHT);
        assertTrue(Memory.load(player, key).summary().contains("1 hits"));
    }

    @Test void aHiddenDecoyClearsSpatialRecallAndCannotTrainAFakeRoute() throws Exception {
        var memory = Memory.load(player, key);
        target.add(0, 0, 7);
        for (int t = 0; t < 60; t += 10) {
            memory.routes.see(target, t);
            memory.routes.see(target.clone().add(4, 0, 0), t + 3);
        }
        Path file = dir.resolve("routes.yml");
        Files.writeString(file, "learning: {enabled: false}");
        var settings = Settings.load(file.toFile());
        var trail = new Trail(player, memory, new Echoes(player, settings), settings);
        var gaze = new Vector(0, 0, 1);
        trail.sample(body, player, gaze, 1);
        assertTrue(trail.route(1).confidence() > 0.5);
        occluded = true;
        trail.sample(body, player, gaze, 4);
        assertNull(trail.sight());
        assertTrue(trail.noise(body, hunter.clone().add(6, 0, 0), 27, Sound.ENTITY_ARROW_HIT, true, 5));
        assertEquals(0, trail.route(5).confidence());
        assertEquals(1, memory.routes.size());
        assertTrue(memory.routes.recall(target).confidence() > 0.5);
    }

    @Test void suspenseTracksVisibleReactionsAndAbortsAtTheFirstOcclusion() throws Exception {
        target.add(0, 0, 7);
        Path file = dir.resolve("gestures.yml");
        Files.writeString(file, "hunt: {volume: 0}");
        var settings = Settings.load(file.toFile());
        var memory = Memory.load(player, key);
        Echoes sound = new Echoes(player, settings);
        var trail = new Trail(player, memory, sound, settings);
        var gaze = new Vector(0, 0, 1);
        for (int t = 76; t <= 103; t += 3) {
            if (t == 85) target.setYaw(180);
            trail.sample(body, player, gaze, t);
            memory.suspense.tick(hunter, trail, t, 9, true, settings, sound);
            if (t == 76) assertEquals("holding still", memory.suspense.label());
            if (t == 88) assertTrue(memory.suspense.gesture(t) > 0.9);
        }
        assertEquals(1, memory.suspense.performances());
        assertTrue(memory.suspense.attention() > 0.4);
        assertFalse(memory.suspense.holding());
        trail.sample(body, player, gaze, 502);
        memory.suspense.tick(hunter, trail, 502, 9, true, settings, sound);
        assertTrue(memory.suspense.holding());
        occluded = true;
        trail.sample(body, player, gaze, 505);
        memory.suspense.tick(hunter, trail, 505, 9, true, settings, sound);
        assertFalse(memory.suspense.holding());
        assertEquals(1, memory.suspense.performances());
        verify(player, never()).playSound(any(Location.class), any(Sound.class), any(SoundCategory.class), anyFloat(), anyFloat());
    }

    @Test void cornerProbeFindsTheSightBoundaryAndWithdrawsWhenSpotted() {
        target.add(0, 0, 9);
        when(world.rayTraceBlocks(any(Location.class), any(Vector.class), anyDouble(), any(FluidCollisionMode.class), anyBoolean()))
                .thenAnswer(call -> {
                    Location start = call.getArgument(0);
                    Vector aim = call.getArgument(1);
                    return start.getZ() > 10 && aim.getX() < 0
                            ? new RayTraceResult(new Vector(0, 65, 3), stone, null) : null;
                });
        Vantage peek = new Vantage();
        peek.prepare(hunter, target, 1);
        Location covered = peek.goal(hunter, 0, true, 0);
        assertTrue(covered.getX() < target.getX());
        assertEquals(covered, peek.goal(covered, 5, true, 0));
        assertEquals(covered, peek.goal(covered, 14, true, 0));
        assertTrue(peek.goal(covered, 21, true, 0).getX() >= target.getX());
        assertTrue(peek.exposed());
        assertEquals(covered, peek.goal(hunter, 28, true, 6));
        assertFalse(peek.exposed());
        assertEquals(covered, peek.goal(hunter, 70, true, 0));
        verifyNoInteractions(path);
    }

    @Test void openGroundProbeHasFixedAnchorsAndNeedsNoUnloadedWorldReads() {
        target.add(0, 0, 9);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        Vantage peek = new Vantage();
        peek.prepare(hunter, target, 1);
        Location start = peek.goal(hunter, 0, false, 0);
        assertNotEquals(start, peek.goal(start, 9, false, 0));
        assertEquals(start, peek.goal(hunter.clone().add(5, 0, 4), 35, false, 0));
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
        verifyNoInteractions(path);
    }

    private Hunt withSavedPlan(boolean learn) throws Exception {
        target.add(0, 0, 7);
        Memory memory = Memory.load(player, key);
        int away = Policy.context(9, true, false, false, true);
        int watching = Policy.context(9, true, true, false, true);
        for (int i = 0; i < 12; i++) {
            memory.policy.observe(away, Tactic.SHADOW, 2, watching, 3);
            memory.policy.observe(watching, Tactic.FEINT, 2, Policy.END, 3);
            memory.plans.observe(away, Tactic.SHADOW, 3, Reaction.GLANCE, 0.4, false, false, true, 1);
            memory.plans.observe(watching, Tactic.FEINT, 1, Reaction.RETREAT, 1.7, true, false, true, 1);
        }
        memory.save(player, key);
        Path file = dir.resolve("learned.yml");
        Files.writeString(file, "learning: {enabled: " + learn + ", exploration: 0}\nhunt: {darkness: false}");
        return Hunt.create(player, hunter.clone(), Settings.load(file.toFile()), key);
    }

    @Test void savedPlanDrivesARealDirectorTransitionOnTheObservedLookBack() throws Exception {
        Hunt hunt = withSavedPlan(true);
        for (int tick = 1; tick <= 21; tick++) {
            if (tick == 7) target.setYaw(180);
            assertNull(hunt.tick(new PathBudget(1)));
            if (tick == 1) {
                assertTrue(hunt.status().contains("shadow"));
                assertTrue(hunt.status().contains("plan 1/2"));
            }
        }
        assertTrue(hunt.status().contains("feint"), hunt.status());
        assertTrue(hunt.status().contains("plan 2/2"));
        assertEquals(0, warnings, "a plan cannot bypass the opening");
        hunt.close(Hunt.End.ESCAPED);
        Memory saved = Memory.load(player, key);
        assertEquals(1, saved.plans.completed());
        assertFalse(saved.plans.active());
        assertTrue(saved.episodes.latest().contains("escaped"));
    }

    @Test void teleportAbortsThePlanAndFrozenLearningPreservesTheProfile() throws Exception {
        Hunt hunt = withSavedPlan(false);
        String before = Memory.load(player, key).summary();
        assertNull(hunt.tick(new PathBudget(1)));
        assertTrue(hunt.status().contains("plan 1/2"));
        hunt.teleported();
        assertFalse(hunt.status().contains("plan "));
        occluded = true;
        for (int i = 0; i < 20; i++) assertNull(hunt.tick(new PathBudget(1)));
        assertFalse(hunt.status().contains("plan "));
        hunt.close(Hunt.End.ESCAPED);
        assertEquals(before, Memory.load(player, key).summary());
    }
}
