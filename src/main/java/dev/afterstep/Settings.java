package dev.afterstep;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

record Settings(boolean natural, Set<String> worlds, double chance, int interval, int grace,
                int cooldown, int maxLight, boolean caves, int maxActive, int duration, int loseAfter,
                double health, double damage, double speed, float volume, boolean darkness,
                int darkCooldown, boolean learning, double exploration, int depth,
                int pathBudget, int frameTicks, boolean lunge, boolean echoes, boolean knock,
                boolean suspense, boolean routes, boolean strategies) {

    // Parse a detached configuration. Invalid YAML must never silently turn natural hunts back on.
    static Settings load(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration c = new YamlConfiguration();
        c.load(file);
        if (c.getKeys(false).isEmpty()) throw new IllegalArgumentException("config.yml is empty");
        checkKeys(c, "", Set.of("natural", "hunt", "learning", "performance"));
        checkKeys(c, "natural", Set.of("worlds", "enabled", "chance", "interval", "join-grace", "cooldown", "max-light", "caves-by-day"));
        checkKeys(c, "hunt", Set.of("max-active", "duration", "lose-trail-after", "health", "damage", "speed", "lunge",
                "echoes", "knock", "volume", "darkness", "darkness-cooldown", "suspense"));
        checkKeys(c, "learning", Set.of("enabled", "exploration", "planning-depth", "routes", "strategies"));
        checkKeys(c, "performance", Set.of("paths-per-tick", "pose-interval"));
        Set<String> worlds = new LinkedHashSet<>();
        Object configured = c.get("natural.worlds", List.of());
        if (!(configured instanceof List<?> names)) throw new IllegalArgumentException("natural.worlds must be a list");
        for (Object name : names) {
            if (!(name instanceof String value) || value.isBlank()) {
                throw new IllegalArgumentException("natural.worlds must contain nonempty world names");
            }
            worlds.add(value.trim());
        }
        // The distributed file enables natural hunts explicitly. A partial config cannot enable them by accident.
        return new Settings(flag(c, "natural.enabled", false), Set.copyOf(worlds),
                number(c, "natural.chance", 0.24, 0, 1), ticks(c, "natural.interval", 40, 5, 3600),
                ticks(c, "natural.join-grace", 100, 0, 86400), integer(c, "natural.cooldown", 900, 0, 604800),
                integer(c, "natural.max-light", 7, 0, 15), flag(c, "natural.caves-by-day", true),
                integer(c, "hunt.max-active", 3, 1, 12), ticks(c, "hunt.duration", 240, 30, 1800),
                ticks(c, "hunt.lose-trail-after", 32, 6, 180),
                number(c, "hunt.health", 36, 1, 256), number(c, "hunt.damage", 6, 0, 40),
                number(c, "hunt.speed", 1, 0.5, 1.6), (float) number(c, "hunt.volume", 0.8, 0, 2),
                flag(c, "hunt.darkness", true), ticks(c, "hunt.darkness-cooldown", 50, 15, 300),
                flag(c, "learning.enabled", true), number(c, "learning.exploration", 0.1, 0, 0.5),
                integer(c, "learning.planning-depth", 4, 0, 6),
                integer(c, "performance.paths-per-tick", 4, 1, 24),
                integer(c, "performance.pose-interval", 2, 1, 5),
                flag(c, "hunt.lunge", true), flag(c, "hunt.echoes", true), flag(c, "hunt.knock", true),
                flag(c, "hunt.suspense", true), flag(c, "learning.routes", true), flag(c, "learning.strategies", true));
    }

    boolean naturalLocation(Player player) {
        World world = player.getWorld();
        if (worlds.isEmpty() ? world.getEnvironment() != World.Environment.NORMAL : !worlds.contains(world.getName())) {
            return false;
        }
        var feet = player.getLocation().getBlock();
        long time = world.getTime();
        return feet.getLightFromBlocks() <= maxLight && ((time >= 13000 && time < 23000)
                || (caves && feet.getLightFromSky() == 0));
    }

    private static void checkKeys(FileConfiguration c, String section, Set<String> allowed) {
        if (!section.isEmpty() && !c.contains(section)) return;
        var values = section.isEmpty() ? c : c.getConfigurationSection(section);
        if (values == null) throw new IllegalArgumentException(section + " must be a settings section");
        for (String key : values.getKeys(false)) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException("Unknown setting " + (section.isEmpty() ? key : section + "." + key));
            }
        }
    }

    private static boolean flag(FileConfiguration c, String key, boolean fallback) {
        Object value = c.get(key, fallback);
        if (value instanceof Boolean b) return b;
        throw new IllegalArgumentException(key + " must be true or false");
    }

    private static int ticks(FileConfiguration c, String key, int fallback, int min, int max) {
        return integer(c, key, fallback, min, max) * 20;
    }

    private static int integer(FileConfiguration c, String key, int fallback, int min, int max) {
        double value = number(c, key, fallback, min, max);
        if (value != Math.rint(value)) throw new IllegalArgumentException(key + " must be a whole number");
        return (int) value;
    }

    private static double number(FileConfiguration c, String key, double fallback, double min, double max) {
        Object value = c.get(key, fallback);
        if (value instanceof Number n) {
            double raw = n.doubleValue();
            if (Double.isFinite(raw) && raw >= min && raw <= max) return raw;
        }
        throw new IllegalArgumentException(key + " must be a number between " + min + " and " + max);
    }
}
