package dev.afterstep;

/** Shared for one server tick. A deferred request carries no penalty for the learner. */
final class PathBudget {
    private int remaining;

    PathBudget(int limit) { remaining = limit; }

    boolean available() { return remaining > 0; }

    boolean acquire() {
        if (remaining == 0) return false;
        remaining--;
        return true;
    }
}
