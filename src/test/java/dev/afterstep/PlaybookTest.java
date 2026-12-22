package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

class PlaybookTest {
    private static final int WATCHED = Policy.context(8, true, true, false, true);
    private static final int MOVING = Policy.context(8, true, false, true, true);
    private final Playbook book = new Playbook();
    private final Policy model = new Policy();
    private final Adaptation adaptation = new Adaptation();
    private final double[] scores = new double[Tactic.ALL.length];
    private final Random random = new Random(11235);

    private void example(Tactic first, Reaction gate, Tactic last, double outcome) {
        book.observe(WATCHED, first, 3, gate, 0.1, false, false, true, 1);
        book.observe(MOVING, last, 2, Reaction.UNKNOWN, outcome, true, false, true, 1);
    }

    private Playbook.Choice choose(boolean vary) {
        return book.select(WATCHED, scores, model, adaptation, vary, true, true, random);
    }

    @Test void learnsSequenceAndChecksTheObservedReactionBeforeFollowingThrough() {
        example(Tactic.LURE, Reaction.BAITED, Tactic.RUSH, 1.9);
        assertEquals("lure → rush", book.favorite());
        assertTrue(book.insights().contains("lure [turned toward the lure] → rush"));
        assertEquals(new Playbook.Choice(Tactic.LURE, 3), choose(false));
        assertEquals(Reaction.BAITED, book.expected());
        book.observe(WATCHED, Tactic.LURE, 3, Reaction.BAITED, 0.2, false, false, true, 1);
        assertEquals(new Playbook.Choice(Tactic.RUSH, 2), book.follow(scores));
        book.observe(MOVING, Tactic.RUSH, 2, Reaction.UNKNOWN, 2.2, true, false, true, 1);
        assertEquals(1, book.completed());
        assertFalse(book.active());
        assertNotNull(choose(false));
        book.observe(WATCHED, Tactic.LURE, 3, Reaction.STEADY, 0, false, false, true, 1);
        assertNull(book.follow(scores));
        assertFalse(book.active());
        assertEquals(1, book.completed());
    }

    @Test void illegalFollowupsCannotOverrideStaminaOrCooldownAndDisabledLuresAreExcluded() {
        example(Tactic.FEINT, Reaction.GLANCE, Tactic.RUSH, 2);
        assertNotNull(choose(false));
        book.observe(WATCHED, Tactic.FEINT, 3, Reaction.GLANCE, 0, false, false, true, 1);
        scores[Tactic.RUSH.ordinal()] = Double.NEGATIVE_INFINITY;
        assertNull(book.follow(scores));
        assertFalse(book.active());
        var onlyLure = new Playbook();
        onlyLure.observe(WATCHED, Tactic.FADE, 3, Reaction.GLANCE, 0, false, false, true, 1);
        onlyLure.observe(MOVING, Tactic.LURE, 0, Reaction.BAITED, 1.7, true, false, true, 1);
        assertNull(onlyLure.select(WATCHED, scores, model, adaptation, false, true, false, random));
    }

    @Test void changingHabitsRetireTheOldPlanAndPromoteAnAlternative() {
        for (int i = 0; i < 12; i++) example(Tactic.LURE, Reaction.BAITED, Tactic.RUSH, 2);
        assertEquals(Tactic.LURE, choose(false).move());
        for (int i = 0; i < 8; i++) {
            if (book.active()) book.observe(WATCHED, Tactic.LURE, 3, Reaction.STEADY, -0.5, false, false, true, 1);
            assertFalse(book.active());
            book.reset();
            choose(false);
        }
        assertFalse(book.active(), "when the setup stops working it must stop winning selection");
        for (int i = 0; i < 5; i++) example(Tactic.PEEK, Reaction.ADVANCE, Tactic.HOOK_RIGHT, 1.45);
        assertEquals(Tactic.PEEK, choose(false).move());
        assertEquals("peek → hook right", book.favorite());
    }

