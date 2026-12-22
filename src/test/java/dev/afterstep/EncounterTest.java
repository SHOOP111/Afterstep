package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

class EncounterTest {
    @Test void readsOnlyThePermittedNumberOfPathsPerTick() {
        var budget = new PathBudget(2);
        assertTrue(budget.available());
        assertTrue(budget.acquire());
        assertTrue(budget.acquire());
        assertFalse(budget.available());
        assertFalse(budget.acquire());
        assertFalse(budget.acquire());
    }

    @Test void impactRespectsCoverDirectionReachAndWorld() {
        var server = MockBukkit.mock();
        try {
            var world = server.addSimpleWorld("caves");
            Location root = new Location(world, 0, 64, 0);
            Vector aim = new Vector(0, 0, 1);
            Location edge = root.clone().add(0, 0, 2.76);
            assertTrue(Strike.connects(root, edge, aim, true));
            assertFalse(Strike.connects(root, edge, aim, false));
            assertFalse(Strike.connects(root, edge.clone().add(0, 0.1, 0), aim, true));
            assertFalse(Strike.connects(root, root.clone().add(2, 0, 0), aim, true));
            assertFalse(Strike.connects(root, root.clone().add(0, 0, -1), aim, true));
            assertFalse(Strike.connects(root, new Location(server.addSimpleWorld("other"), 0, 64, 1), aim, true));
            assertTrue(Strike.connects(root, root, aim, true));
            assertEquals(new Vector(0, 0, 1), aim);
        } finally {
            MockBukkit.unmock();
        }
    }

    @Test void dodgesRequireEvidenceAndAreBoundedPerAttackType() throws Exception {
        var dodges = new DodgeModel();
        var start = new Location(null, 0, 0, 0);
        var facing = new Vector(0, 0, 1);
        var sidestep = start.clone().add(-2.5, 0, 0);
        for (int i = 0; i < 2; i++) dodges.observe(true, start, sidestep, facing);
        assertEquals(0, dodges.lead(true, 1));
        dodges.observe(true, start, sidestep, facing);
        dodges.observe(true, start, start.clone().add(10, 0, 0), facing);
        assertEquals(3, dodges.observations());
        assertEquals(0.39, dodges.lead(true, 1), 1e-8);
        assertEquals(0, dodges.lead(false, 1));
        var bytes = new ByteArrayOutputStream();
        dodges.write(new DataOutputStream(bytes));
        var copy = new DodgeModel();
        copy.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(dodges.lead(true, 3), copy.lead(true, 3), 1e-6);
    }

    @Test void glancePredictionFiresOncePerUninterruptedTrack() {
        var attention = new Attention();
        for (int step = 0; step < 100; step += 25) {
            attention.observe(true, true, step, true);
            attention.observe(true, true, step + 3, true);
            attention.observe(true, false, step + 6, true);
            attention.observe(true, true, step + 18, true);
        }
        assertEquals(4, attention.checks());
        attention.observe(true, true, 100, false);
        attention.observe(true, false, 103, false);
        assertFalse(attention.anticipate(103));
        assertTrue(attention.anticipate(108));
        assertFalse(attention.anticipate(109));
        attention.observe(false, false, 110, false);
        assertFalse(attention.anticipate(111));
        assertEquals(4, attention.checks());
    }

    @Test void inverseKinematicsHandlesParallelPolesAndLimitsReach() {
        Vector origin = new Vector();
        Vector end = new Vector(0, -0.8, 0);
        Vector midpoint = Gait.joint(origin, end, new Vector(0, -1, 0), 0.5);
        assertEquals(0.5, midpoint.distance(origin), 1e-9);
        assertEquals(0.5, midpoint.distance(end), 1e-9);
        assertEquals(1, Gait.limitReach(origin, new Vector(0, 0, 10), 1).length(), 1e-9);
        assertEquals(0.5, Gait.joint(origin, origin, new Vector(1, 0, 0), 0.5).length(), 1e-9);
    }
}
