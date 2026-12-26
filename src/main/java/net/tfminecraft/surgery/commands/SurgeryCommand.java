package net.tfminecraft.surgery.commands;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.tfminecraft.rpcharacters.api.HealingInjuries.HealingInjury;
import net.tfminecraft.surgery.SurgeryPlugin;
import net.tfminecraft.surgery.managers.SurgeryMenuManager;
import net.tfminecraft.surgery.managers.SurgeryRequestManager;
import net.tfminecraft.surgery.procedures.Ailments;
import net.tfminecraft.surgery.procedures.Durations;
import net.tfminecraft.surgery.util.Texts;
import net.tfminecraft.tlibs.character.CharacterSession;
import net.tfminecraft.tlibs.character.Characters;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class SurgeryCommand implements TabExecutor {

    private final SurgeryMenuManager menuManager;
    private final SurgeryPlugin plugin;
    private final SurgeryRequestManager requests;

    public SurgeryCommand(SurgeryMenuManager menuManager, SurgeryPlugin plugin) {
        this.menuManager = menuManager;
        this.plugin = plugin;
        this.requests = menuManager.getRequestManager();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            Texts.send(sender, MessageType.ERROR, "command-console");
            return true;
        }

        if (args.length == 0) {
            Texts.send(player, MessageType.USAGE, "command-usage");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("accept") || sub.equals("deny")) {
            String id = args.length > 1 ? args[1] : null;
            var request = requests.take(player.getUniqueId(), System.currentTimeMillis(), id);
            if (request == null) {
                Texts.send(player, MessageType.DENIED, id == null ? "request-none" : "request-stale");
            } else if (sub.equals("accept")) {
                accept(player, request);
            } else {
                deny(player, request);
            }
        } else {
            offer(player, args[0]);
        }
        return true;
    }

    // ==============================================
    // Surgeon offers to operate on a patient's worst healing ailment
    // ==============================================
    @SuppressWarnings("deprecation")
    private void offer(Player surgeon, String patientName) {
        if (!canOperate(surgeon)) {
            Texts.send(surgeon, MessageType.ERROR, "command-no-permission");
            return;
        }

        Player patient = Bukkit.getPlayerExact(patientName);
        if (patient == null || !patient.isOnline()) {
            Texts.send(surgeon, MessageType.ERROR, "command-player-not-found");
            return;
        }
        CharacterSession surgeonSession = Characters.currentSession(surgeon).orElse(null);
        CharacterSession patientSession = Characters.currentSession(patient).orElse(null);
        if (!checkCanStart(surgeon, patient, surgeonSession, patientSession)) {
            return;
        }

        HealingInjury ailment = Ailments.mostSevere(patient);
        if (ailment == null) {
            Texts.send(surgeon, MessageType.WARNING, "command-no-ailment", "patient", patient.getName());
            return;
        }

        long now = System.currentTimeMillis();
        if (requests.pending(patient.getUniqueId(), now) != null) {
            Texts.send(surgeon, MessageType.ERROR, "request-already-pending", "patient", patient.getName());
            return;
        }

        int timeoutSeconds = Math.max(10, plugin.getConfig().getInt("request-timeout-seconds", 60));
        var request = requests.offer(patientSession, surgeonSession, ailment.traitId(),
            now + timeoutSeconds * 1000L);
        if (request == null) {
            return;
        }

        String ailmentName = ChatColor.stripColor(ailment.displayName());
        String penalty = plugin.getConfig().getString("failure-healing-penalty", "12h");
        long penaltyMs = Durations.parseMs(penalty);
        Texts.send(surgeon, MessageType.INFO, "request-sent",
                "patient", patient.getName(),
                "ailment", ailmentName);
        Texts.send(patient, MessageType.CONFIRM, "request-received",
                "surgeon", surgeon.getName(),
                "ailment", ailmentName,
                "remaining", Durations.formatHours(ailment.remainingMs()),
                "extra", penaltyMs > 0 ? Durations.formatHours(penaltyMs) : penalty,
                "seconds", timeoutSeconds);
        sendConsentButtons(patient, request.id().toString());
    }

    private void sendConsentButtons(Player patient, String id) {
        Message acceptButton = Texts.get(MessageType.CONFIRM, "request-accept-button");
        Message denyButton = Texts.get(MessageType.CONFIRM, "request-deny-button");
        Component accept = acceptButton.isEmpty() ? null
                : acceptButton.component().clickEvent(ClickEvent.runCommand("/surgery accept " + id));
        Component deny = denyButton.isEmpty() ? null
                : denyButton.component().clickEvent(ClickEvent.runCommand("/surgery deny " + id));
        if (accept != null && deny != null) {
            Texts.send(patient, MessageType.CONFIRM, "request-buttons", "accept", accept, "deny", deny);
        } else if (accept != null) {
            Texts.sendComponent(patient, MessageType.CONFIRM, accept);
        } else if (deny != null) {
            Texts.sendComponent(patient, MessageType.CONFIRM, deny);
        }
    }

    // ==============================================
    // Patient agrees; the surgeon's operating menu opens
    // ==============================================
    @SuppressWarnings("deprecation")
    private void accept(Player patient, SurgeryRequestManager.Request request) {
        Player surgeon = Bukkit.getPlayer(request.surgeonId());
        if (surgeon == null || !surgeon.isOnline() || !canOperate(surgeon)) {
            Texts.send(patient, MessageType.ERROR, "request-surgeon-gone");
            return;
        }
        if (!checkCanStart(surgeon, patient, request.surgeonSession(), request.patientSession())) {
            Texts.send(patient, MessageType.ERROR, "request-cannot-start", "surgeon", surgeon.getName());
            return;
        }
        HealingInjury ailment = Ailments.find(patient, request.traitId());
        if (ailment == null) {
            Texts.send(patient, MessageType.WARNING, "request-ailment-gone");
            return;
        }

        Texts.send(patient, MessageType.SUCCESS, "request-accepted-patient", "surgeon", surgeon.getName());
        Texts.send(surgeon, MessageType.SUCCESS, "request-accepted-surgeon", "patient", patient.getName());
        menuManager.openSurgeryMenu(surgeon, patient,
            new HealingInjury(ailment.traitId(), ChatColor.stripColor(ailment.displayName()), ailment.remainingMs()));
    }

    private void deny(Player patient, SurgeryRequestManager.Request request) {
        Texts.send(patient, MessageType.INFO, "request-denied-patient");
        Player surgeon = Bukkit.getPlayer(request.surgeonId());
        if (surgeon != null) {
            Texts.send(surgeon, MessageType.ERROR, "request-denied-surgeon", "patient", patient.getName());
        }
    }

    private boolean canOperate(Player surgeon) {
        String permission = plugin.getConfig().getString("permission", "professions.physician");
        return permission == null || permission.isBlank() || surgeon.hasPermission(permission);
    }

    // ==============================================
    // Checks shared by offering and accepting; messages the surgeon on failure
    // ==============================================
    private boolean checkCanStart(Player surgeon, Player patient,
                                  CharacterSession surgeonSession, CharacterSession patientSession) {
        if (surgeonSession == null || patientSession == null
                || !Characters.isCurrent(surgeonSession) || !Characters.isCurrent(patientSession)) {
            Texts.send(surgeon, MessageType.ERROR, "command-character-required");
            return false;
        }
        // Block re-entry: opening a second menu fires the old menu's close event,
        // which fails the surgery and wipes the freshly initialized session
        if (menuManager.getStateManager().hasSession(surgeon.getUniqueId())) {
            Texts.send(surgeon, MessageType.ERROR, "command-already-in-surgery");
            return false;
        }

        if (patient.getUniqueId().equals(surgeon.getUniqueId())
                && !plugin.getConfig().getBoolean("allow-self-surgery", false)) {
            Texts.send(surgeon, MessageType.ERROR, "command-self-surgery");
            return false;
        }

        // One surgery per patient: a second surgeon opening a menu on the same
        // patient would run two independent surgeries on one body
        if (menuManager.getStateManager().isPatientInSurgery(patient.getUniqueId())) {
            Texts.send(surgeon, MessageType.ERROR, "command-patient-in-surgery");
            return false;
        }

        // A player mid-operation as a surgeon cannot also be a patient
        if (menuManager.getStateManager().hasSession(patient.getUniqueId())) {
            Texts.send(surgeon, MessageType.ERROR, "command-patient-is-operating");
            return false;
        }

        // World check first: distance() throws across worlds
        double maxDistance = plugin.getConfig().getDouble("max-surgery-distance", 5.0);
        if (!surgeon.getWorld().equals(patient.getWorld())
                || surgeon.getLocation().distance(patient.getLocation()) > maxDistance) {
            // Trim "5.0" to "5" but keep fractional configs like "7.5"
            String distance = maxDistance == Math.floor(maxDistance)
                ? String.valueOf((long) maxDistance) : String.valueOf(maxDistance);
            Texts.send(surgeon, MessageType.ERROR, "command-too-far", "distance", distance);
            return false;
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player player)) {
            return List.of();
        }
        List<String> options = new ArrayList<>();
        if (args.length != 1) {
            return options;
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        for (String sub : List.of("accept", "deny")) {
            if (sub.startsWith(prefix)) {
                options.add(sub);
            }
        }
        if (canOperate(player)) {
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (!online.equals(player) && player.canSee(online)
                        && online.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    options.add(online.getName());
                }
            }
        }
        return options;
    }
}
