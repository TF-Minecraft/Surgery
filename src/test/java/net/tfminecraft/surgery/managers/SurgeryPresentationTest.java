package net.tfminecraft.surgery.managers;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.surgery.procedures.Procedure;
import net.tfminecraft.surgery.util.Texts;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;
import net.tfminecraft.tlibs.objects.api.ItemAPI;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SurgeryPresentationTest {
    @TempDir Path directory;
    private ServerMock server;
    private JavaPlugin plugin;
    private YamlConfiguration config;
    private Logger logger;
    private SurgeryStateManager state;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        plugin = mock(JavaPlugin.class);
        config = new YamlConfiguration();
        logger = mock(Logger.class);
        when(plugin.getName()).thenReturn("surgery");
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getResource(anyString())).thenAnswer(call -> getClass().getResourceAsStream("/" + call.getArgument(0)));
        doAnswer(call -> {
            String resource = call.getArgument(0);
            try (InputStream in = plugin.getResource(resource)) {
                Files.copy(in, directory.resolve(resource));
            }
            return null;
        }).when(plugin).saveResource(anyString(), eq(false));
        Texts.load(plugin);
        state = new SurgeryStateManager();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void statusColorsAndProgressionDescribeAllClinicalStates() {
        new SurgeryConstants();
        String[] pulses = {"Strong", "Steady", "Weak", "Extremely Weak", "unknown"};
        Material[] colors = {Material.LIME_CONCRETE, Material.YELLOW_CONCRETE,
                Material.ORANGE_CONCRETE, Material.RED_CONCRETE, Material.GRAY_CONCRETE};
        String[] improved = {"Strong", "Strong", "Steady", "Weak", "Strong"};
        String[] worsened = {"Steady", "Weak", "Extremely Weak", "Extremely Weak", "Extremely Weak"};
        for (int i = 0; i < pulses.length; i++) {
            assertEquals(colors[i], SurgeryConstants.getPulseColor(pulses[i]));
            assertEquals(improved[i], SurgeryConstants.improvePulse(pulses[i]));
            assertEquals(worsened[i], SurgeryConstants.worsenPulse(pulses[i]));
        }
        String[] statuses = {"Unconscious", "Awake", "Coming to", "Collapsed", "unknown"};
        String[] sites = {"Clean", "Not sanitized", "Unclean", "Unsanitary", "unknown"};
        for (int i = 0; i < statuses.length; i++) {
            assertEquals(colors[i], SurgeryConstants.getStatusColor(statuses[i]));
            assertEquals(colors[i], SurgeryConstants.getOperationSiteColor(sites[i]));
        }
        double[] temperatures = {100, 100.1, 104, 104.1, 106, 106.1};
        Material[] temperatureColors = {Material.LIME_CONCRETE, Material.YELLOW_CONCRETE,
                Material.YELLOW_CONCRETE, Material.ORANGE_CONCRETE, Material.ORANGE_CONCRETE, Material.RED_CONCRETE};
        for (int i = 0; i < temperatures.length; i++) {
            assertEquals(temperatureColors[i], SurgeryConstants.getTemperatureColor(temperatures[i]));
        }
        assertEquals(Material.LIME_CONCRETE, SurgeryConstants.getIncisionColor(0));
        assertEquals(Material.YELLOW_CONCRETE, SurgeryConstants.getIncisionColor(1));
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.ROOT);
            assertEquals("98.6°F / 37.0°C", SurgeryConstants.formatTemperature(98.6));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void itemConfigCreatesDefaultsAndPreservesCustomPaths() throws Exception {
        SurgeryItemsConfig items = new SurgeryItemsConfig(plugin);
        assertTrue(Files.isRegularFile(directory.resolve("surgeryItemsConfig.yml")));
        for (SurgeryTool tool : SurgeryTool.values()) {
            assertEquals(tool.getDefaultPath(), items.getItemPath(tool));
            assertEquals(tool, SurgeryTool.fromSlot(tool.getSlot()));
        }
        assertNull(SurgeryTool.fromSlot(-1));
        assertNull(SurgeryTool.fromSlot(SurgeryConstants.SLOT_PULSE));
        Files.writeString(directory.resolve("surgeryItemsConfig.yml"), "items:\n  sponge: custom.sponge\n");
        items = new SurgeryItemsConfig(plugin);
        assertEquals("custom.sponge", items.getItemPath(SurgeryTool.SPONGE));
        assertEquals(SurgeryTool.SCALPEL.getDefaultPath(), items.getItemPath(SurgeryTool.SCALPEL));
    }

    @Test
    void itemConfigFallsBackIfBundledResourceIsMissingOrUnreadable() throws Exception {
        doReturn(null).when(plugin).getResource("surgeryItemsConfig.yml");
        assertEquals(SurgeryTool.SPONGE.getDefaultPath(), new SurgeryItemsConfig(plugin).getItemPath(SurgeryTool.SPONGE));
        InputStream broken = mock(InputStream.class);
        when(broken.transferTo(any())).thenThrow(new IOException("broken resource"));
        doReturn(broken).when(plugin).getResource("surgeryItemsConfig.yml");
        assertEquals(SurgeryTool.SPONGE.getDefaultPath(), new SurgeryItemsConfig(plugin).getItemPath(SurgeryTool.SPONGE));
        verify(logger).severe("Could not create surgeryItemsConfig.yml: broken resource");
        verify(broken).close();
    }

    @Test
    void messagesAndInfoBlocksShowTheCurrentState() throws Exception {
        PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
        SurgeryUIUpdater ui = new SurgeryUIUpdater(plugin, state);
        ItemStack info = ui.createInfoBlock(Material.PAPER, Component.text("Name"), Component.text("Description"));
        assertEquals("Name", plain.serialize(info.getItemMeta().displayName()));
        assertEquals(List.of("Description"), info.getItemMeta().lore().stream().map(plain::serialize).toList());
        assertEquals(Material.AIR, ui.createInfoBlock(Material.AIR, Component.text("Name"), Component.text("Description")).getType());
        assertEquals(Material.AIR, ui.createInfoBlock(Material.AIR, Component.text("Name"), List.of(Component.text("Line"))).getType());

        PlayerMock player = server.addPlayer();
        UUID id = player.getUniqueId();
        Inventory menu = server.createInventory(null, 54);
        state.setAilment(id, "leg", "Broken leg", new Procedure("Bone repair", 2, 1, 2, Set.of()));
        ui.updateDiagnosisBlock(menu, id);
        assertEquals(Material.RED_CONCRETE, menu.getItem(SurgeryConstants.SLOT_DIAGNOSIS).getType());
        state.setExamined(id, true);
        state.setRevealedBrokenBones(id, 1);
        state.setRevealedShatteredBones(id, 2);
        ui.updateDiagnosisBlock(menu, id);
        assertEquals(Material.YELLOW_CONCRETE, menu.getItem(SurgeryConstants.SLOT_DIAGNOSIS).getType());
        assertTrue(loreLines(menu.getItem(SurgeryConstants.SLOT_DIAGNOSIS), plain).stream()
                .anyMatch(s -> s.contains("Shattered Bones: 2")));
        state.setCured(id, true);
        ui.updateDiagnosisBlock(menu, id);
        assertEquals(Material.YELLOW_CONCRETE, menu.getItem(SurgeryConstants.SLOT_DIAGNOSIS).getType());
        List<String> curedLore = loreLines(menu.getItem(SurgeryConstants.SLOT_DIAGNOSIS), plain);
        assertTrue(curedLore.contains("Treated and dressed"));
        assertTrue(curedLore.contains("Finish the surgery to close it"));
        state.setAilment(id, "eye", "Eye", new Procedure("Eye repair", 1, 0, 0, Set.of()));
        ui.updateDiagnosisBlock(menu, id);
        assertFalse(loreLines(menu.getItem(SurgeryConstants.SLOT_DIAGNOSIS), plain).stream()
                .anyMatch(s -> s.contains("Bones")));
        state.setAilment(id, "unknown", "Unknown", null);
        ui.updateDiagnosisBlock(menu, id);
        assertEquals(Material.RED_CONCRETE, menu.getItem(SurgeryConstants.SLOT_DIAGNOSIS).getType());

        state.setBleeding(id, true);
        ui.updateIncisionBlock(menu, id, 0);
        assertEquals(Material.RED_CONCRETE, menu.getItem(SurgeryConstants.SLOT_INCISIONS).getType());
        assertEquals(List.of("0", "The patient is bleeding"), loreLines(menu.getItem(SurgeryConstants.SLOT_INCISIONS), plain));

        Files.writeString(directory.resolve("messages.yml"), "incisions-bleeding: \"\"\nbleeding-warning: \"   \"\n");
        Texts.reload();
        ui.updateIncisionBlock(menu, id, 0);
        assertEquals(List.of("0"), loreLines(menu.getItem(SurgeryConstants.SLOT_INCISIONS), plain));

        state.setBleeding(id, false);
        ui.updateIncisionBlock(menu, id, 2);
        assertEquals(List.of("2"), loreLines(menu.getItem(SurgeryConstants.SLOT_INCISIONS), plain));

        ui.updateTemperatureBlock(menu, id, 107);
        for (String site : List.of("Clean", "Not sanitized", "Unclean", "Unsanitary", "CustomSite")) {
            ui.updateOperationSiteBlock(menu, id, site);
        }
        assertEquals(List.of("CustomSite"), loreLines(menu.getItem(SurgeryConstants.SLOT_OPERATION_SITE), plain));
        ui.updateOperationSiteBlock(menu, id, "Clean");
        for (String status : List.of("Awake", "Unconscious", "Collapsed", "Coming to", "CustomStatus")) {
            ui.updateStatusBlock(menu, id, status);
        }
        assertEquals(List.of("CustomStatus"), loreLines(menu.getItem(SurgeryConstants.SLOT_STATUS), plain));
        ui.updateStatusBlock(menu, id, "Unconscious");
        for (String pulse : List.of("Strong", "Steady", "Weak", "Extremely Weak", "CustomPulse")) {
            ui.updatePulseBlock(menu, id, pulse);
        }
        assertEquals(List.of("CustomPulse"), loreLines(menu.getItem(SurgeryConstants.SLOT_PULSE), plain));
        ui.updatePulseBlock(menu, id, "Weak");
        assertEquals(Material.YELLOW_CONCRETE, menu.getItem(SurgeryConstants.SLOT_INCISIONS).getType());
        assertEquals(Material.RED_CONCRETE, menu.getItem(SurgeryConstants.SLOT_TEMPERATURE).getType());
        assertEquals(Material.LIME_CONCRETE, menu.getItem(SurgeryConstants.SLOT_OPERATION_SITE).getType());
        assertEquals(Material.LIME_CONCRETE, menu.getItem(SurgeryConstants.SLOT_STATUS).getType());
        assertEquals(Material.ORANGE_CONCRETE, menu.getItem(SurgeryConstants.SLOT_PULSE).getType());

        ui.updateSkillFailBlock(menu, Component.empty(), false);
        assertEquals(Material.LIME_CONCRETE, menu.getItem(SurgeryConstants.SLOT_SKILL_FAIL).getType());
        assertEquals(List.of("Nothing to show here"), loreLines(menu.getItem(SurgeryConstants.SLOT_SKILL_FAIL), plain));
        ui.updateSkillFailBlock(menu, Component.text("Dropped the sponge"), true);
        assertEquals(Material.RED_CONCRETE, menu.getItem(SurgeryConstants.SLOT_SKILL_FAIL).getType());
        assertEquals(List.of("Dropped the sponge"), loreLines(menu.getItem(SurgeryConstants.SLOT_SKILL_FAIL), plain));

        state.setMoveCount(id, 2);
        try (SentMessages sent = SentMessages.record()) {
            ui.sendNumberedMessage(player, MessageType.INFO, "bleeding-warning");
            sent.assertNothingSent();
            ui.sendNumberedMessage(player, MessageType.SUCCESS, "temperature-reduced");
            sent.assertSent(player, MessageType.INFO, "[Move 3] The tincture brings the fever down.");
        }
    }

    private static List<String> loreLines(ItemStack item, PlainTextComponentSerializer plain) {
        return item.getItemMeta().lore().stream().map(plain::serialize).toList();
    }

    @Test
    void menusInitializePatientStateAndOnlyStartingTools() {
        SurgeryItemsConfig items = mock(SurgeryItemsConfig.class);
        when(items.getItemPath(any())).thenAnswer(c -> ((SurgeryTool) c.getArgument(0)).getDefaultPath());
        when(items.getItemPath(SurgeryTool.SPONGE)).thenReturn(null);
        ItemAPI api = mock(ItemAPI.class, RETURNS_DEEP_STUBS);
        when(api.getCreator().getItemFromPath(anyString())).thenReturn(new ItemStack(Material.PAPER));
        when(api.getCreator().getItemFromPath(SurgeryTool.SCALPEL.getDefaultPath())).thenReturn(null);
        SurgeryUIUpdater ui = new SurgeryUIUpdater(plugin, state);
        SurgeryMenuBuilder builder = new SurgeryMenuBuilder(plugin, api, state, ui, items);
        PlayerMock player = server.addPlayer();
        ThreadLocalRandom random = mock(ThreadLocalRandom.class);
        when(random.nextBoolean()).thenReturn(true, false);
        when(random.nextDouble()).thenReturn(0.5);
        config.set("temperature.rising-temp-min", 100);
        config.set("temperature.rising-temp-max", 104);
        try (MockedStatic<ThreadLocalRandom> randomness = mockStatic(ThreadLocalRandom.class)) {
            randomness.when(ThreadLocalRandom::current).thenReturn(random);
            state.setPatientName(player.getUniqueId(), "Patient");
            builder.buildAndOpenMenu(player);
            Inventory menu = player.getOpenInventory().getTopInventory();
            assertInstanceOf(SurgeryMenuHolder.class, menu.getHolder());
            assertSame(menu, menu.getHolder().getInventory());
            assertNull(menu.getItem(SurgeryTool.DRESSING.getSlot()));
            assertNull(menu.getItem(SurgeryTool.SPONGE.getSlot()));
            assertEquals(Material.PAPER, menu.getItem(SurgeryTool.SUTURE.getSlot()).getType());
            assertEquals(102.0, state.getTemperature(player.getUniqueId()));
            assertTrue(state.hasRisingTemp(player.getUniqueId()));
            assertEquals("Awake", state.getStatus(player.getUniqueId()));
            assertFalse(state.isBleeding(player.getUniqueId()));
            assertFalse(state.isCured(player.getUniqueId()));
            assertEquals(0, state.getIncisions(player.getUniqueId()));
            assertEquals(0, state.getBrokenBones(player.getUniqueId()));
            assertEquals(0, state.getShatteredBones(player.getUniqueId()));
            builder.buildAndOpenMenu(player);
            assertFalse(state.hasRisingTemp(player.getUniqueId()));
            assertEquals(98.6, state.getTemperature(player.getUniqueId()));
        }
        verify(logger, times(2)).warning("[Surgery] Could not load item: null");
        verify(logger, times(2)).warning("[Surgery] Could not load item: " + SurgeryTool.SCALPEL.getDefaultPath());
    }
}