    @Test void aWinningSequenceLosesValueWhenTheSameSetupStartsFailingAtTheEnd() {
        for (int i = 0; i < 10; i++) example(Tactic.FEINT, Reaction.RETREAT, Tactic.RUSH, 1.7);
        for (int i = 0; i < 10; i++) example(Tactic.FEINT, Reaction.RETREAT, Tactic.RUSH, -1.7);
        assertNull(choose(false));
    }

    @Test void foresightEvaluatesDivergingFuturesWithoutInflatingRealEvidence() {
        var good = Playbook.Plan.of(Tactic.LURE, Tactic.INTERCEPT);
        var bad = Playbook.Plan.of(Tactic.LURE, Tactic.RUSH);
        assertEquals(0, model.forecast(WATCHED, good));
        for (int i = 0; i < 25; i++) {
            model.observe(WATCHED, Tactic.LURE, 0, MOVING, 4);
            model.observe(MOVING, Tactic.INTERCEPT, 1.7, Policy.END, 4);
            model.observe(MOVING, Tactic.RUSH, -1.7, Policy.END, 4);
        }
        int before = model.replays();
        assertTrue(model.forecast(WATCHED, good) > 1);
        assertTrue(model.forecast(WATCHED, bad) < -1);
        assertEquals(75, model.decisions());
        assertEquals(before, model.replays());
        assertEquals(25, model.samples(MOVING, Tactic.RUSH));
        var terminal = Playbook.Plan.of(Tactic.INTERCEPT, Tactic.RUSH);
        assertEquals(1.7 * 25 / 26.5, model.forecast(MOVING, terminal), 1e-6);
    }

    @Test void planningCanPreferTheBetterContinuationOfTheSameOpener() {
        example(Tactic.LURE, Reaction.BAITED, Tactic.FADE, 1);
        example(Tactic.LURE, Reaction.BAITED, Tactic.INTERCEPT, 1);
        for (int i = 0; i < 20; i++) {
            model.observe(WATCHED, Tactic.LURE, 0, MOVING, 0);
            model.observe(MOVING, Tactic.INTERCEPT, -2, Policy.END, 0);
            model.observe(MOVING, Tactic.FADE, 2, Policy.END, 0);
        }
        assertEquals(Tactic.LURE, choose(false).move());
        book.observe(WATCHED, Tactic.LURE, 3, Reaction.BAITED, 0, false, false, true, 1);
        assertEquals(Tactic.FADE, book.follow(scores).move());
    }

    @Test void variantsOnlyEnterTheLibraryAfterAnActualOutcome() {
        example(Tactic.SHADOW, Reaction.RETREAT, Tactic.HOOK_LEFT, 1.8);
        example(Tactic.SHADOW, Reaction.RETREAT, Tactic.HOOK_RIGHT, 1.3);
        int initial = book.size();
        for (int i = 0; i < 40; i++) {
            assertEquals(Tactic.SHADOW, choose(true).move());
            book.reset();
        }
        assertEquals(initial, book.size());
        assertEquals(40, book.variants());
        assertEquals(0, book.completed());
        assertEquals(0, model.decisions());
    }

    @Test void disruptionsAndSeparateEncountersNeverCreateSyntheticChains() {
        book.observe(WATCHED, Tactic.SHADOW, 1, Reaction.GLANCE, 1, false, true, true, 1);
        book.observe(WATCHED, Tactic.FADE, 1, Reaction.ADVANCE, 1, true, false, true, 1);
        book.observe(WATCHED, Tactic.FEINT, 1, Reaction.GLANCE, 1, true, false, true, 1);
        assertEquals(0, book.size());
        Arrays.fill(scores, Double.NEGATIVE_INFINITY);
        assertNull(choose(false));
    }

