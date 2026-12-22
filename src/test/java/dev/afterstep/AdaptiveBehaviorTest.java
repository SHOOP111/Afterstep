package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Random;
import org.bukkit.Location;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

class AdaptiveBehaviorTest {
    @Test void reactionsMeasureTheTargetAndCensorBrokenTracks() {
        var response = new Reaction.Window();
        Location here = new Location(null, 0, 64, 0);
        Location start = here.clone().add(0, 0, 9);
        Vector facing = new Vector(0, 0, 1);
        response.begin(here, start, facing, false, true, 0);
        here.add(0, 0, -6);
        for (int t = 3; t <= 15; t += 3) response.see(start, facing, false, t);
        assertEquals(Reaction.HESITATE, response.result(false));
        response.see(start, new Vector(0, 0, -1), true, 18);
        assertEquals(Reaction.GLANCE, response.result(false));
        response.see(start.clone().add(0, 0, 2), facing, false, 21);
        assertEquals(Reaction.RETREAT, response.result(true));
        response.see(start.clone().add(0, 0, -2), facing, false, 24);
        assertEquals(Reaction.ADVANCE, response.result(true));
        response.see(start, facing, false, 40);
        assertEquals(Reaction.UNKNOWN, response.result(false));
        assertFalse(response.active());
    }

    @Test void salientExperiencesDisambiguateTwoIdenticalSituationsByTheirSetup() {
        var episodes = new Episodes();
        for (int i = 0; i < 6; i++) {
            episodes.observe(5, Tactic.LURE, Reaction.BAITED, null, 0, true);
            episodes.observe(7, Tactic.RUSH, Reaction.RETREAT, Episodes.Event.HIT, 1.4, true);
            episodes.observe(5, Tactic.LURE, Reaction.STEADY, null, 0, true);
            episodes.observe(7, Tactic.RUSH, Reaction.ADVANCE, Episodes.Event.MISS, -1.4, true);
        }
        episodes.observe(5, Tactic.LURE, Reaction.STEADY, null, 0, false);
        assertTrue(episodes.recall(7, Tactic.RUSH) < -0.3);
        episodes.observe(5, Tactic.LURE, Reaction.BAITED, null, 0, false);
        assertTrue(episodes.recall(7, Tactic.RUSH) > 0.3);
        assertEquals(0, episodes.recall(7, Tactic.FADE));
        assertEquals(12, episodes.size());
    }

    @Test void unexpectedReversalsAccelerateLearningThenSettleAndRespectZeroExploration() {
        var rates = new Adaptation();
        for (int i = 0; i < 15; i++) rates.observe(Tactic.LURE, Reaction.BAITED, 1.2);
        double stable = rates.explore(0.1);
        double before = rates.likelihood(Tactic.LURE, Reaction.BAITED);
        assertTrue(rates.tendency().contains("turned toward the lure in 15/15"));
        for (int i = 0; i < 8; i++) rates.observe(Tactic.LURE, Reaction.STEADY, -1.2);
        assertTrue(rates.plasticity() > 1.3);
        assertTrue(rates.explore(0.1) > stable);
        assertEquals(0, rates.explore(0));
        assertTrue(rates.explore(0.5) <= 0.5);
        for (int i = 0; i < 100; i++) rates.observe(Tactic.LURE, Reaction.STEADY, -1.2);
        assertEquals(1, rates.plasticity(), 0.01);
        assertTrue(rates.likelihood(Tactic.LURE, Reaction.BAITED) < before / 4);
        assertTrue(rates.responsiveness(Tactic.LURE) < 0);
    }

    @Test void scaresAdaptToWatchedAndUnwatchedReactionsSeparately() {
        var suspense = new Suspense();
        var random = new Random(783);
        for (int i = 0; i < 24; i++) {
            for (var cue : Suspense.Cue.values()) {
                suspense.record(Suspense.slot(cue, true), cue == Suspense.Cue.MIRROR ? 1 : 0);
                suspense.record(Suspense.slot(cue, false), cue == Suspense.Cue.RECEDING ? 1 : 0);
            }
        }
        assertEquals(Suspense.Cue.MIRROR, suspense.choose(true, true, true, random));
        assertEquals(Suspense.Cue.RECEDING, suspense.choose(false, true, true, random));
        // With equal evidence, the first stored cue wins the summary tie.
        assertEquals("Strongest observed response · throwing its footsteps while unwatched · 24 observations", suspense.preference());
        assertEquals(Suspense.Cue.STILL, suspense.choose(false, false, true, random));
        assertNotEquals(Suspense.Cue.RECEDING, suspense.choose(false, true, false, random));
        for (int i = 0; i < 24; i++) {
            suspense.record(Suspense.slot(Suspense.Cue.MIRROR, true), 0);
            suspense.record(Suspense.slot(Suspense.Cue.SCRAPE, true), 1);
        }
        assertEquals(Suspense.Cue.SCRAPE, suspense.choose(true, true, true, random));
        assertEquals("Strongest observed response · scraping the ground while watched · 48 observations", suspense.preference());
        assertEquals(Suspense.Cue.RECEDING, suspense.choose(false, true, true, random));
    }
}
