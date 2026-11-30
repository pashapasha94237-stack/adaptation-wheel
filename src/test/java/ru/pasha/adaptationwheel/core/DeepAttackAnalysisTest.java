package ru.pasha.adaptationwheel.core;

import java.util.Set;

import static ru.pasha.adaptationwheel.core.AdaptationAnalysis.Evidence.PROJECTILE;
import static ru.pasha.adaptationwheel.core.AdaptationAnalysis.Evidence.REGISTRY_FIRE;
import static ru.pasha.adaptationwheel.core.AdaptationProfile.*;
import static ru.pasha.adaptationwheel.core.AdaptationStateTest.check;

final class DeepAttackAnalysisTest {
    private static final String KEY = "attack:reviewmod:orb";

    static void run() {
        var observation = new AdaptationAnalysis.Observation(KEY, ENVIRONMENT, Set.of(PROJECTILE), 8, 8, 20, false);
        var first = AdaptationAnalysis.observe(null, observation);
        var fast = AdaptationAnalysis.observe(first.memory(), observation);
        check(fast.profile() == AdaptationProfile.PROJECTILE && DeepAttackAnalysis.canReview(KEY, fast), "Carrier is eligible for a second pass");
        var cold = DeepAttackAnalysis.attributedEffect(fast, Set.of(COLD));
        check(cold.profile() == COLD && cold.memory() == fast.memory() && cold.observations() == fast.observations(),
                "A verified effect refines the verdict without recording another hit");
        check(DeepAttackAnalysis.attributedEffect(fast, Set.of(POISON, COLD)) == fast, "Conflicting effects cannot force a verdict");
        check(DeepAttackAnalysis.attributedEffect(fast, Set.of(EFFECT)) == fast, "An unspecified effect does not imply an element");
        var exact = AdaptationAnalysis.observe(null, new AdaptationAnalysis.Observation(KEY, ENVIRONMENT,
                Set.of(REGISTRY_FIRE, PROJECTILE), 8, 8, 20, false));
        check(!DeepAttackAnalysis.canReview(KEY, exact), "Explicit registry evidence wins");
        check(!DeepAttackAnalysis.canReview("mob:reviewmod:orb", fast), "A different attack cannot rewrite the species");
        var clue = DeepAttackAnalysis.modelClue(fast, "reviewmod:frost_bolt", Set.of());
        var confirmed = DeepAttackAnalysis.localAdvice(fast, clue, true);
        check(confirmed.profile() == COLD && confirmed.durations().equals(cold.durations()), "Local model cannot write stage timings");
        check(DeepAttackAnalysis.modelClue(first, "reviewmod:frost_bolt", Set.of()) == null, "Needs two actual observations");
        check(DeepAttackAnalysis.modelClue(fast, "reviewmod:orb", Set.of()) == null, "Model cannot invent an element");
        check(DeepAttackAnalysis.localAdvice(fast, clue, false) == fast, "Unconfirmed clue abstains");
        check(DeepAttackAnalysis.modelClue(fast, "reviewmod:frost_bolt", Set.of(POISON)) == null, "Observed effects outrank a name");
        System.out.println("DeepAttackAnalysisTest: attributed effects, contradictory evidence, native priority and constrained local advice passed.");
    }
}
