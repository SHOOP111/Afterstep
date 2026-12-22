package dev.afterstep;

import java.util.Locale;

// Ordinals are part of the on-disk memory format.
enum Tactic {
    SHADOW, HOOK_LEFT, HOOK_RIGHT, INTERCEPT, LURE, FEINT, RUSH, AMBUSH, FADE, PEEK;

    static final int LEGACY_COUNT = 8;
    static final Tactic[] ALL = values();

    // A forecast knows only the coarse contact and range bands. Execution checks the full situation.
    boolean plausible(int context) {
        int band = context / 8;
        int contact = context / 2 % 4;
        return switch (this) {
            case AMBUSH -> contact != 1;
            case FEINT, FADE -> contact != 0 && band != 2;
            case PEEK -> band != 0;
            default -> true;
        };
    }

    String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
