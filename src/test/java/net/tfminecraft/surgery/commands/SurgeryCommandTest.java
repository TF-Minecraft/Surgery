package net.tfminecraft.surgery.commands;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.tfminecraft.rpcharacters.api.HealingInjuries.HealingInjury;
import net.tfminecraft.surgery.SurgeryPlugin;
import net.tfminecraft.surgery.TestCharacters;
import net.tfminecraft.surgery.managers.SurgeryMenuManager;
import net.tfminecraft.surgery.managers.SurgeryRequestManager;
import net.tfminecraft.surgery.managers.SurgeryStateManager;
import net.tfminecraft.surgery.procedures.Ailments;
import net.tfminecraft.surgery.util.Texts;
import net.tfminecraft.tlibs.character.CharacterSession;
import net.tfminecraft.tlibs.character.Characters;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SurgeryCommandTest {
    @TempDir Path dataFolder;
    private Player surgeon, patient;
    private SurgeryMenuManager menus;
    private SurgeryStateManager state;
    private SurgeryRequestManager requests;
    private YamlConfiguration config;
    private SurgeryCommand command;
    private Command bukkitCommand;
    private HealingInjury injury;
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<Ailments> ailments;
    private World world;
    private TestCharacters characters;
    private CharacterSession surgeonSession, patientSession;
    private SentMessages sent;

    @BeforeEach
    void setUp() {
        var server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        surgeon = player("Surgeon");
        patient = player("Patient");
        characters = new TestCharacters();
        surgeonSession = characters.activate(surgeon);
        patientSession = characters.activate(patient);
        menus = mock(SurgeryMenuManager.class);
        state = new SurgeryStateManager();
        requests = new SurgeryRequestManager();
        when(menus.getStateManager()).thenReturn(state);
        when(menus.getRequestManager()).thenReturn(requests);
        SurgeryPlugin plugin = mock(SurgeryPlugin.class);
        config = new YamlConfiguration();
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getName()).thenReturn("surgery");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.getResource(anyString())).thenAnswer(call -> getClass().getResourceAsStream("/" + call.getArgument(0)));
        Texts.load(plugin);
        sent = SentMessages.record();
        command = new SurgeryCommand(menus, plugin);
        bukkitCommand = mock(Command.class);
        injury = new HealingInjury("leg", "§cBroken leg", 7_200_000L);
        bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS);
        bukkit.when(() -> Bukkit.getPlayerExact("Patient")).thenReturn(patient);
        bukkit.when(() -> Bukkit.getPlayer(surgeon.getUniqueId())).thenReturn(surgeon);
        bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(surgeon, patient));
        ailments = mockStatic(Ailments.class);
        ailments.when(() -> Ailments.mostSevere(patient)).thenReturn(injury);
        ailments.when(() -> Ailments.find(patient, "leg")).thenReturn(injury);
    }

    @AfterEach
    void tearDown() {
        sent.close();
        ailments.close();
        bukkit.close();
        characters.close();
        MockBukkit.unmock();
    }

    private Player player(String name) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn(name);
        when(player.isOnline()).thenReturn(true);
        when(player.hasPermission(anyString())).thenReturn(true);
        when(player.canSee(any(Player.class))).thenReturn(true);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        return player;
    }

    private void run(CommandSender sender, String... args) {
        assertTrue(command.onCommand(sender, bukkitCommand, "surgery", args));
    }

    private void assertSent(CommandSender target, MessageType type, String expectedPlain) {
        sent.assertSent(target, type, expectedPlain);
    }

    private long countSent(CommandSender target, MessageType type, String expectedPlain) {
        return sent.all().stream()
                .filter(s -> s.to().equals(target) && s.message().type() == type
                        && s.message().plain().equals(expectedPlain))
                .count();
    }

    private void offerRequest() {
        requests.offer(Characters.currentSession(patient).orElse(null),
                Characters.currentSession(surgeon).orElse(null), "leg", Long.MAX_VALUE);
    }

    @Test
    void consoleUsagePermissionsAndMissingPatientsProduceFeedback() {
        CommandSender console = mock(CommandSender.class);
        run(console, "Patient");
        assertSent(console, MessageType.ERROR, "This command can only be used by players.");
        run(surgeon);
        assertSent(surgeon, MessageType.USAGE, "Usage: /surgery <player> | accept | deny");
        when(surgeon.hasPermission(anyString())).thenReturn(false);
        run(surgeon, "Patient");
        assertSent(surgeon, MessageType.ERROR, "You are not skilled enough to perform surgery. Only a trained Physician can operate.");
        when(surgeon.hasPermission(anyString())).thenReturn(true);
        bukkit.when(() -> Bukkit.getPlayerExact("Patient")).thenReturn(null);
        run(surgeon, "Patient");
        assertSent(surgeon, MessageType.ERROR, "Player not found or not online!");
        bukkit.when(() -> Bukkit.getPlayerExact("Patient")).thenReturn(patient);
        when(patient.isOnline()).thenReturn(false);
        run(surgeon, "Patient");
        assertEquals(2, countSent(surgeon, MessageType.ERROR, "Player not found or not online!"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"surgeon-busy", "self", "patient-busy", "patient-operating", "other-world", "too-far", "fractional-range"})
    void offersRejectConflictingSessionsAndDistantPatients(String reason) {
        String expected;
        switch (reason) {
            case "surgeon-busy" -> {
                state.setPatientName(surgeon.getUniqueId(), "Other");
                expected = "You are already performing surgery! Close the current menu first.";
            }
            case "self" -> {
                doReturn(surgeon.getUniqueId()).when(patient).getUniqueId();
                expected = "You cannot perform surgery on yourself!";
            }
            case "patient-busy" -> {
                state.setPatientUuid(UUID.randomUUID(), patient.getUniqueId());
                expected = "That player is already undergoing surgery!";
            }
            case "patient-operating" -> {
                state.setPatientName(patient.getUniqueId(), "Other");
                expected = "That player is busy performing surgery themselves!";
            }
            case "other-world" -> {
                when(patient.getWorld()).thenReturn(mock(World.class));
                expected = "The patient must be within 5 blocks of you!";
            }
            default -> {
                boolean fractional = reason.equals("fractional-range");
                config.set("max-surgery-distance", fractional ? 7.5 : 5.0);
                when(patient.getLocation()).thenReturn(new Location(world, 10, 64, 0));
                expected = "The patient must be within " + (fractional ? "7.5" : "5") + " blocks of you!";
            }
        }
        run(surgeon, "Patient");
        assertSent(surgeon, MessageType.ERROR, expected);
        assertNull(requests.pending(patient.getUniqueId(), 0));
        verify(menus, never()).openSurgeryMenu(any(), any(), any());
    }

    @Test
    void offersRequireAnAilmentAndDoNotReplacePendingConsent() {
        ailments.when(() -> Ailments.mostSevere(patient)).thenReturn(null);
        run(surgeon, "Patient");
        assertSent(surgeon, MessageType.WARNING, "Patient has no ailment that surgery can treat.");
        ailments.when(() -> Ailments.mostSevere(patient)).thenReturn(injury);
        offerRequest();
        var old = requests.pending(patient.getUniqueId(), 0);
        run(surgeon, "Patient");
        assertSent(surgeon, MessageType.ERROR, "Patient already has a surgery offer waiting. They need to accept or deny it first.");
        assertSame(old, requests.pending(patient.getUniqueId(), 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"surgeon", "patient", "provider"})
    void offersRequireBothReadyCharactersBeforeLookingUpInjuries(String unavailable) {
        switch (unavailable) {
            case "surgeon" -> characters.invalidate(surgeon);
            case "patient" -> characters.invalidate(patient);
            default -> characters.unregister();
        }
        run(surgeon, "Patient");
        assertSent(surgeon, MessageType.ERROR, "Both characters must be ready before surgery.");
        ailments.verifyNoInteractions();
        assertNull(requests.pending(patient.getUniqueId(), 0));
        verify(menus, never()).openSurgeryMenu(any(), any(), any());
    }

    @Test
    void offersStripFormattingDescribePenaltyAndProvideConsentButtons() {
        long before = System.currentTimeMillis();
        run(surgeon, "Patient");
        var request = requests.pending(patient.getUniqueId(), before);
        assertEquals(surgeon.getUniqueId(), request.surgeonId());
        assertEquals(surgeonSession, request.surgeonSession());
        assertEquals(patientSession, request.patientSession());
        assertEquals("leg", request.traitId());
        assertTrue(request.expiresAt() >= before + 60_000);
        assertSent(surgeon, MessageType.INFO,
                "You offered to operate on Patient's Broken leg. Waiting for them to accept...");
        assertSent(patient, MessageType.CONFIRM,
                "Dr. Surgeon offers to operate on your Broken leg (2h left to heal). If the surgery fails, it will take 12h longer to heal. This offer expires in 60s.");
        Component buttons = sent.all().stream()
                .filter(s -> s.to().equals(patient) && s.message().plain().equals("[Accept]  [Deny]"))
                .findFirst().orElseThrow().message().component();
        assertTrue(hasClickCommand(buttons, "/surgery accept " + request.id()));
        assertTrue(hasClickCommand(buttons, "/surgery deny " + request.id()));
    }

    @Test
    void sessionLostDuringDiagnosisDoesNotSendButtons() {
        ailments.when(() -> Ailments.mostSevere(patient)).thenAnswer(call -> {
            characters.invalidate(patient);
            return injury;
        });
        run(surgeon, "Patient");
        assertNull(requests.pending(patient.getUniqueId(), System.currentTimeMillis()));
        assertTrue(sent.all().isEmpty());
    }

    private String currentId() {
        return requests.pending(patient.getUniqueId(), System.currentTimeMillis()).id().toString();
    }

    @ParameterizedTest
    @ValueSource(strings = {"accept", "deny"})
    void staleClickLeavesReplacementOfferAvailable(String reply) {
        offerRequest();
        String old = currentId();
        run(patient, "deny", old);
        assertNull(requests.pending(patient.getUniqueId(), System.currentTimeMillis()));
        offerRequest();
        String replacement = currentId();
        run(patient, reply, old);
        assertSent(patient, MessageType.DENIED, "This surgery offer is no longer active");
        assertEquals(replacement, currentId());
        verify(menus, never()).openSurgeryMenu(any(), any(), any());
        run(patient, "accept", replacement);
        verify(menus).openSurgeryMenu(surgeon, patient, new HealingInjury("leg", "Broken leg", 7_200_000L));
    }

    @Test
    void blankConsentButtonsSkipEmptySideOrWholeLine() throws IOException {
        Files.writeString(dataFolder.resolve("messages.yml"), "request-deny-button: \"\"\n");
        Texts.reload();
        run(surgeon, "Patient");
        Component onlyAccept = sent.all().stream()
                .filter(s -> s.to().equals(patient) && s.message().plain().equals("[Accept]"))
                .findFirst().orElseThrow().message().component();
        assertTrue(hasClickCommand(onlyAccept, "/surgery accept " + currentId()));

        requests.clear();
        sent.clear();
        Files.writeString(dataFolder.resolve("messages.yml"), "request-accept-button: \"\"\n");
        Texts.reload();
        run(surgeon, "Patient");
        Component onlyDeny = sent.all().stream()
                .filter(s -> s.to().equals(patient) && s.message().plain().equals("[Deny]"))
                .findFirst().orElseThrow().message().component();
        assertTrue(hasClickCommand(onlyDeny, "/surgery deny " + currentId()));

        requests.clear();
        sent.clear();
        Files.writeString(dataFolder.resolve("messages.yml"),
                "request-accept-button: \"\"\nrequest-deny-button: \"\"\n");
        Texts.reload();
        run(surgeon, "Patient");
        assertTrue(sent.all().stream()
                .noneMatch(s -> s.to().equals(patient)
                        && (s.message().plain().contains("[Accept]") || s.message().plain().contains("[Deny]"))));
    }

    @Test
    void blankPermissionClampedTimeoutAndInvalidPenaltyAreHandled() {
        config.set("permission", " ");
        config.set("request-timeout-seconds", 1);
        config.set("failure-healing-penalty", "invalid");
        when(surgeon.hasPermission(anyString())).thenReturn(false);
        long before = System.currentTimeMillis();
        run(surgeon, "Patient");
        assertTrue(requests.pending(patient.getUniqueId(), before).expiresAt() >= before + 10_000);
        assertTrue(sent.all().stream().anyMatch(s -> s.to().equals(patient)
                && s.message().plain().contains("invalid longer to heal. This offer expires in 10s.")));
    }

    @Test
    void acceptsOnlyFreshConsentFromAnAvailablePermittedSurgeon() {
        run(patient, "AcCePt");
        assertSent(patient, MessageType.DENIED, "No offer | You have no surgery offer to answer.");
        offerRequest();
        bukkit.when(() -> Bukkit.getPlayer(surgeon.getUniqueId())).thenReturn(null);
        run(patient, "accept");
        assertSent(patient, MessageType.ERROR, "The physician is no longer available.");
        offerRequest();
        bukkit.when(() -> Bukkit.getPlayer(surgeon.getUniqueId())).thenReturn(surgeon);
        when(surgeon.isOnline()).thenReturn(false);
        run(patient, "accept");
        when(surgeon.isOnline()).thenReturn(true);
        when(surgeon.hasPermission(anyString())).thenReturn(false);
        offerRequest();
        run(patient, "accept");
        assertEquals(3, countSent(patient, MessageType.ERROR, "The physician is no longer available."));
        verify(menus, never()).openSurgeryMenu(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void selfSurgeryStillRequiresConsent(boolean allowed) {
        config.set("allow-self-surgery", allowed);
        bukkit.when(() -> Bukkit.getPlayerExact("Surgeon")).thenReturn(surgeon);
        ailments.when(() -> Ailments.mostSevere(surgeon)).thenReturn(injury);
        ailments.when(() -> Ailments.find(surgeon, "leg")).thenReturn(injury);

        run(surgeon, "Surgeon");
        verify(menus, never()).openSurgeryMenu(any(), any(), any());
        if (!allowed) {
            assertSent(surgeon, MessageType.ERROR, "You cannot perform surgery on yourself!");
            return;
        }
        run(surgeon, "accept");
        verify(menus).openSurgeryMenu(surgeon, surgeon, new HealingInjury("leg", "Broken leg", 7_200_000L));
    }

    @Test
    void acceptingRechecksStateAndInjuryThenOpensTheMatchingProcedure() {
        offerRequest();
        state.setPatientName(surgeon.getUniqueId(), "Other");
        run(patient, "accept");
        assertSent(patient, MessageType.ERROR, "Dr. Surgeon cannot begin the surgery right now.");
        state.cleanup(surgeon.getUniqueId());
        offerRequest();
        ailments.when(() -> Ailments.find(patient, "leg")).thenReturn(null);
        run(patient, "accept");
        assertSent(patient, MessageType.WARNING, "That ailment has already healed.");
        ailments.when(() -> Ailments.find(patient, "leg")).thenReturn(injury);
        offerRequest();
        run(patient, "accept");
        verify(menus).openSurgeryMenu(surgeon, patient, new HealingInjury("leg", "Broken leg", 7_200_000L));
        assertSent(surgeon, MessageType.SUCCESS, "Patient has agreed to the operation.");
        assertSent(patient, MessageType.SUCCESS, "You lie down on the table. Dr. Surgeon begins the operation.");
        assertNull(requests.pending(patient.getUniqueId(), 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"surgeon-switch-back", "patient-switch-back", "surgeon-reconnect",
            "patient-reconnect", "surgeon-pending", "patient-pending", "provider"})
    void acceptingRejectsConsentFromEitherPreviousCharacterSession(String changed) {
        run(surgeon, "Patient");
        assertNotNull(requests.pending(patient.getUniqueId(), 0));
        ailments.clearInvocations();
        if (changed.equals("provider")) {
            characters.unregister();
        } else {
            Player participant = changed.startsWith("surgeon") ? surgeon : patient;
            CharacterSession original = participant == surgeon ? surgeonSession : patientSession;
            characters.invalidate(participant);
            if (changed.endsWith("switch-back")) {
                characters.activate(participant);
                characters.activate(participant, original.ref().characterId());
            } else if (changed.endsWith("reconnect")) {
                characters.activate(participant, original.ref().characterId());
            }
        }
        run(patient, "accept");
        assertSent(patient, MessageType.DENIED, "No offer | You have no surgery offer to answer.");
        ailments.verifyNoInteractions();
        verify(menus, never()).openSurgeryMenu(any(), any(), any());
        assertNull(requests.pending(patient.getUniqueId(), 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"surgeon", "patient"})
    void acceptanceRechecksCapturedSessionsAfterResolvingTheSurgeon(String changed) {
        offerRequest();
        bukkit.when(() -> Bukkit.getPlayer(surgeon.getUniqueId())).thenAnswer(call -> {
            characters.invalidate(changed.equals("surgeon") ? surgeon : patient);
            return surgeon;
        });
        run(patient, "accept");
        assertSent(surgeon, MessageType.ERROR, "Both characters must be ready before surgery.");
        assertSent(patient, MessageType.ERROR, "Dr. Surgeon cannot begin the surgery right now.");
        ailments.verifyNoInteractions();
        verify(menus, never()).openSurgeryMenu(any(), any(), any());
    }

    @Test
    void denyingNotifiesTheSurgeonWhenStillAvailable() {
        run(patient, "DeNy");
        assertSent(patient, MessageType.DENIED, "No offer | You have no surgery offer to answer.");
        offerRequest();
        run(patient, "deny");
        assertSent(patient, MessageType.INFO, "You declined the operation.");
        assertSent(surgeon, MessageType.ERROR, "Patient declined the operation.");
        bukkit.when(() -> Bukkit.getPlayer(surgeon.getUniqueId())).thenReturn(null);
        offerRequest();
        run(patient, "deny");
        assertEquals(1, countSent(surgeon, MessageType.ERROR, "Patient declined the operation."));
    }

    @Test
    void completionFiltersByPermissionVisibilityPrefixAndArgumentPosition() {
        assertTrue(command.onTabComplete(surgeon, bukkitCommand, "surgery", new String[0]).isEmpty());
        assertEquals(List.of("accept", "deny", "Patient"), command.onTabComplete(surgeon, bukkitCommand, "surgery", new String[]{""}));
        assertEquals(List.of("Patient"), command.onTabComplete(surgeon, bukkitCommand, "surgery", new String[]{"PA"}));
        when(surgeon.canSee(patient)).thenReturn(false);
        assertTrue(command.onTabComplete(surgeon, bukkitCommand, "surgery", new String[]{"PA"}).isEmpty());
        when(surgeon.hasPermission(anyString())).thenReturn(false);
        assertEquals(List.of("accept", "deny"), command.onTabComplete(surgeon, bukkitCommand, "surgery", new String[]{""}));
        assertEquals(List.of("accept"), command.onTabComplete(surgeon, bukkitCommand, "surgery", new String[]{"A"}));
        assertTrue(command.onTabComplete(mock(CommandSender.class), bukkitCommand, "surgery", new String[]{""}).isEmpty());
        assertTrue(command.onTabComplete(mock(CommandSender.class), bukkitCommand, "surgery", new String[]{"A"}).isEmpty());
        assertTrue(command.onTabComplete(mock(CommandSender.class), bukkitCommand, "surgery", new String[]{"deny"}).isEmpty());
    }

    private static boolean hasClickCommand(Component component, String command) {
        ClickEvent event = component.clickEvent();
        if (event != null && event.action() == ClickEvent.Action.RUN_COMMAND && command.equals(event.value())) {
            return true;
        }
        return component.children().stream().anyMatch(child -> hasClickCommand(child, command));
    }
}
