package dev.afterstep.smoke;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class PackagedPluginTest {
    private final File jar = new File(System.getProperty("afterstep.jar"));
    private ServerMock server;
    private Plugin plugin;

    @BeforeEach void start() throws Exception {
        server = MockBukkit.mock();
        plugin = MockBukkit.loadJar(jar);
        server.getPluginManager().enablePlugin(plugin);
        assertTrue(plugin.isEnabled());
        assertEquals("Afterstep", plugin.getName());
        assertEquals(System.getProperty("afterstep.version"), plugin.getPluginMeta().getVersion());
    }

    @AfterEach void stop() {
        MockBukkit.unmock();
    }

    @Test void packagedResourcesCommandsAndLifecycleWorkTogether() throws Exception {
        try (JarFile contents = new JarFile(jar)) {
            assertNotNull(contents.getEntry("plugin.yml"));
            assertNotNull(contents.getEntry("config.yml"));
            assertNotNull(contents.getEntry("dev/afterstep/AfterstepPlugin.class"));
            assertTrue(contents.stream().map(e -> e.getName()).filter(s -> s.endsWith(".class"))
                    .allMatch(s -> s.startsWith("dev/afterstep/") && !s.endsWith("Test.class")));
        }
        assertTrue(Files.isRegularFile(plugin.getDataFolder().toPath().resolve("config.yml")));
        assertNotNull(server.getPluginCommand("afterstep"));
        server.getScheduler().performTicks(25);
        server.getPluginManager().disablePlugin(plugin);
        assertFalse(plugin.isEnabled());
    }

    @Test void optOutPreventsManualStartsAndSurvivesProfileDeletion() {
        PlayerMock player = server.addPlayer("Scout");
        player.addAttachment(plugin, "afterstep.play", true);
        expect(player, "haunt off", "Hunts disabled");
        expect(player, "afterstep start", "Hunts are off");
        expect(player, "afterstep forget", "forget confirm");
        expect(player, "afterstep forget confirm", "memory is cleared");
        expect(player, "afterstep status", "disabled by player");
        expect(player, "afterstep on", "hunted again");
    }

    @Test void onlyAdminsCanReloadOrSelectOtherPlayers() {
        PlayerMock player = server.addPlayer("Scout");
        player.addAttachment(plugin, "afterstep.admin", false);
        expect(player, "afterstep reload", "Administrator permission required");
        expect(player, "afterstep stopall", "Administrator permission required");
        expect(player, "afterstep memory Alex", "Only administrators");
        expect(player, "afterstep memory", "0 hunts");
    }

    @Test void insightsArePersonalAndLoadedFromThePackagedJar() {
        PlayerMock scout = server.addPlayer("Scout");
        PlayerMock guide = server.addPlayer("Guide");
        scout.addAttachment(plugin, "afterstep.admin", false);
        guide.addAttachment(plugin, "afterstep.admin", true);
        expect(scout, "afterstep insights", "Learned sequences");
        expect(scout, "haunt insights Guide", "Only administrators");
        expect(guide, "afterstep insights Scout", "No favored sequences");
    }

    @Test void badReloadIsRejectedAndSubsequentGoodReloadSucceeds() throws Exception {
        PlayerMock player = server.addPlayer("Admin");
        player.addAttachment(plugin, "afterstep.admin", true);
        Path config = plugin.getDataFolder().toPath().resolve("config.yml");
        Files.writeString(config, "hunt: {damage: -10}");
        expect(player, "afterstep reload", "Reload rejected");
        assertTrue(plugin.isEnabled());
        Files.writeString(config, "natural: {enabled: false}");
        expect(player, "afterstep reload", "configuration reloaded");
        expect(player, "afterstep stopall", "Hunts ended");
    }

    private void expect(PlayerMock player, String command, String part) {
        assertTrue(server.dispatchCommand(player, command), command);
        String reply = player.nextMessage();
        assertNotNull(reply, command);
        assertTrue(reply.contains(part), () -> command + " returned " + reply);
    }
}
