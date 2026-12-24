package net.tfminecraft.surgery.managers;

import net.kyori.adventure.text.Component;
import net.tfminecraft.surgery.procedures.Complication;
import net.tfminecraft.surgery.procedures.Procedure;
import net.tfminecraft.surgery.util.Texts;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;
import net.tfminecraft.tlibs.objects.api.ItemAPI;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SurgeryItemHandlerTest {
    @TempDir Path dataFolder;
    private net.tfminecraft.surgery.TestCharacters identities;
    private final UUID id = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private YamlConfiguration config;
    private SurgeryStateManager state;
    private SurgeryUIUpdater ui;
    private SurgeryMechanicsManager mechanics;
    private SurgeryCompletionHandler completion;
    private SurgeryItemHandler handler;
    private ItemAPI api;
    private Player player;
    private PlayerInventory inventory;
    private Inventory menu;
    private SentMessages sent;

    @BeforeEach
    void setUp() {
        ServerMock server = MockBukkit.mock();
        identities = new net.tfminecraft.surgery.TestCharacters();
        config = new YamlConfiguration();
        config.set("skill-fail.base-chance", 0.0);
        config.set("skill-fail.bleeding-chance", 0.0);
        config.set("skill-fail.with-sponge-chance", 0.0);
        config.set("pulse.scalpel-decrease-chance", 0.0);
        JavaPlugin plugin = mock(JavaPlugin.class);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getName()).thenReturn("surgery");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.getResource(anyString())).thenAnswer(call -> getClass().getResourceAsStream("/" + call.getArgument(0)));
        Texts.load(plugin);
        sent = SentMessages.record();
        state = new SurgeryStateManager();
        state.setStatus(id, "Unconscious");
        state.setOperationSite(id, "Clean");
        state.setAilment(id, "trait", "Ailment", new Procedure("Procedure", 2, 1, 1, Set.of()));
        ui = mock(SurgeryUIUpdater.class);
        mechanics = mock(SurgeryMechanicsManager.class);
        completion = mock(SurgeryCompletionHandler.class);
        api = mock(ItemAPI.class, RETURNS_DEEP_STUBS);
        when(api.getCreator().getItemFromPath(anyString())).thenReturn(new ItemStack(Material.PAPER));
        when(api.getChecker().checkItemWithPath(any(), anyString())).thenReturn(true);
        SurgeryItemsConfig items = mock(SurgeryItemsConfig.class);
        when(items.getItemPath(any())).thenAnswer(call -> ((SurgeryTool) call.getArgument(0)).getDefaultPath());
        menu = server.createInventory(null, 54);
        player = mock(Player.class);
        inventory = mock(PlayerInventory.class);
        InventoryView view = mock(InventoryView.class);
        when(player.getUniqueId()).thenReturn(id);
        Player patient = mock(Player.class);
        when(patient.getUniqueId()).thenReturn(UUID.randomUUID());
        state.setSurgeonSession(id, identities.activate(player));
        state.setPatientSession(id, identities.activate(patient));
        when(player.getInventory()).thenReturn(inventory);
        when(player.getOpenInventory()).thenReturn(view);
        when(player.getLocation()).thenReturn(new Location(server.addSimpleWorld("world"), 0, 64, 0));
        when(view.getTopInventory()).thenReturn(menu);
        when(inventory.getSize()).thenReturn(3);
        handler = new SurgeryItemHandler(plugin, api, state, ui, mechanics, completion, items);
        handler.initialize();
    }

    @AfterEach
    void tearDown() {
        sent.close();
        identities.close();
        MockBukkit.unmock();
    }

    @Test
    void staleSessionCannotConsumeToolsOrCreateMoreOperationState() {
        var original = state.getSurgeonSession(id);
        identities.activate(player, original.ref().characterId());
        ItemStack stock = new ItemStack(Material.PAPER, 2);
        when(inventory.getItem(0)).thenReturn(stock);
        handler.handleItemClick(player, stock, SurgeryTool.SCALPEL.getSlot());
        assertEquals(2, stock.getAmount());
        verify(completion).failSurgery(player, "failure-patient-left");
        verifyNoInteractions(mechanics);
    }

    private void click(SurgeryTool tool) {
        ItemStack stock = new ItemStack(Material.PAPER, 2);
        when(inventory.getItem(0)).thenReturn(stock);
        handler.handleItemClick(player, new ItemStack(Material.PAPER), tool.getSlot());
    }

    @Test
    void spongeProtectsExactlyTheNextAction() {
        state.setBleeding(id, true);
        state.setMovesSinceLastSponge(id, 4);
        click(SurgeryTool.SPONGE);
        assertFalse(state.isBleeding(id));
        assertEquals(0, state.getMovesSinceLastSponge(id));
        assertTrue(state.hasSpongeEffect(id), "A successful sponge must protect the next action");

        config.set("skill-fail.base-chance", 1.0);
        config.set("skill-fail.with-sponge-chance", 0.0);
        state.setTemperature(id, 109.0);
        click(SurgeryTool.TINCTURE);
        assertEquals(103.6, state.getTemperature(id), 0.0001);
        assertEquals("", state.getSkillFail(id));
        assertFalse(state.hasSpongeEffect(id), "The next action must consume the protection");

        click(SurgeryTool.TINCTURE);
        assertEquals(109.0, state.getTemperature(id), 0.0001);
        assertFalse(state.getSkillFail(id).isEmpty());
    }

    @Test
    void nonToolsAndEmptyClicksHaveNoEffects() {
        handler.handleItemClick(player, null, SurgeryTool.SPONGE.getSlot());
        handler.handleItemClick(player, new ItemStack(Material.AIR), SurgeryTool.SPONGE.getSlot());
        handler.handleItemClick(player, new ItemStack(Material.PAPER), SurgeryConstants.SLOT_DIAGNOSIS);
        verifyNoInteractions(mechanics, completion, inventory);
    }

    @Test
    void cuttingAnAwakePatientFailsBeforeConsumingATool() {
        state.setStatus(id, "Awake");
        click(SurgeryTool.SCALPEL);
        assertTrue(state.hasOperated(id));
        verify(completion).failSurgery(player, "failure-stabbed-awake");
        verify(inventory, never()).getItem(anyInt());
        verifyNoInteractions(mechanics);
    }

    @Test
    void inventoryConsumptionMatchesItemPathAndPreservesUnrelatedItems() {
        ItemStack unrelated = new ItemStack(Material.STONE, 8);
        ItemStack tool = new ItemStack(Material.PAPER, 3);
        when(inventory.getItem(1)).thenReturn(unrelated);
        when(inventory.getItem(2)).thenReturn(tool);
        when(api.getChecker().checkItemWithPath(unrelated, SurgeryTool.SUTURE.getDefaultPath())).thenReturn(false);
        handler.handleItemClick(player, new ItemStack(Material.PAPER), SurgeryTool.SUTURE.getSlot());
        assertEquals(8, unrelated.getAmount());
        assertEquals(2, tool.getAmount());
        verify(mechanics).processMoveEffects(player, SurgeryTool.SUTURE);
        tool.setAmount(1);
        handler.handleItemClick(player, new ItemStack(Material.PAPER), SurgeryTool.SUTURE.getSlot());
        verify(inventory).setItem(2, null);
    }

    @Test
    void missingToolReportsErrorWithoutAdvancingTheOperation() {
        handler.handleItemClick(player, new ItemStack(Material.PAPER), SurgeryTool.SUTURE.getSlot());
        sent.assertSent(player, MessageType.ERROR, "You don't have this instrument in your inventory!");
        verify(player).playSound(any(Location.class), eq(Sound.ENTITY_VILLAGER_NO), eq(1.0f), eq(1.0f));
        verifyNoInteractions(mechanics, completion);
    }

    @Test
    void moveEffectsThatEndTheSessionPreventToolEffectsAndSuccessSounds() {
        doAnswer(call -> { state.cleanup(id); return null; }).when(mechanics).processMoveEffects(player, SurgeryTool.SUTURE);
        state.setIncisions(id, 2);
        click(SurgeryTool.SUTURE);
        assertFalse(state.hasSession(id));
        verify(ui, never()).updateIncisionBlock(any(), any(), anyInt());
        verify(player, never()).playSound(any(Location.class), eq(Sound.ENTITY_PLAYER_LEVELUP), anyFloat(), anyFloat());
    }

    @ParameterizedTest
    @EnumSource(SurgeryTool.class)
    void eachToolHasADeterministicFailureMessageAndBreakSound(SurgeryTool tool) {
        config.set("skill-fail.base-chance", 1.0);
        config.set("skill-fail.bleeding-chance", 1.0);
        config.set("skill-fail.with-sponge-chance", 1.0);
        click(tool);
        assertFalse(state.getSkillFail(id).isEmpty());
        verify(ui).updateSkillFailBlock(eq(menu), any(Component.class), eq(true));
        verify(player).playSound(any(Location.class), eq(Sound.ENTITY_ITEM_BREAK), eq(1.0f), eq(1.0f));
        verify(player, never()).playSound(any(Location.class), eq(Sound.ENTITY_PLAYER_LEVELUP), anyFloat(), anyFloat());
        switch (tool) {
            case SCALPEL -> { assertEquals("Steady", state.getPulse(id)); assertEquals(0, state.getIncisions(id)); }
            case TINCTURE -> assertEquals(104.0, state.getTemperature(id), 0.0001);
            case TRANSFUSION -> assertEquals("Unsanitary", state.getOperationSite(id));
            case SILVER_WIRE, SPLINT -> {
                assertTrue(state.isBleeding(id));
                verify(ui).sendNumberedMessage(player, MessageType.INFO, "bleeding-warning");
            }
            default -> assertFalse(state.isCured(id));
        }
    }

    @Test
    void absentAndEmptySkillFailureListsUseFallbackText() throws IOException {
        config.set("skill-fail.base-chance", 1.0);
        Files.writeString(dataFolder.resolve("messages.yml"), "skill-fail-sponge: \"\"\n");
        Texts.reload();
        click(SurgeryTool.SPONGE);
        assertEquals("Something went wrong!", state.getSkillFail(id));

        Files.writeString(dataFolder.resolve("messages.yml"),
                "skill-fail-sponge:\n  - \"   \"\nskill-fail-default: \"\"\n");
        Texts.reload();
        click(SurgeryTool.SPONGE);
        assertEquals("Something went wrong!", state.getSkillFail(id));
    }

    @Test
    void thermometerRevealsConfiguredTinctureAndHandlesMissingDefinition() {
        menu.setItem(SurgeryTool.THERMOMETER.getSlot(), new ItemStack(Material.PAPER));
        click(SurgeryTool.THERMOMETER);
        assertNull(menu.getItem(SurgeryTool.THERMOMETER.getSlot()));
        assertNotNull(menu.getItem(SurgeryTool.TINCTURE.getSlot()));
        assertTrue(state.isTemperatureTaken(id));
        verify(ui).sendNumberedMessage(player, MessageType.SUCCESS, "tincture-available");
        menu.clear();
        when(api.getCreator().getItemFromPath(anyString())).thenReturn(null);
        click(SurgeryTool.THERMOMETER);
        assertNull(menu.getItem(SurgeryTool.TINCTURE.getSlot()));
        verify(ui, times(1)).sendNumberedMessage(player, MessageType.SUCCESS, "tincture-available");
    }

    @Test
    void feverAdviceNamesTheThermometerFirstAndOnlyOnce() {
        click(SurgeryTool.SPONGE);
        verify(ui, never()).sendNumberedMessage(player, MessageType.WARNING, "fever-take-temperature");
        when(completion.hasFever(id)).thenReturn(true);
        click(SurgeryTool.SPONGE);
        click(SurgeryTool.SPONGE);
        verify(ui, times(1)).sendNumberedMessage(player, MessageType.WARNING, "fever-take-temperature");
        click(SurgeryTool.THERMOMETER);
        click(SurgeryTool.SPONGE);
        verify(ui, never()).sendNumberedMessage(player, MessageType.WARNING, "fever-give-tincture");
    }

    @Test
    void septicWoundRepeatsTheFeverAdviceForTheToolsOnTheTray() {
        state.setAilment(id, "sepsis", "Sepsis", new Procedure("Sepsis", 1, 0, 0, Set.of(Complication.SEPSIS)));
        when(completion.hasFever(id)).thenReturn(true);
        click(SurgeryTool.CHLOROFORM);
        click(SurgeryTool.STETHOSCOPE);
        verify(ui, times(2)).sendNumberedMessage(player, MessageType.WARNING, "fever-take-temperature");
        click(SurgeryTool.THERMOMETER);
        click(SurgeryTool.STETHOSCOPE);
        verify(ui).sendNumberedMessage(player, MessageType.WARNING, "fever-give-tincture");
        verify(ui, times(2)).sendNumberedMessage(player, MessageType.WARNING, "fever-take-temperature");
    }

    @Test
    void settingTheLastBoneInAClosedWoundSaysHowManyIncisionsAreMissing() {
        state.setBrokenBones(id, 2);
        state.setRevealedBrokenBones(id, 2);
        state.setIncisions(id, 1);
        click(SurgeryTool.SPLINT);
        verify(ui, never()).sendNumberedMessage(player, MessageType.WARNING, "dressing-needs-incisions", "incisions", 1);
        click(SurgeryTool.SPLINT);
        verify(ui).sendNumberedMessage(player, MessageType.WARNING, "dressing-needs-incisions", "incisions", 1);
        state.setBrokenBones(id, 1);
        state.setIncisions(id, 2);
        click(SurgeryTool.SPLINT);
        verify(ui, times(1)).sendNumberedMessage(eq(player), eq(MessageType.WARNING), eq("dressing-needs-incisions"), any(), any());
    }

    @Test
    void examinationRevealsBonesAndUsesAlreadyMadeIncisions() {
        state.setIncisions(id, 3);
        click(SurgeryTool.STETHOSCOPE);
        assertTrue(state.isExamined(id));
        assertEquals(1, state.getBrokenBones(id));
        assertEquals(1, state.getShatteredBones(id));
        verify(ui).updateDiagnosisBlock(menu, id);
        verify(mechanics).handleBoneReveal(player, menu, id, 3);
        verify(mechanics).checkForDressing(player, menu, id, 3);
    }

    @Test
    void examinationFindsSepsisWithoutReducingAnExistingFever() {
        config.set("complications.sepsis.fever-min", 102.0);
        config.set("complications.sepsis.fever-max", 102.0);
        state.setAilment(id, "sepsis", "Sepsis", new Procedure("Sepsis", 1, 0, 0, Set.of(Complication.SEPSIS)));
        click(SurgeryTool.STETHOSCOPE);
        assertTrue(state.hasRisingTemp(id));
        assertEquals(102.0, state.getTemperature(id));
        state.setTemperature(id, 108.0);
        click(SurgeryTool.STETHOSCOPE);
        assertEquals(108.0, state.getTemperature(id));
        verify(ui, times(2)).sendNumberedMessage(player, MessageType.INFO, "sepsis-found");
    }

    @Test
    void scalpelCreatesDirtyIncisionsWeakensPulseAndRefreshesTools() {
        config.set("pulse.scalpel-decrease-chance", 1.0);
        click(SurgeryTool.SCALPEL);
        assertTrue(state.hasOperated(id));
        assertEquals(1, state.getIncisions(id));
        assertEquals("Unclean", state.getOperationSite(id));
        assertEquals("Steady", state.getPulse(id));
        // Once by the scalpel, once by the end-of-move bleeding refresh
        verify(ui, times(2)).updateIncisionBlock(menu, id, 1);
        verify(mechanics).handleBoneReveal(player, menu, id, 1);
        verify(mechanics).updateDynamicTools(player, menu, id);
        verify(mechanics).checkForDressing(player, menu, id, 1);
        config.set("pulse.scalpel-decrease-chance", 0.0);
        click(SurgeryTool.SCALPEL);
        assertEquals(2, state.getIncisions(id));
        assertEquals("Steady", state.getPulse(id));
        verify(ui, times(1)).updateOperationSiteBlock(menu, id, "Unclean");
    }

    @Test
    void suturesStopBleedingOnlyWhenLastIncisionClosesAndNeverGoNegative() {
        state.setIncisions(id, 2);
        state.setBleeding(id, true);
        click(SurgeryTool.SUTURE);
        assertEquals(1, state.getIncisions(id));
        assertTrue(state.isBleeding(id));
        click(SurgeryTool.SUTURE);
        assertEquals(0, state.getIncisions(id));
        assertFalse(state.isBleeding(id));
        click(SurgeryTool.SUTURE);
        assertEquals(0, state.getIncisions(id));
    }

    @Test
    void tinctureClampsAtNormalTemperatureAndDeathThreshold() {
        state.setTemperature(id, 100.0);
        click(SurgeryTool.TINCTURE);
        assertEquals(98.6, state.getTemperature(id));
        verify(ui).sendNumberedMessage(player, MessageType.SUCCESS, "temperature-reduced");
        config.set("skill-fail.base-chance", 1.0);
        state.setTemperature(id, 109.0);
        click(SurgeryTool.TINCTURE);
        assertEquals(110.0, state.getTemperature(id));
    }

    @Test
    void transfusionImprovesPulseAndCarbolicAcidProtectsTheCleanSite() {
        state.setPulse(id, "Weak");
        state.setOperationSite(id, "Unsanitary");
        click(SurgeryTool.TRANSFUSION);
        assertEquals("Steady", state.getPulse(id));
        verify(ui).updatePulseBlock(menu, id, "Steady");
        click(SurgeryTool.CARBOLIC_ACID);
        assertEquals("Clean", state.getOperationSite(id));
        assertTrue(state.hasAntisepticProtection(id));
        verify(ui).sendNumberedMessage(player, MessageType.SUCCESS, "operation-clean");
    }

    @Test
    void chloroformSedatesAwakePatientsAndCanBeReusedAfterCooldown() {
        state.setStatus(id, "Awake");
        click(SurgeryTool.CHLOROFORM);
        assertEquals("Unconscious", state.getStatus(id));
        assertEquals(0, state.getUnconsciousTimer(id));
        assertTrue(state.hasOperated(id));
        state.setStatus(id, "Coming to");
        state.setUnconsciousTimer(id, 4);
        click(SurgeryTool.CHLOROFORM);
        assertEquals("Unconscious", state.getStatus(id));
        assertEquals(0, state.getUnconsciousTimer(id));
        verify(completion, never()).failSurgery(any(), anyString());
    }

    @Test
    void chloroformFailureCannotWriteIntoAnOperationStartedByItsCompletionCommand() {
        state.setUnconsciousTimer(id, 1);
        long original = state.getOperationId(id);
        doAnswer(call -> {
            state.cleanup(id);
            state.setSkillFail(id, "Replacement state");
            return null;
        }).when(completion).failSurgery(player, "failure-anesthetic-misuse");
        click(SurgeryTool.CHLOROFORM);
        assertNotEquals(original, state.getOperationId(id));
        assertEquals("Replacement state", state.getSkillFail(id));
        verify(ui, never()).updateSkillFailBlock(any(), any(), anyBoolean());
        verify(completion, never()).handleSuccess(any());
    }

    @Test
    void chloroformMisuseEndsTheSessionWithoutSuccessFeedback() {
        state.setUnconsciousTimer(id, 1);
        doAnswer(call -> { state.cleanup(id); return null; }).when(completion).failSurgery(player, "failure-anesthetic-misuse");
        click(SurgeryTool.CHLOROFORM);
        verify(completion).failSurgery(player, "failure-anesthetic-misuse");
        assertFalse(state.hasSession(id));
        verify(ui, never()).updateSkillFailBlock(any(), any(), anyBoolean());
        verify(player, never()).playSound(any(Location.class), eq(Sound.ENTITY_PLAYER_LEVELUP), anyFloat(), anyFloat());
    }

    @Test
    void smellingSaltsReviveCollapsedPatientsAndRemoveTheirDeadline() {
        state.setStatus(id, "Collapsed");
        state.setCollapseCountdown(id, 1);
        menu.setItem(SurgeryTool.SMELLING_SALTS.getSlot(), new ItemStack(Material.PAPER));
        click(SurgeryTool.SMELLING_SALTS);
        assertEquals("Unconscious", state.getStatus(id));
        assertNull(state.getCollapseCountdown(id));
        assertNull(menu.getItem(SurgeryTool.SMELLING_SALTS.getSlot()));
        click(SurgeryTool.SMELLING_SALTS);
        verify(ui, times(1)).updateStatusBlock(menu, id, "Unconscious");
    }

    @Test
    void silverWireConvertsShatteredBonesAndSplintFinishesRepair() {
        state.setShatteredBones(id, 2);
        state.setRevealedShatteredBones(id, 2);
        click(SurgeryTool.SILVER_WIRE);
        assertEquals(1, state.getShatteredBones(id));
        assertEquals(1, state.getRevealedShatteredBones(id));
        assertEquals(1, state.getBrokenBones(id));
        assertEquals(1, state.getRevealedBrokenBones(id));
        click(SurgeryTool.SPLINT);
        assertEquals(0, state.getBrokenBones(id));
        assertEquals(0, state.getRevealedBrokenBones(id));
        verify(mechanics).checkForDressing(player, menu, id, 0);
        state.setRevealedShatteredBones(id, 0);
        click(SurgeryTool.SILVER_WIRE);
        assertEquals(0, state.getShatteredBones(id));
        assertEquals(0, state.getRevealedShatteredBones(id));
        state.setRevealedBrokenBones(id, 0);
        click(SurgeryTool.SPLINT);
        assertEquals(0, state.getBrokenBones(id));
        assertEquals(0, state.getRevealedBrokenBones(id));
        click(SurgeryTool.SILVER_WIRE);
        click(SurgeryTool.SPLINT);
        assertEquals(0, state.getBrokenBones(id));
        assertEquals(0, state.getShatteredBones(id));
    }

    @Test
    void arteryForcepsRequireAnOpenBleedingWound() {
        state.setBleeding(id, true);
        click(SurgeryTool.ARTERY_FORCEPS);
        assertTrue(state.isBleeding(id));
        state.setIncisions(id, 1);
        state.setMovesSinceLastSponge(id, 5);
        click(SurgeryTool.ARTERY_FORCEPS);
        assertFalse(state.isBleeding(id));
        // Clamping restarts the haemorrhage interval like a sponge
        assertEquals(0, state.getMovesSinceLastSponge(id));
        click(SurgeryTool.ARTERY_FORCEPS);
        verify(mechanics, times(1)).updateDynamicTools(player, menu, id);
    }

    @Test
    void dressingTreatsTheConditionAndOnlyCompletesWhenAllChecksPass() {
        menu.setItem(SurgeryTool.DRESSING.getSlot(), new ItemStack(Material.PAPER));
        when(completion.remainingSteps(id)).thenReturn(List.of("bring the fever down"));
        click(SurgeryTool.DRESSING);
        assertTrue(state.isCured(id));
        assertNull(menu.getItem(SurgeryTool.DRESSING.getSlot()));
        verify(ui).sendNumberedMessage(player, MessageType.WARNING, "condition-treated-incomplete");
        verify(ui).sendNumberedMessage(player, MessageType.WARNING, "remaining-steps", "steps", "bring the fever down");
        verify(completion, never()).handleSuccess(player);
        when(completion.isSurgerySuccessful(id)).thenReturn(true);
        click(SurgeryTool.DRESSING);
        verify(completion).handleSuccess(player);
        verify(ui, times(1)).sendNumberedMessage(player, MessageType.WARNING, "condition-treated-incomplete");
    }

    @Test
    void postDressingMovesReportRemainingStepsUntilComplete() {
        state.setCured(id, true);
        when(completion.isSurgerySuccessful(id)).thenReturn(false);
        when(completion.remainingSteps(id)).thenReturn(List.of("bring the fever down"));
        click(SurgeryTool.CARBOLIC_ACID);
        verify(ui).sendNumberedMessage(player, MessageType.WARNING, "remaining-steps", "steps", "bring the fever down");
        verify(completion, never()).handleSuccess(player);

        config.set("skill-fail.base-chance", 1.0);
        click(SurgeryTool.CARBOLIC_ACID);
        verify(ui, times(1)).sendNumberedMessage(player, MessageType.WARNING, "remaining-steps", "steps", "bring the fever down");
    }

    @Test
    void successfulTransfusionAndTinctureResetTheirDangerCounters() {
        state.setPulse(id, "Extremely Weak");
        state.setExtremelyWeakCounter(id, 2);
        config.set("skill-fail.base-chance", 1.0);
        click(SurgeryTool.TRANSFUSION);
        assertEquals(2, state.getExtremelyWeakCounter(id));

        config.set("skill-fail.base-chance", 0.0);
        click(SurgeryTool.TRANSFUSION);
        assertEquals("Weak", state.getPulse(id));
        assertEquals(0, state.getExtremelyWeakCounter(id));

        state.setTemperature(id, 110.0);
        state.setRedTempCounter(id, 2);
        click(SurgeryTool.TINCTURE);
        assertEquals(104.6, state.getTemperature(id), 0.0001);
        assertEquals(0, state.getRedTempCounter(id));
    }
}
