package dev.afterstep;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

public final class AfterstepPlugin extends JavaPlugin {
    private final Map<UUID, Hunt> hunts = new LinkedHashMap<>();
    private final Map<UUID, Hunt> hunters = new HashMap<>();
    // A custom spawn can synchronously fire other plugins' commands, deaths and teleports.
    private final Map<UUID, Object> starting = new HashMap<>();
    private final Set<UUID> closing = new HashSet<>();
    private final Map<UUID, Long> nextRoll = new HashMap<>();
    private final Map<UUID, Long> attempts = new HashMap<>();
    private NamespacedKey profile, optedOut, cooldown;
    private Settings settings;
    private boolean accepting;
    private long tick;
    private int firstHunter;

    @Override public void onEnable() {
        saveDefaultConfig();
        profile = new NamespacedKey(this, "memory");
        optedOut = new NamespacedKey(this, "opted_out");
        cooldown = new NamespacedKey(this, "next_natural_hunt");
        try {
            settings = readSettings();
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException ex) {
            getLogger().log(Level.SEVERE, "Cannot enable Afterstep with this config.yml", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        accepting = true;
        getServer().getOnlinePlayers().forEach(this::join);
        getServer().getPluginManager().registerEvents(new HuntEvents(this), this);
        var command = Objects.requireNonNull(getCommand("afterstep"));
        var handler = new HuntCommand(this);
        command.setExecutor(handler);
        command.setTabCompleter(handler);
        getServer().getScheduler().runTaskTimer(this, this::pulse, 1L, 1L);
    }

    private Settings readSettings() throws IOException, InvalidConfigurationException {
        return Settings.load(new File(getDataFolder(), "config.yml"));
    }

    @Override public void onDisable() {
        accepting = false;
        endAll();
        attempts.clear();
        nextRoll.clear();
    }

    String refresh() {
        if (!accepting) return "A shutdown or reload is already underway.";
        Settings updated;
        try {
            updated = readSettings();
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException ex) {
            getLogger().log(Level.WARNING, "Reload rejected. Previous settings are still active.", ex);
            return "Reload rejected. Current hunts are unchanged. " + ex.getMessage();
        }
        accepting = false;
        try {
            endAll();
            settings = updated;
            getServer().getOnlinePlayers().forEach(this::join);
            return "Hunts ended, configuration reloaded and join grace restarted.";
        } finally {
            accepting = isEnabled();
        }
    }

    void join(Player player) {
        nextRoll.put(player.getUniqueId(), tick + settings.grace() + ThreadLocalRandom.current().nextInt(settings.interval()));
    }

    void quit(Player player) {
        stop(player);
        nextRoll.remove(player.getUniqueId());
        attempts.remove(player.getUniqueId());
    }

    Hunt hunt(Player player) { return hunts.get(player.getUniqueId()); }
    Hunt hunter(Entity entity) { return hunters.get(entity.getUniqueId()); }
    List<Hunt> active() { return List.copyOf(hunts.values()); }

    boolean optedOut(Player player) {
        return player.getPersistentDataContainer().has(optedOut);
    }

    void optOut(Player player, boolean disabled) {
        var data = player.getPersistentDataContainer();
        if (disabled) {
            data.set(optedOut, PersistentDataType.BYTE, (byte) 1);
            stop(player);
        } else if (optedOut(player)) {
            data.remove(optedOut);
            join(player);
        }
    }

    String memory(Player player) {
        Hunt hunt = hunt(player);
        return hunt == null ? Memory.load(player, profile).summary() : hunt.memory();
    }

    String insights(Player player) {
        Hunt hunt = hunt(player);
        return hunt == null ? Memory.load(player, profile).insights() : hunt.insights();
    }

    void forget(Player player) {
        stop(player);
        player.getPersistentDataContainer().remove(profile);
    }

    private long remainingSeconds(Player player) {
        var data = player.getPersistentDataContainer();
        if (!data.has(cooldown, PersistentDataType.LONG)) return 0;
        long due = data.getOrDefault(cooldown, PersistentDataType.LONG, 0L);
        long now = System.currentTimeMillis();
        return due > now && due <= now + 604800000L ? (due - now + 999) / 1000 : 0;
    }

    String status(Player player) {
        Hunt current = hunt(player);
        if (current != null) return current.status();
        String prefix = player.getName() + " · ";
        if (optedOut(player)) return prefix + "hunts disabled by player";
        if (!Hunt.eligible(player)) return prefix + "ineligible for a hunt";
        if (!settings.natural() || settings.chance() == 0 || !player.hasPermission("afterstep.natural")) {
            return prefix + "natural hunts disabled";
        }
        long wait = Math.max(remainingSeconds(player), (nextRoll.getOrDefault(player.getUniqueId(), tick) - tick + 19) / 20);
        return prefix + "no active hunt · " + (settings.naturalLocation(player) ? "eligible location" : "outside natural conditions")
                + (wait > 0 ? " · next chance in at least " + wait + "s" : "");
    }

    private void pulse() {
        tick++;
        if (!hunts.isEmpty()) {
            // Rotate admission to the path budget. Synchronous damage events may mutate both maps.
            List<Hunt> snapshot = active();
            PathBudget paths = new PathBudget(settings.pathBudget());
            firstHunter = (firstHunter + 1) % snapshot.size();
            for (int i = 0; i < snapshot.size(); i++) {
                Hunt hunt = snapshot.get((i + firstHunter) % snapshot.size());
                if (hunt(hunt.player()) != hunt) continue;
                try {
                    Hunt.End reason = hunt.tick(paths);
                    if (reason != null) end(hunt, reason);
                } catch (RuntimeException ex) {
                    getLogger().log(Level.SEVERE, "Closing failed encounter for " + hunt.player().getName(), ex);
                    end(hunt, Hunt.End.CANCELLED);
                } finally {
                    if (hunt(hunt.player()) != hunt) hunters.remove(hunt.bodyId(), hunt);
                }
            }
        }
        if (accepting && settings.natural() && settings.chance() > 0 && tick % 20 == 0 && hunts.size() < settings.maxActive()) {
            naturalRoll();
        }
    }

    private void naturalRoll() {
        for (Player p : getServer().getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            if (nextRoll.getOrDefault(id, 0L) > tick || hunt(p) != null) continue;
            nextRoll.put(id, tick + settings.interval());
            if (optedOut(p) || !p.hasPermission("afterstep.natural") || !Hunt.eligible(p)
                    || p.isSleeping() || p.isInsideVehicle() || p.isGliding()) continue;
            if (remainingSeconds(p) > 0 || !settings.naturalLocation(p)
                    || ThreadLocalRandom.current().nextDouble() >= settings.chance()) continue;
            start(p);
            break;
        }
    }

    String start(Player player) {
        UUID id = player.getUniqueId();
        if (!accepting) return "The plugin is reloading or stopping.";
        if (hunt(player) != null || starting.containsKey(id) || closing.contains(id)) return "A hunt is already in progress.";
        if (optedOut(player)) return "Hunts are off for this player. They can use /afterstep on.";
        if (!Hunt.eligible(player)) return "Requires a living, non-exempt survival or adventure player outside Peaceful.";
        if (hunts.size() + starting.size() >= settings.maxActive()) return "All available hunters are occupied.";
        if (attempts.getOrDefault(id, 0L) > tick) return "Give the hunter a few seconds.";
        attempts.put(id, tick + 100);
        Object reservation = new Object();
        starting.put(id, reservation);
        Hunt pending = null;
        try {
            Location origin = player.getLocation();
            Location site = Terrain.spawnSite(player);
            if (site == null) return "No concealed ground nearby. Try a less confined location.";
            pending = Hunt.create(player, site, settings, profile);
            if (starting.get(id) != reservation || !accepting || optedOut(player) || !Hunt.eligible(player)
                    || origin.getWorld() != player.getWorld() || origin.distanceSquared(player.getLocation()) > 16
                    || !pending.ready()) return "Hunt cancelled during spawning.";
            hunters.put(pending.bodyId(), pending);
            hunts.put(id, pending);
            pending = null;
            return "A hunt has begun for " + player.getName() + ".";
        } catch (RuntimeException ex) {
            getLogger().log(Level.WARNING, "Could not start a hunt for " + player.getName(), ex);
            return "The hunter could not spawn. Check the server log.";
        } finally {
            try {
                if (pending != null) pending.discard();
            } catch (RuntimeException ex) {
                getLogger().log(Level.WARNING, "Could not discard interrupted spawn for " + player.getName(), ex);
            } finally {
                starting.remove(id, reservation);
            }
        }
    }

    boolean stop(Player player) {
        boolean cancelled = starting.remove(player.getUniqueId()) != null;
        Hunt current = hunt(player);
        if (current == null) return cancelled;
        end(current, Hunt.End.CANCELLED);
        return true;
    }

    int endAll() {
        boolean wasAccepting = accepting;
        accepting = false;
        try {
            int count = starting.size() + hunts.size();
            starting.clear();
            for (Hunt hunt : active()) end(hunt, Hunt.End.CANCELLED);
            return count;
        } finally {
            accepting = wasAccepting && isEnabled();
        }
    }

    private void end(Hunt hunt, Hunt.End reason) {
        Player player = hunt.player();
        if (!hunts.remove(player.getUniqueId(), hunt)) return;
        // If a damage listener stops a hunt, keep identifying the source until damage() returns.
        if (!hunt.resolving()) hunters.remove(hunt.bodyId(), hunt);
        closing.add(player.getUniqueId());
        try {
            hunt.close(reason);
        } catch (RuntimeException ex) {
            getLogger().log(Level.SEVERE, "Encounter cleanup failed for " + player.getName(), ex);
        }
        try {
            player.getPersistentDataContainer().set(cooldown, PersistentDataType.LONG,
                    System.currentTimeMillis() + settings.cooldown() * 1000L);
        } catch (RuntimeException ex) {
            getLogger().log(Level.WARNING, "Could not save hunt cooldown for " + player.getName(), ex);
        } finally {
            closing.remove(player.getUniqueId());
        }
    }
}
