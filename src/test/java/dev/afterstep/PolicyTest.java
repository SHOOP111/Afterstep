package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

class PolicyTest {
    @Test void allContextsStayDistinctAndOutsideTheTerminalState() {
        var contexts = new HashSet<Integer>();
        for (int distance : new int[]{4, 5, 13}) {
            for (boolean dark : new boolean[]{true, false}) {
                contexts.add(Policy.context(distance, false, false, false, dark));
                contexts.add(Policy.context(distance, true, true, false, dark));
                contexts.add(Policy.context(distance, true, false, true, dark));
                contexts.add(Policy.context(distance, true, false, false, dark));
            }
        }
        assertEquals(Policy.END, contexts.size());
        assertTrue(contexts.stream().allMatch(n -> n >= 0 && n < Policy.END));
    }

    @Test void recursiveCreditReachesAnEarlierSetupWithoutInventingVisits() {
        Policy policy = new Policy();
        policy.observe(0, Tactic.FEINT, 0, 1, 4);
        policy.observe(1, Tactic.HOOK_LEFT, 0, 2, 4);
        policy.observe(2, Tactic.RUSH, 2, Policy.END, 4);
        assertTrue(policy.value(0, Tactic.FEINT) > 0);
        assertTrue(policy.value(1, Tactic.HOOK_LEFT) > 0);
        assertTrue(policy.replays() > 0);
        assertEquals(1, policy.samples(0, Tactic.FEINT));
        assertEquals(3, policy.decisions());
    }

    @Test void recentChoicesShareFailureEvenWhenUntriedMovesStillScoreZero() {
        Policy policy = new Policy();
        policy.observe(4, Tactic.AMBUSH, 0, 5, 6);
        policy.observe(5, Tactic.RUSH, -2, Policy.END, 6);
        assertTrue(policy.value(4, Tactic.AMBUSH) < 0);
        assertEquals(0, policy.value(5, Tactic.SHADOW));
        double old = policy.value(4, Tactic.AMBUSH);
        policy.observe(6, Tactic.LURE, 1, Policy.END, 6);
        assertEquals(old, policy.value(4, Tactic.AMBUSH), "terminal states clear traces");
    }

    @Test void depthZeroOnlyLearnsFromTheCurrentAction() {
        Policy policy = new Policy();
        policy.observe(0, Tactic.AMBUSH, 0, 1, 0);
        policy.observe(1, Tactic.RUSH, 1, Policy.END, 0);
        assertEquals(0, policy.value(0, Tactic.AMBUSH));
        assertTrue(policy.value(1, Tactic.RUSH) > 0);
        assertEquals(0, policy.replays());
    }

    @Test void cyclicTransitionsStayBoundedAndSurviveSnapshotCompression() throws IOException {
        Policy policy = new Policy();
        for (int i = 0; i < 1600; i++) {
            int before = policy.replays();
            int state = i % 7;
            Tactic move = Tactic.values()[i % Tactic.values().length];
            policy.observe(state, move, i % 3 == 0 ? 500 : -300, (state + 1) % 7, 6);
            assertTrue(policy.replays() - before <= 18);
            assertTrue(Math.abs(policy.value(state, move)) <= 6);
        }
        var buffer = new ByteArrayOutputStream();
        policy.write(new DataOutputStream(buffer));
        Policy copy = new Policy();
        copy.read(new DataInputStream(new ByteArrayInputStream(buffer.toByteArray())));
        assertEquals(1600, copy.decisions());
        assertEquals(policy.replays(), copy.replays());
        for (int state = 0; state < Policy.END; state++) {
            for (Tactic move : Tactic.values()) {
                assertEquals(policy.samples(state, move), copy.samples(state, move));
                assertEquals(policy.value(state, move), copy.value(state, move), 0.000001);
            }
        }
    }

    @Test void invalidMarkersAreRejectedAndCountersSaturate() {
        byte[] bytes = new byte[9];
        bytes[8] = 2;
        assertThrows(IOException.class, () -> new Policy().read(new DataInputStream(new ByteArrayInputStream(bytes))));
        assertEquals(Integer.MAX_VALUE, Policy.increment(Integer.MAX_VALUE));
    }
}
