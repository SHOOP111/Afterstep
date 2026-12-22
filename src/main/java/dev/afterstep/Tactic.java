package dev.afterstep;

import java.util.Locale;

// Ordinals are part of the on-disk memory format.
enum Tactic {
    SHADOW, HOOK_LEFT, HOOK_RIGHT, INTERCEPT, LURE, FEINT, RUSH, AMBUSH;

    String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
