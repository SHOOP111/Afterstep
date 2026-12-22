package dev.afterstep;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.configuration.InvalidConfigurationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SettingsTest {
    @TempDir Path dir;

    private Settings load(String yaml) throws IOException, InvalidConfigurationException {
        Path file = dir.resolve("config.yml");
        Files.writeString(file, yaml);
        return Settings.load(file.toFile());
    }

    @Test void shippedDefaultsParseAndTimeUnitsAreExplicit() throws Exception {
        try (var resource = getClass().getResourceAsStream("/config.yml")) {
            assertNotNull(resource);
            Path file = dir.resolve("default.yml");
            Files.copy(resource, file);
            var settings = Settings.load(file.toFile());
            assertTrue(settings.natural());
            assertEquals(800, settings.interval());
            assertEquals(900, settings.cooldown(), "wall-clock cooldown uses seconds");
            assertEquals(4800, settings.duration());
            assertEquals(640, settings.loseAfter());
            assertEquals(4, settings.depth());
            assertTrue(settings.suspense() && settings.routes() && settings.strategies());
            assertEquals(4, settings.pathBudget());
            assertEquals(2, settings.frameTicks());
        }
    }

    @Test void oldPartialConfigCannotEnableNaturalHuntsImplicitly() throws Exception {
        var settings = load("hunt: {damage: 0, volume: 0, darkness: false}\nlearning: {enabled: false}");
        assertFalse(settings.natural());
        assertEquals(0, settings.damage());
        assertEquals(0, settings.volume());
        assertFalse(settings.darkness());
        assertFalse(settings.learning());
    }

    @Test void worldListIsTrimmedDeduplicatedAndImmutable() throws Exception {
        var settings = load("natural: {worlds: [' caves ', caves, valley], chance: 1}");
        assertEquals(java.util.Set.of("caves", "valley"), settings.worlds());
        assertThrows(UnsupportedOperationException.class, () -> settings.worlds().add("other"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "natrual: {}", "hunt: false", "natural: {enabled: 'false'}",
            "hunt: {demage: 4}", "natural: {worlds: world}", "natural: {worlds: [' ']}",
            "hunt: {speed: .NaN}", "hunt: {health: .inf}", "hunt: {max-active: 1.2}",
            "hunt: {damage: -1}", "performance: {paths-per-tick: 0}", "performance: {pose-interval: 6}",
            "learning: {planning-depth: 7}", "natural: {chance: 1.1}", "learning: {routes: 'true'}",
            "hunt: {suspense: 1}", "learning: {strategies: 0}"})
    void invalidValuesFailBeforeReload(String yaml) {
        assertThrows(IllegalArgumentException.class, () -> load(yaml));
    }

    @Test void malformedYamlIsNotSilentlyReplacedByDefaults() {
        assertThrows(InvalidConfigurationException.class, () -> load("natural: [bad"));
    }
}
