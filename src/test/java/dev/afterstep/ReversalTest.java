package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Isolate the playbook. Both hunters start with the same experience, legal actions, sensor
 * inputs and random outcome draws. The only change between the two arms is continued learning.
 * This is a two-choice task with scripted rewards. It makes no claim about real players. */
class ReversalTest {
    private static final int START = Policy.context(10, true, true, false, true);
    private static final int TURN = Policy.context(8, true, false, true, true);
    private static final int RUNS = 32, ROUNDS = 60;
    private static final class Subject {
        private final Playbook plans = new Playbook();
        private final Policy model = new Policy();
        private final Adaptation rates = new Adaptation();
        private final double[] scores = new double[Tactic.ALL.length];
        private final Random random;
        private final boolean learn;

        Subject(int seed, boolean learn) {
            random = new Random(seed);
            this.learn = learn;
            Arrays.fill(scores, Double.NEGATIVE_INFINITY);
            // Previous encounters favored rushing after a successful feint.
            for (int i = 0; i < 12; i++) {
                experience(Tactic.RUSH, true);
                experience(Tactic.HOOK_LEFT, i % 3 == 0);
            }
        }

        private void experience(Tactic second, boolean success) {
            plans.observe(START, Tactic.FEINT, 0, Reaction.RETREAT, 0, false, false, true, 1);
            plans.observe(TURN, second, 0, Reaction.UNKNOWN, success ? 1.5 : -1.5, true, false, true, 1);
        }

        boolean trial(double outcome, boolean randomLeft) {
            scores[Tactic.FEINT.ordinal()] = 1;
            var choice = plans.select(START, scores, model, rates, false, learn, false, random);
            if (choice != null) assertEquals(Tactic.FEINT, choice.move());
            plans.observe(START, Tactic.FEINT, 0, Reaction.RETREAT, 0, false, false, learn, 1);
            scores[Tactic.FEINT.ordinal()] = Double.NEGATIVE_INFINITY;
            scores[Tactic.RUSH.ordinal()] = scores[Tactic.HOOK_LEFT.ordinal()] = 0;
            var next = plans.follow(scores);
            Tactic move = next != null ? next.move() : randomLeft ? Tactic.HOOK_LEFT : Tactic.RUSH;
            // The player now dodges the rush. Twenty percent noise keeps feedback imperfect.
            boolean success = outcome < (move == Tactic.HOOK_LEFT ? 0.8 : 0.2);
            plans.observe(TURN, move, 0, Reaction.UNKNOWN, success ? 1.5 : -1.5, true, false, learn, 1);
            return success;
        }
    }

    @Test void learnedFollowupsRespondToAReversalAgainstAFrozenControl() {
        int updated = 0, frozen = 0, better = 0;
        for (int seed = 0; seed < RUNS; seed++) {
            var draws = new Random(713L * seed + 32);
            var learner = new Subject(seed, true);
            var control = new Subject(seed, false);
            int a = 0, b = 0;
            for (int i = 0; i < ROUNDS; i++) {
                double outcome = draws.nextDouble();
                boolean left = draws.nextBoolean();
                if (learner.trial(outcome, left)) a++;
                if (control.trial(outcome, left)) b++;
            }
            updated += a;
            frozen += b;
            if (a > b) better++;
        }
        System.out.printf("REVERSAL %d %d %d %d %d%n", updated, frozen, RUNS * ROUNDS, better, RUNS);
        assertTrue(updated > frozen + RUNS * ROUNDS / 4);
        assertTrue(better >= 28);
    }
}
