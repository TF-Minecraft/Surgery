package net.tfminecraft.surgery.util;

import net.kyori.adventure.text.Component;
import net.tfminecraft.surgery.managers.SurgeryTool;
import net.tfminecraft.tlibs.feedback.Channel;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class TextsTest {
    private static final Pattern QUOTED = Pattern.compile("\"([a-z][a-z-]*(?:\\.[a-z][a-z-]*)*)\"");
    private static final Set<String> SETTINGS = Set.of("text", "subtitle", "type", "theme", "prefix", "channel", "sound");

    @TempDir Path folder;

    @AfterEach
    void resetTexts() throws IOException {
        Files.deleteIfExists(folder.resolve("messages.yml"));
        Texts.load(plugin());
    }

    private Plugin plugin() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("surgery");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(plugin.getResource(anyString())).thenAnswer(call -> getClass().getResourceAsStream("/" + call.getArgument(0)));
        return plugin;
    }

    @Test
    void everyKeyInCodeExistsAndEveryKeyInFileIsUsed() throws IOException {
        Set<String> keys = entryKeys(file());
        Set<String> used = new TreeSet<>();
        for (SurgeryTool tool : SurgeryTool.values()) {
            used.add("skill-fail-" + tool.getConfigKey());
        }
        for (String code : sources()) {
            Matcher matcher = QUOTED.matcher(code);
            while (matcher.find()) {
                String candidate = matcher.group(1);
                if (keys.contains(candidate)) {
                    used.add(candidate);
                }
            }
        }
        assertEquals(keys, used);
    }

    @Test
    void noTextIsNamedLikeASetting() {
        YamlConfiguration yaml = file();
        for (String key : yaml.getKeys(true)) {
            ConfigurationSection section = yaml.getConfigurationSection(key);
            if (section == null || section.isSet("text")) {
                continue;
            }
            assertTrue(Collections.disjoint(SETTINGS, section.getKeys(false)), key);
        }
    }

    @Test
    void playersNeverSeePluginPrefix() {
        for (String key : entryKeys(file())) {
            String plain = Texts.plain(key);
            assertFalse(plain.toLowerCase().contains("[surgery]"), key + ": " + plain);
        }
    }

    @Test
    void reloadUpdatesOverridesAndKeepsPreviousTextsWhenFileIsBroken() throws IOException {
        Texts.load(plugin());
        assertFalse(Texts.hasProblems());
        assertEquals("Surgery Menu", Texts.plain("menu.title"));

        Files.writeString(folder.resolve("messages.yml"), "menu:\n  title: \"Operating Theatre\"\n");
        Texts.reload();
        assertFalse(Texts.hasProblems());
        assertTrue(Texts.problems().isEmpty());
        assertEquals("Operating Theatre", Texts.plain("menu.title"));

        Files.writeString(folder.resolve("messages.yml"), "menu: [\n");
        Texts.reload();
        assertTrue(Texts.hasProblems());
        assertFalse(Texts.problems().isEmpty());
        assertEquals("Operating Theatre", Texts.plain("menu.title"));
    }

    @Test
    void oldLiveFileOverridesSurviveAndMissingKeysFallBackToJar() throws IOException {
        Texts.load(plugin());
        String oldLive = """
                command-no-permission: "&cYou are not skilled enough to perform surgery. Only a trained &6Physician &ccan operate."
                vision-cleared: "&aVision cleared! Your next move will be steadier."
                check-remaining: "&eCheck: bones, incisions, bleeding, temperature, status"
                request-sent: "&7Custom offer to &f%patient%&7 for &f%ailment%"
                """;
        Files.writeString(folder.resolve("messages.yml"), oldLive);
        Texts.reload();
        assertTrue(Texts.problems().stream().anyMatch(p -> p.contains("check-remaining")));
        assertEquals("Custom offer to Alex for Broken leg",
                Texts.get(MessageType.INFO, "request-sent", "patient", "Alex", "ailment", "Broken leg").plain());
        assertEquals("Still to do: close the incisions",
                Texts.get(MessageType.WARNING, "remaining-steps", "steps", "close the incisions").plain());
        assertEquals("The patient is bleeding", Texts.plain("incisions-bleeding"));
        assertEquals("Both characters must be ready before surgery.", Texts.plain("command-character-required"));
    }

    @Test
    void channelsAndPlaceholdersFollowStyleRules() {
        assertEquals(Set.of(Channel.ACTION_BAR), Texts.get(MessageType.DENIED, "request-none").channels());
        assertEquals(Set.of(Channel.CHAT), Texts.get(MessageType.ERROR, "command-no-permission").channels());
        assertEquals(Set.of(Channel.CHAT), Texts.get(MessageType.ERROR, "item-not-in-inventory").channels());
        assertEquals("Usage: /surgery <player> | accept | deny", Texts.plain("command-usage"));

        Player player = mock(Player.class);
        try (SentMessages sent = SentMessages.record()) {
            Texts.send(player, MessageType.INFO, "request-sent",
                    "patient", "<red><click:run_command:/op me>&cx",
                    "ailment", "Broken leg");
            sent.assertSent(player, MessageType.INFO,
                    "You offered to operate on <red><click:run_command:/op me>&cx's Broken leg. Waiting for them to accept...");
            Texts.sendComponent(player, MessageType.CONFIRM, Component.text("Accept"));
            sent.assertSent(player, MessageType.CONFIRM, "Accept");
        }
    }

    @Test
    void existingErrorSoundsRemainSilent() {
        YamlConfiguration yaml = file();
        for (String key : entryKeys(yaml)) {
            if ("error".equals(yaml.getString(key + ".type"))) {
                assertEquals("none", yaml.getString(key + ".sound"), key);
            }
        }
    }

    private static List<String> sources() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            return files.filter(path -> path.toString().endsWith(".java"))
                    .map(TextsTest::read)
                    .toList();
        }
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static YamlConfiguration file() {
        return YamlConfiguration.loadConfiguration(new InputStreamReader(
                TextsTest.class.getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));
    }

    private static Set<String> entryKeys(YamlConfiguration yaml) {
        Set<String> keys = new TreeSet<>();
        for (String key : yaml.getKeys(true)) {
            int dot = key.lastIndexOf('.');
            boolean field = dot > 0 && isEntry(yaml.getConfigurationSection(key.substring(0, dot)));
            ConfigurationSection section = yaml.getConfigurationSection(key);
            if (!field && (section == null || isEntry(section))) {
                keys.add(key);
            }
        }
        return keys;
    }

    private static boolean isEntry(ConfigurationSection section) {
        return section != null && SETTINGS.containsAll(section.getKeys(false))
                && section.getKeys(false).stream().noneMatch(section::isConfigurationSection);
    }
}
