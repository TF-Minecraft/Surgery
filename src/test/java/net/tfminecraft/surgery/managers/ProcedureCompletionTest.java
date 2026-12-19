package net.tfminecraft.surgery.managers;

import net.tfminecraft.rpcharacters.api.HealingInjuries;
import net.tfminecraft.surgery.TestCharacters;
import net.tfminecraft.surgery.procedures.ProcedureRegistry;
import net.tfminecraft.surgery.util.Texts;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;
import net.tfminecraft.tlibs.objects.api.ItemAPI;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockito.MockedStatic;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProcedureCompletionTest {
    @TempDir Path dataFolder;
    private final UUID surgeonId = UUID.randomUUID();
    private final UUID patientId = UUID.randomUUID();
    private YamlConfiguration config;
    private ProcedureRegistry procedures;
    private SurgeryStateManager state;
    private SurgeryUIUpdater ui;
    private SurgeryCompletionHandler completion;
    private SurgeryMechanicsManager mechanics;
    private SurgeryItemHandler items;
    private Player surgeon;
    private Player patient;
    private PlayerInventory surgeonInv;
    private Inventory menu;
    private TestCharacters characters;
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<HealingInjuries> injuries;
    private SentMessages sent;

    @BeforeEach
    void setUp() {
        ServerMock server = MockBukkit.mock();
        World world = server.addSimpleWorld("world");
        try (var stream = Objects.requireNonNull(getClass().getResourceAsStream("/config.yml"))) {
            config = YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        config.set("skill-fail.base-chance", 0.0);
        config.set("skill-fail.bleeding-chance", 0.0);
        config.set("skill-fail.with-sponge-chance", 0.0);
        config.set("pulse.scalpel-decrease-chance", 0.0);
        config.set("pulse.degradation-chance-bleeding", 0.0);
        config.set("complications.sepsis.fever-min", 104.0);
        config.set("complications.sepsis.fever-max", 104.0);
        config.set("complications.shock.collapse-chance", 1.0);

        procedures = new ProcedureRegistry();
        procedures.load(config, msg -> fail("Unexpected config warning: " + msg));

        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getName()).thenReturn("surgery");
        when(plugin.getLogger()).thenReturn(mock(Logger.class));
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.getResource(anyString())).thenAnswer(call -> getClass().getResourceAsStream("/" + call.getArgument(0)));
        when(plugin.isEnabled()).thenReturn(true);
        Texts.load(plugin);
        sent = SentMessages.record();

        state = new SurgeryStateManager();
        ui = mock(SurgeryUIUpdater.class);

        ItemAPI api = mock(ItemAPI.class, RETURNS_DEEP_STUBS);
        when(api.getCreator().getItemFromPath(anyString())).thenReturn(new ItemStack(Material.PAPER));
        when(api.getChecker().checkItemWithPath(any(), anyString())).thenReturn(true);

        SurgeryItemsConfig itemsConfig = mock(SurgeryItemsConfig.class);
        when(itemsConfig.getItemPath(any())).thenAnswer(c -> ((SurgeryTool) c.getArgument(0)).getDefaultPath());

        completion = new SurgeryCompletionHandler(plugin, state, ui);
        mechanics = new SurgeryMechanicsManager(plugin, api, state, ui, completion, itemsConfig);
        items = new SurgeryItemHandler(plugin, api, state, ui, mechanics, completion, itemsConfig);
        items.initialize();

        surgeon = mock(Player.class);
        patient = mock(Player.class);
        surgeonInv = mock(PlayerInventory.class);
        when(surgeonInv.getSize()).thenReturn(1);
        when(surgeon.getUniqueId()).thenReturn(surgeonId);
        when(patient.getUniqueId()).thenReturn(patientId);
        when(surgeon.getName()).thenReturn("Surgeon");
        when(patient.getName()).thenReturn("Patient");
        when(surgeon.isOnline()).thenReturn(true);
        when(patient.isOnline()).thenReturn(true);
        when(surgeon.getWorld()).thenReturn(world);
        when(patient.getWorld()).thenReturn(world);
        when(surgeon.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(patient.getLocation()).thenReturn(new Location(world, 1, 64, 0));
        when(surgeon.getInventory()).thenReturn(surgeonInv);

        characters = new TestCharacters();
        characters.activate(surgeon);
        characters.activate(patient);

        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenReturn(mock(BukkitTask.class));
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);

        bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS);
        bukkit.when(() -> Bukkit.getPlayer(surgeonId)).thenReturn(surgeon);
        bukkit.when(() -> Bukkit.getPlayer(patientId)).thenReturn(patient);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        bukkit.when(Bukkit::getConsoleSender).thenReturn(console);
        bukkit.when(() -> Bukkit.dispatchCommand(eq(console), anyString())).thenReturn(true);

        injuries = mockStatic(HealingInjuries.class);
        injuries.when(() -> HealingInjuries.cure(eq(patient), anyString())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        sent.close();
        injuries.close();
        bukkit.close();
        characters.close();
        MockBukkit.unmock();
    }

    private void startProcedure(String traitId, String ailmentName, boolean risingTemp) {
        state.setPatientUuid(surgeonId, patientId);
        state.setPatientName(surgeonId, "Patient");
        state.setSurgeonSession(surgeonId, characters.currentSession(surgeon).orElseThrow());
        state.setPatientSession(surgeonId, characters.currentSession(patient).orElseThrow());
        state.setAilment(surgeonId, traitId, ailmentName, procedures.get(traitId));
        state.setStatus(surgeonId, "Awake");
        state.setPulse(surgeonId, "Strong");
        state.setOperationSite(surgeonId, "Not sanitized");
        state.setTemperature(surgeonId, 98.6);
        state.setHasRisingTemp(surgeonId, risingTemp);
        state.setIncisions(surgeonId, 0);
        state.setUnconsciousTimer(surgeonId, 0);
        menu = new SurgeryMenuHolder(surgeonId, state.getOperationId(surgeonId)).getInventory();
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(menu);
        when(surgeon.getOpenInventory()).thenReturn(view);
    }

    private void use(SurgeryTool tool) {
        when(surgeonInv.getItem(0)).thenReturn(new ItemStack(Material.PAPER, 2));
        items.handleItemClick(surgeon, new ItemStack(Material.PAPER), tool.getSlot());
    }

    @Test
    void nonTinctureMoveStillFailsAtInstantDeathTemperature() {
        startProcedure("half_blind", "Half Blind", true);

        use(SurgeryTool.CHLOROFORM);
        use(SurgeryTool.STETHOSCOPE);
        assertEquals(104.0, state.getTemperature(surgeonId), 0.0001);

        // Pre-dressing shock still collapses the patient; revive and dress.
        use(SurgeryTool.SCALPEL);
        assertEquals("Collapsed", state.getStatus(surgeonId));
        assertNotNull(menu.getItem(SurgeryTool.DRESSING.getSlot()));
        use(SurgeryTool.SMELLING_SALTS);
        assertEquals("Unconscious", state.getStatus(surgeonId));
        use(SurgeryTool.DRESSING);
        assertTrue(state.isCured(surgeonId));
        assertEquals("Unconscious", state.getStatus(surgeonId));

        // Using a non-tincture tool at 110.0F still fails with infection.
        state.setTemperature(surgeonId, 110.0);
        use(SurgeryTool.THERMOMETER);
        assertFalse(state.hasSession(surgeonId));
        sent.assertSent(surgeon, MessageType.ERROR, "Surgery Failed!");
        sent.assertSent(surgeon, MessageType.ERROR, "The patient has succumbed to infection.");
    }

    @Test
    void halfBlindEyeSurgeryRecoversFromClampedFeverAndCompletesOnFinalCarbolicAcid() {
        startProcedure("half_blind", "Half Blind", true);

        use(SurgeryTool.CHLOROFORM);
        use(SurgeryTool.STETHOSCOPE);
        // Reveal tincture early, then cut (shock collapses), revive, and dress.
        use(SurgeryTool.THERMOMETER);
        use(SurgeryTool.SCALPEL);
        assertEquals("Collapsed", state.getStatus(surgeonId));
        use(SurgeryTool.SMELLING_SALTS);
        use(SurgeryTool.DRESSING);
        assertTrue(state.isCured(surgeonId));
        assertEquals("Unconscious", state.getStatus(surgeonId));

        // Fever has now reached 110.0F (clamped) on the 2nd red-temp turn;
        // tincture must save the patient instead of failing with infection.
        assertEquals(110.0, state.getTemperature(surgeonId), 0.0001);
        use(SurgeryTool.TINCTURE);
        assertTrue(state.hasSession(surgeonId), "Tincture must lower a clamped 110.0F fever instead of failing");
        assertEquals(104.6, state.getTemperature(surgeonId), 0.0001);

        // Close incision, refresh chloroform once cooldown allows, cool to green,
        // and finish with Carbolic Acid (must not spike temp above 100.0F).
        use(SurgeryTool.SUTURE);
        use(SurgeryTool.CHLOROFORM);
        while (state.getTemperature(surgeonId) > 100.0) {
            use(SurgeryTool.TINCTURE);
        }
        assertNotEquals("Clean", state.getOperationSite(surgeonId));
        use(SurgeryTool.CARBOLIC_ACID);

        assertFalse(state.hasSession(surgeonId), "Eye surgery should complete cleanly on final Carbolic Acid; remaining="
                + completion.remainingSteps(surgeonId) + " cured=" + state.isCured(surgeonId));
        injuries.verify(() -> HealingInjuries.cure(patient, "half_blind"));
        sent.assertSent(surgeon, MessageType.SUCCESS, "Surgery Successful!");
        assertTrue(sent.all().stream().noneMatch(s -> s.to().equals(surgeon)
                && s.message().plain().equals("Surgery Failed!")));
    }

    @Test
    void brokenArmSurgeryCompletesWithRisingTempOnFinalCarbolicAcid() {
        startProcedure("broken_arm", "Broken Arm", true);

        use(SurgeryTool.CHLOROFORM);
        use(SurgeryTool.STETHOSCOPE);
        assertEquals(2, state.getBrokenBones(surgeonId));

        use(SurgeryTool.SCALPEL);
        use(SurgeryTool.SCALPEL);
        assertEquals(2, state.getRevealedBrokenBones(surgeonId));

        // Reveal tincture and cool fever mid-procedure so it stays under 110F.
        use(SurgeryTool.THERMOMETER);
        use(SurgeryTool.TINCTURE);

        use(SurgeryTool.SPLINT);
        use(SurgeryTool.SPLINT);
        assertEquals(0, state.getBrokenBones(surgeonId));
        assertNotNull(menu.getItem(SurgeryTool.DRESSING.getSlot()));

        use(SurgeryTool.DRESSING);
        assertTrue(state.isCured(surgeonId));

        // Close both incisions, cool fever down (recovering from 110F if clamped),
        // keep patient under, and finish by cleaning the site with Carbolic Acid.
        use(SurgeryTool.SUTURE);
        use(SurgeryTool.SUTURE);
        use(SurgeryTool.TINCTURE);
        if (!state.getStatus(surgeonId).equals("Unconscious")) {
            use(SurgeryTool.CHLOROFORM);
        }
        while (state.getTemperature(surgeonId) > 100.0) {
            use(SurgeryTool.TINCTURE);
        }
        assertTrue(state.hasSession(surgeonId));
        use(SurgeryTool.CARBOLIC_ACID);

        assertFalse(state.hasSession(surgeonId), "Broken arm surgery should complete on final Carbolic Acid");
        injuries.verify(() -> HealingInjuries.cure(patient, "broken_arm"));
        sent.assertSent(surgeon, MessageType.SUCCESS, "Surgery Successful!");
        assertTrue(sent.all().stream().noneMatch(s -> s.to().equals(surgeon)
                && s.message().plain().equals("Surgery Failed!")));
    }
}
