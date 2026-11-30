package ru.pasha.adaptationwheel.core;

import java.util.Set;

/** A second pass over immutable evidence. Its confidence expresses evidence strength. */
public final class DeepAttackAnalysis {
    private static final Set<String> REVIEWABLE = Set.of("fallback.profile", "name.hint", "native.projectile",
            "native.projectile_element", "deep.projectile_effect", "deep.local_model");

    private DeepAttackAnalysis() {}

    public static boolean canReview(String key, AdaptationAnalysis.Decision decision) {
        return decision.eligible() && (key.startsWith("attack:") || key.startsWith("damage:"))
                && REVIEWABLE.contains(decision.reason());
    }

    public static AdaptationAnalysis.Decision recall(AdaptationAnalysis.Decision fast, AdaptationAnalysis.Decision verified) {
        return AdaptationAnalysis.reconsider(fast, verified.profile(), verified.confidence(), verified.reason());
    }

    /** A single recognized harmful consequence of the exact projectile is factual evidence. */
    public static AdaptationAnalysis.Decision attributedEffect(AdaptationAnalysis.Decision fast, Set<AdaptationProfile> effects) {
        if (effects.size() != 1) return fast;
        AdaptationProfile category = effects.iterator().next();
        return specific(category) ? AdaptationAnalysis.reconsider(fast, category, 89, "deep.projectile_effect") : fast;
    }

    /** The model can confirm a clue found in the direct entity. A guess alone cannot change an adaptation. */
    public static AdaptationProfile modelClue(AdaptationAnalysis.Decision fast, String direct, Set<AdaptationProfile> effects) {
        if (fast.observations() < 2 || !effects.isEmpty()) return null;
        if (fast.confidence() >= 85 && !fast.reason().equals("native.projectile")) return null;
        String id = direct.substring(direct.lastIndexOf(':') + 1);
        AdaptationProfile clue = AdaptationProfile.fromName(id, null);
        return specific(clue) ? clue : null;
    }

    public static AdaptationAnalysis.Decision localAdvice(AdaptationAnalysis.Decision fast, AdaptationProfile clue, boolean confirmed) {
        return confirmed && specific(clue) ? AdaptationAnalysis.reconsider(fast, clue, 72, "deep.local_model") : fast;
    }

    private static boolean specific(AdaptationProfile p) {
        return p != null && switch (p) {
            case FIRE, COLD, ELECTRIC, EXPLOSION, MAGIC, SUFFOCATION, POISON, HUNGER, DARKNESS, LIGHT -> true;
            default -> false;
        };
    }
}
