package dev.afterstep;

import java.util.Objects;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

/** One encounter, driven on the server thread. The husk provides collision, damage and walking. */
final class Hunt {
    enum End { ESCAPED, SLAIN, CAUGHT, CANCELLED }
    private final Settings settings;
    private final NamespacedKey key;
    private final Player player;
    private final Husk body;
    private final World world;
    private final Trail trail;
    private final Director brain;
    private final Navigation navigation;
    private final Puppet puppet;
    private final Echoes echoes;
    private final Memory memory;
    private record Swing(int start, boolean rush, Location source, Vector bearing, Vector aim) {}
    private int age, nextSwing, swungAt = -100;
    private Swing swing;
    private Vector swipeAim;
    private boolean tracked;
    private End result;
    private boolean resolving, damageCancelled, closed;

    static boolean eligible(Player player) {
        GameMode mode = player.getGameMode();
        return player.isOnline() && !player.isDead() && (mode == GameMode.SURVIVAL || mode == GameMode.ADVENTURE)
                && player.getWorld().getDifficulty() != Difficulty.PEACEFUL && !player.hasPermission("afterstep.exempt")
                && (!player.hasMetadata("vanished") || player.getMetadata("vanished").stream().noneMatch(value -> value.asBoolean()));
    }

    static Hunt create(Player player, Location site, Settings settings, NamespacedKey key) {
        Husk mob = site.getWorld().spawn(site, Husk.class, SpawnReason.CUSTOM, false, husk -> {
            husk.setAdult();
            husk.setCanBreakDoors(false);
            husk.setShouldBurnInDay(false);
            husk.setCanPickupItems(false);
            husk.setRemoveWhenFarAway(false);
            husk.setPersistent(false);
            husk.setSilent(true);
            husk.setInvisible(true);
            husk.setCustomNameVisible(false);
            husk.customName(Component.text("The Afterstep"));
            husk.getEquipment().clear();
            husk.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY,
                    PotionEffect.INFINITE_DURATION, 0, true, false, false));
            attribute(husk, Attribute.MAX_HEALTH, settings.health());
            attribute(husk, Attribute.MOVEMENT_SPEED, 0.291);
            attribute(husk, Attribute.FOLLOW_RANGE, 44);
            attribute(husk, Attribute.KNOCKBACK_RESISTANCE, 0.24);
            attribute(husk, Attribute.SPAWN_REINFORCEMENTS, 0);
            husk.setHealth(settings.health());
        });
        try {
            if (!mob.isValid()) throw new IllegalStateException("The hunter spawn was cancelled");
            if (player.getWorld() != site.getWorld() || mob.getWorld() != site.getWorld()) {
                throw new IllegalStateException("World changed during hunter spawn");
            }
            if (mob.getLocation().distanceSquared(site) > 0.25 || mob.isInsideVehicle()) {
                throw new IllegalStateException("Hunter moved away from its spawn site");
            }
            Bukkit.getMobGoals().removeAllGoals(mob);
            mob.setTarget(null);
            return new Hunt(player, mob, settings, key);
        } catch (RuntimeException ex) {
            mob.remove();
            throw ex;
        }
    }

    private static void attribute(Husk mob, Attribute type, double value) {
        Objects.requireNonNull(mob.getAttribute(type), "Missing hunter attribute " + type).setBaseValue(value);
    }

    private Hunt(Player player, Husk body, Settings settings, NamespacedKey key) {
        this.player = player;
        this.world = body.getWorld();
        this.body = body;
        this.settings = settings;
        this.key = key;
        memory = Memory.load(player, key);
        echoes = new Echoes(player, settings);
        trail = new Trail(player, memory, echoes, settings);
        brain = new Director(settings, memory, trail, echoes);
        navigation = new Navigation(body, trail, brain, settings.speed());
        puppet = new Puppet(body.getLocation(), echoes, trail, brain, settings.frameTicks());
        if (settings.learning()) memory.begin();
    }

    Player player() { return player; }
    UUID bodyId() { return body.getUniqueId(); }
    String memory() { return memory.summary(); }
    String insights() { return memory.insights(); }
    boolean resolving() { return resolving; }
    boolean delivering() { return resolving && result == null && present() && eligible(player); }
    void cancelledDamage() { if (resolving) damageCancelled = true; }
    void teleported() {
        tracked = false;
        trail.interrupt();
        brain.interrupt(age);
    }

    boolean ready() { return present() && puppet.valid(); }
    private boolean present() {
        return !closed && body.isValid() && !body.isDead() && body.getWorld() == world
                && player.getWorld() == world;
    }

    String status() {
        String tactic = brain.tactic() == null ? "listening" : brain.tactic().label();
        if (memory.suspense.holding()) tactic = memory.suspense.label();
        if (brain.searching()) tactic = trail.diverted(age) ? "investigating a sound" : "searching";
        if (brain.door().active()) tactic = "knocking";
        String contact = trail.visible() ? "in sight" : "last clue " + trail.age(age) / 20 + "s ago";
        return player.getName() + " · " + tactic + " · " + contact + " · "
                + (int) Math.ceil(body.getHealth()) + " HP · " + (settings.duration() - age) / 20 + "s left"
                + memory.plans.progress();
    }

    void noise(Location location, double radius, Sound sound, boolean decoy) {
        if (result == null && present()) trail.noise(body, location, radius, sound, decoy, age);
    }

    void hurt(double amount, boolean attacked) {
        if (closed || result != null || !Double.isFinite(amount) || amount <= 0) return;
        brain.hurt(age, amount, attacked);
        if (swing != null && amount >= 2) {
            swing = null;
            nextSwing = age + 21;
            echoes.miss(body.getLocation());
        }
    }

    // Thorns and death events may arrive inside damage(). Wait for that call to unwind.
    void death(boolean hunter, boolean direct) {
        if (hunter) result = End.SLAIN;
        else if (result == null) result = resolving && direct ? End.CAUGHT : End.CANCELLED;
    }

    End tick(PathBudget paths) {
        if (result != null) return result;
        if (!ready() || !eligible(player)) return End.CANCELLED;
        Location here = body.getLocation();
        double distance = here.distanceSquared(player.getLocation());
        if (++age >= settings.duration() || distance > 68 * 68) return End.ESCAPED;
        if (age % 20 == 0 && !body.isInvisible()) body.setInvisible(true);
        trail.sample(body, player, puppet.gaze(), age);
        if (trail.age(age) >= settings.loseAfter()) return End.ESCAPED;
        if (swing == null) brain.think(here, age);
        combat(here);
        if (result != null) return result;
        if (!present()) return End.CANCELLED;
        navigation.tick(here, age, swing != null, paths);
        if (!present()) return End.CANCELLED;
        double draw = swing == null ? 0 : Math.min(1, (age - swing.start + 1) / 8.0);
        double swipe = Math.max(0, 1 - (age - swungAt) / 7.0);
        Vector locked = swing != null ? swing.aim : swipe > 0 ? swipeAim : null;
        if (!puppet.tick(here, age, draw, swipe, locked, distance, body.isOnGround(), navigation.searchFocus())) {
            return End.CANCELLED;
        }
        if (!present()) return End.CANCELLED;
        echoes.tick(here, age, trail.watched(), brain.charging(age),
                brain.door().active() || brain.tactic() == Tactic.LURE || brain.tactic() == Tactic.AMBUSH,
                memory.suspense);
        if (!closed && settings.learning() && age % 600 == 0) memory.save(player, key);
        return result;
    }

    private void combat(Location here) {
        if (swing == null) {
            if (age < nextSwing || !brain.canAttack(age) || brain.paused(age) || !trail.visible()) return;
            Location target = player.getLocation();
            double range = here.distance(target);
            if (range > Strike.START_RANGE || !clearStrike(target)) return;
            boolean rush = brain.charging(age);
            Vector bearing = Terrain.toward(here, target);
            Vector aim = Terrain.turn(bearing, memory.dodge.lead(rush, range));
            swing = new Swing(age, rush, target, bearing, aim);
            tracked = true;
            echoes.warn(here);
            return;
        }
        tracked &= trail.visible();
        int elapsed = age - swing.start;
        if (elapsed == 6 && swing.rush && settings.lunge() && body.isOnGround() && !brain.recoiling(age)) {
            Vector forward = swing.aim.clone().multiply(1.18);
            Location landing = Terrain.floor(here.clone().add(forward), 0, 1);
            Location eye = body.getEyeLocation();
            if (landing != null && Terrain.clear(eye, eye.clone().add(forward))
                    && Terrain.clear(here.clone().add(0, 0.4, 0), here.clone().add(forward).add(0, 0.4, 0))) {
                body.setVelocity(swing.aim.clone().multiply(0.51).setY(0.095));
            }
        }
        if (elapsed < Strike.WINDUP) return;
        Swing attack = swing;
        swing = null;
        swipeAim = attack.aim;
        swungAt = age;
        nextSwing = age + 34;
        Location target = player.getLocation();
        boolean clear = clearStrike(target);
        if (settings.learning() && tracked && clear && !player.isInsideVehicle()) {
            memory.dodge.observe(attack.rush, attack.source, target, attack.bearing);
        }
        // The windup locks a direction. Recheck cover, cone and range independently at impact.
        boolean connects = Strike.connects(here, target, attack.aim, clear);
        boolean landed = false;
        damageCancelled = false;
        if (connects && settings.damage() > 0) {
            double before = player.getHealth() + player.getAbsorptionAmount();
            resolving = true;
            try {
                player.damage(settings.damage(), body);
            } finally {
                resolving = false;
            }
            landed = player.getHealth() + player.getAbsorptionAmount() < before || result == End.CAUGHT;
        }
        if (closed) return;
        if (landed || (connects && settings.damage() == 0)) {
            if (landed && settings.learning()) memory.struck();
            echoes.impact(here);
            brain.strike(age, true);
        } else {
            echoes.miss(here);
            if (damageCancelled) brain.recover(age);
            else brain.strike(age, false);
        }
    }

    private boolean clearStrike(Location target) {
        return Terrain.clear(body.getEyeLocation(), target.clone().add(0, player.getHeight() * 0.58, 0));
    }

    void discard() {
        closed = true;
        try {
            puppet.remove();
        } finally {
            body.remove();
        }
    }

    void close(End reason) {
        if (closed) return;
        closed = true;
        if (result != null) reason = result;
        try {
            if (settings.learning()) {
                if (reason != End.CANCELLED && body.getWorld() == world) {
                    if (reason == End.ESCAPED) memory.escaped();
                    if (reason == End.SLAIN) memory.defeated();
                    brain.finish(body.getLocation(), age, reason == End.CAUGHT ? 1.7 : reason == End.SLAIN ? -1.9 : -0.85);
                }
                memory.save(player, key);
            }
            if (reason != End.CANCELLED) echoes.depart(body.getLocation());
        } finally {
            discard();
        }
    }
}