    @Test void frozenProfilesCanExecuteWithoutModifyingTheirSavedBytes() throws IOException {
        example(Tactic.PEEK, Reaction.ADVANCE, Tactic.FADE, 2);
        byte[] original = bytes(book);
        var restored = new Playbook();
        restored.read(new DataInputStream(new ByteArrayInputStream(original)));
        assertNotNull(restored.select(WATCHED, scores, model, adaptation, true, false, true, random));
        restored.observe(WATCHED, Tactic.PEEK, 1, Reaction.ADVANCE, 0, false, false, false, 1);
        assertEquals(Tactic.FADE, restored.follow(scores).move());
        restored.observe(MOVING, Tactic.FADE, 1, Reaction.UNKNOWN, 2, true, false, false, 1);
        assertArrayEquals(original, bytes(restored));
        original[18] = 0;
        original[19] = 0;
        assertThrows(IOException.class, () -> new Playbook().read(new DataInputStream(new ByteArrayInputStream(original))));
    }

    private static byte[] bytes(Playbook value) throws IOException {
        var bytes = new ByteArrayOutputStream();
        value.write(new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    @Test void composesNewPlanFromSeparatelyObservedStepsAndOnlyRetainsRealTrials() {
        for (int i = 0; i < 14; i++) {
            model.observe(WATCHED, Tactic.FADE, 0.15, MOVING, 0);
            model.observe(MOVING, Tactic.HOOK_RIGHT, 1.4, Policy.END, 0);
        }
        assertNull(choose(false));
        assertEquals(Tactic.FADE, choose(true).move());
        assertEquals(0, book.size());
        assertEquals(1, book.variants());
        book.observe(WATCHED, Tactic.FADE, 2, Reaction.ADVANCE, 0.2, false, false, true, 1);
        assertEquals(Tactic.HOOK_RIGHT, book.follow(scores).move());
        book.observe(MOVING, Tactic.HOOK_RIGHT, 1, Reaction.RETREAT, 1.1, true, false, true, 1);
        assertEquals("fade → hook right", book.favorite());
        assertEquals(1, book.completed());
        assertEquals(28, model.decisions());
    }

    @Test void negativeTransferLowersTheBorrowedPlansPriorityWithoutInventingLocalWins() {
        example(Tactic.LURE, Reaction.BAITED, Tactic.INTERCEPT, 1.95);
        int differentLight = WATCHED ^ 1;
        assertNotNull(book.select(differentLight, scores, model, adaptation, false, true, true, random));
        book.observe(differentLight, Tactic.LURE, 3, Reaction.BAITED, 0, false, false, true, 1);
        assertEquals(Tactic.INTERCEPT, book.follow(scores).move());
        book.observe(MOVING, Tactic.INTERCEPT, 2, Reaction.UNKNOWN, -2.5, true, false, true, 1);
        assertEquals(1, book.size());
        scores[Tactic.SHADOW.ordinal()] = 0.32;
        assertNull(book.select(differentLight, scores, model, adaptation, false, true, true, random));
    }

    @Test void fourMovePlanReplaysItsIndividualReactionsAndStylesAfterReload() throws IOException {
        Tactic[] moves = {Tactic.PEEK, Tactic.SHADOW, Tactic.FEINT, Tactic.RUSH};
        Reaction[] gates = {Reaction.GLANCE, Reaction.RETREAT, Reaction.ADVANCE, Reaction.UNKNOWN};
        for (int i = 0; i < moves.length; i++) {
            book.observe(i == 0 ? WATCHED : MOVING, moves[i], i, gates[i], i == 3 ? 2 : 0, i == 3, false, true, 1);
        }
        var restored = new Playbook();
        restored.read(new DataInputStream(new ByteArrayInputStream(bytes(book))));
        for (int i = 0; i < moves.length; i++) {
            int s = i == 0 ? WATCHED : MOVING;
            var picked = restored.select(s, scores, model, adaptation, false, true, true, random);
            assertEquals(new Playbook.Choice(moves[i], i), picked);
            assertEquals(gates[i], restored.expected());
            restored.observe(s, moves[i], i, gates[i], 0.4, i == 3, false, true, 1);
        }
        assertEquals(1, restored.completed());
        assertFalse(restored.active());
    }
}
