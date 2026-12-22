package dev.afterstep;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** Everything is local to one encounter, including the delayed sounds. */
final class Echoes {
    private record Sample(Sound sound, int when) {}
    private record Cue(int when, Location origin, Sound sound, float gain, float pitch, boolean performance) {}
    private final ArrayDeque<Sample> past = new ArrayDeque<>(5);
    private final PriorityQueue<Cue> pending = new PriorityQueue<>(Comparator.comparingInt(Cue::when));
    private final Player listener;
    private final Settings settings;
    private int nextBreath = 55, nextBeat, nextDark, nextStep, nextCopy, lastFootfall = -100;
    private int consecutiveSteps;
    private Sound footfall;
    private boolean revealed;

    Echoes(Player listener, Settings settings) {
        this.listener = listener;
        this.settings = settings;
    }

    boolean canCopy() { return settings.echoes() && settings.volume() > 0; }

    void remember(Sound sound, int now) {
        if (!canCopy() || sound == null) return;
        if (past.size() == 5) past.removeFirst();
        past.addLast(new Sample(sound, now));
    }

    void walked(Sound sound, int now) {
        if (!canCopy() || sound == null) return;
        consecutiveSteps = now - lastFootfall <= 15 ? consecutiveSteps + 1 : 1;
        lastFootfall = now;
        footfall = sound;
    }

    void lure(Location start, Vector walk, int now) {
        if (!canCopy()) return;
        nextCopy = now + 130;
        int when = now + 4;
        int previous = -1;
        Location point = start.clone();
        Sound last = Sound.BLOCK_GRAVEL_STEP;
        for (Sample s : past) {
            if (now - s.when > 240) continue;
            if (previous >= 0) when += Math.clamp(s.when - previous, 4, 13);
            previous = s.when;
            last = s.sound;
            queue(when, point, last, 0.77f, 0.97f);
            point.add(walk.clone().multiply(0.55));
        }
        if (previous < 0) {
            queue(when, point, last, 0.67f, 0.85f);
            when += 10;
            queue(when, point, last, 0.65f, 0.89f);
        }
        // One extra footfall after the copied rhythm has ended.
        queue(when + 17, point, last, 0.84f, 0.60f);
        queue(when + 19, point, Sound.BLOCK_SCULK_SENSOR_CLICKING_STOP, 0.42f, 0.53f);
    }

    void perform(Suspense.Cue cue, Location body, Vector away, int now) {
        switch (cue) {
            case STILL, MIRROR -> { }
            case EXHALE -> {
                play(body, Sound.ENTITY_FOX_SNIFF, 0.69f, 0.51f);
                queueGesture(now + 9, body, Sound.BLOCK_SOUL_SAND_BREAK, 0.39f, 0.67f);
            }
            case SCRAPE -> {
                play(body, Sound.BLOCK_GRAVEL_STEP, 0.61f, 0.52f);
                queueGesture(now + 5, body, Sound.BLOCK_SCULK_BREAK, 0.41f, 0.65f);
            }
            case RECEDING -> {
                Sound sound = footfall != null ? footfall : Sound.BLOCK_GRAVEL_STEP;
                for (int i = 0; i < 3; i++) {
                    Location at = body.clone().add(away.clone().multiply(1.3 * i));
                    queueGesture(now + 1 + i * 9, at, sound, 0.78f - i * 0.14f, 0.74f + i * 0.05f);
                }
            }
        }
    }

    private void queueGesture(int tick, Location at, Sound sound, float gain, float pitch) {
        if (pending.size() < 24) pending.add(new Cue(tick, at.clone(), sound, gain, pitch, true));
    }

    void tick(Location body, int now, boolean watched, boolean charging, boolean hiding, Suspense suspense) {
        while (!pending.isEmpty() && pending.peek().when <= now) {
            Cue c = pending.remove();
            if (c.performance && !suspense.holding()) continue;
            play(c.origin, c.sound, c.gain, c.pitch);
        }
        boolean quiet = suspense.quiet(now) && !charging;
        double distance = listener.getLocation().distance(body);
        // Leave an extra step hanging in the silence when a long walk abruptly stops.
        if (!quiet && footfall != null && now - lastFootfall == 17 && consecutiveSteps >= 3 && !watched && !charging
                && distance > 5 && distance < 18 && now >= nextCopy && pending.isEmpty()) {
            play(body, footfall, 0.83f, 0.88f);
            nextCopy = now + ThreadLocalRandom.current().nextInt(230, 420);
        }
        if (!quiet && now >= nextBreath && !hiding && distance < 15) {
            play(body, Sound.ENTITY_FOX_SNIFF, 0.49f, 0.52f);
            if (distance < 8) queue(now + 6, body, Sound.BLOCK_SCULK_BREAK, 0.23f, 0.57f);
            nextBreath = now + ThreadLocalRandom.current().nextInt(80, 192);
        }
        if (!quiet && now >= nextBeat && distance < 10 && (charging || (!watched && distance < 5))) {
            play(listener.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 0.29f, charging ? 1.34f : 0.87f);
            nextBeat = now + (charging ? 21 : 37);
        }
        boolean close = watched && distance < 8 && Terrain.clear(listener.getEyeLocation(), body.clone().add(0, 1.68, 0));
        if (close && !revealed && now >= nextDark) {
            play(body, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 0.58f, 0.68f);
            if (settings.darkness() && !listener.hasPotionEffect(PotionEffectType.DARKNESS)) {
                listener.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 48, 0, true, false, false));
            }
            nextDark = now + settings.darkCooldown();
        }
        revealed = close;
    }

    void step(Location at, int now, boolean running) {
        if (settings.volume() == 0 || now < nextStep || !Terrain.loaded(at)) return;
        var block = at.clone().subtract(0, 0.09, 0).getBlock();
        if (block.isEmpty() || block.isLiquid()) return;
        play(at, block.getBlockData().getSoundGroup().getStepSound(), running ? 0.87f : 0.36f,
                (float) ThreadLocalRandom.current().nextDouble(0.55, 0.78));
        nextStep = now + 3;
    }

    void knock(Location at, Sound material, boolean last) {
        play(at, material, last ? 0.94f : 0.76f, last ? 0.55f : 0.77f);
    }

    void warn(Location at) { play(at, Sound.BLOCK_CHAIN_BREAK, 0.88f, 0.54f); }
    void miss(Location at) { play(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.86f, 0.65f); }
    void impact(Location at) { play(at, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.66f, 0.78f); }
    void charge(Location at) { play(at, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 0.61f, 0.59f); }
    void depart(Location at) { play(at, Sound.BLOCK_SOUL_SAND_BREAK, 0.73f, 0.52f); }

    private void play(Location at, Sound sound, float gain, float pitch) {
        if (settings.volume() > 0 && listener.isOnline() && listener.getWorld() == at.getWorld()) {
            listener.playSound(at, sound, SoundCategory.HOSTILE, gain * settings.volume(), pitch);
        }
    }

    private void queue(int tick, Location at, Sound sound, float volume, float pitch) {
        if (pending.size() < 24) pending.add(new Cue(tick, at.clone(), sound, volume, pitch, false));
    }
}
