package net.tfminecraft.surgery.managers;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.surgery.procedures.Complication;
import net.tfminecraft.surgery.procedures.Procedure;
import net.tfminecraft.surgery.util.Texts;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.objects.api.ItemAPI;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

// ==============================================
// Handles all surgery item clicks and tool logic
// ==============================================
public class SurgeryItemHandler {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final JavaPlugin plugin;
    private final ItemAPI api;
    private final SurgeryStateManager stateManager;
    private final SurgeryUIUpdater uiUpdater;
    private final SurgeryMechanicsManager mechanicsManager;
    private final SurgeryCompletionHandler completionHandler;
    private final SurgeryItemsConfig itemsConfig;

    public SurgeryItemHandler(JavaPlugin plugin, ItemAPI api, SurgeryStateManager stateManager,
                              SurgeryUIUpdater uiUpdater, SurgeryMechanicsManager mechanicsManager,
                              SurgeryCompletionHandler completionHandler, SurgeryItemsConfig itemsConfig) {
        this.plugin = plugin;
        this.api = api;
        this.stateManager = stateManager;
        this.uiUpdater = uiUpdater;
        this.mechanicsManager = mechanicsManager;
        this.completionHandler = completionHandler;
        this.itemsConfig = itemsConfig;
    }

    // ==============================================
    // Kept for lifecycle compatibility; skill fail lines are read dynamically via Texts
    // ==============================================
    public void initialize() {
        // Texts loads messages.yml during plugin enable and serves overrides dynamically.
    }

    // ==============================================
    // Handles clicking on a surgery menu item
    // ==============================================
    public void handleItemClick(Player player, ItemStack clickedItem, int slot) {
        if (clickedItem == null || clickedItem.getType().isAir()) {
            return;
        }

        // Ignore clicks on info blocks and anything that is not a tool
        SurgeryTool tool = SurgeryTool.fromSlot(slot);
        if (tool == null) {
            return;
        }

        UUID playerId = player.getUniqueId();
        if (!stateManager.isCurrent(playerId)) {
            completionHandler.failSurgery(player, "failure-patient-left");
            return;
        }
        long operation = stateManager.getOperationId(playerId);

        // Special check for scalpel - cannot be used when patient is awake
        if (tool == SurgeryTool.SCALPEL && stateManager.getStatus(playerId).equals("Awake")) {
            stateManager.setOperated(playerId, true);
            completionHandler.failSurgery(player, "failure-stabbed-awake");
            return;
        }

        // Check if the player has this item in their inventory and remove it
        if (removeItemFromPlayer(player, tool)) {
            // Process per-move effects before updating menu
            mechanicsManager.processMoveEffects(player, tool);

            // Move effects may have ended the surgery (death timers, fever, bleed-out);
            // the session is cleaned up and the menu is closed, so stop here
            if (stateManager.getOperationId(playerId) != operation) {
                return;
            }

            // Update the menu based on what was clicked
            updateMenu(player, tool);

            // Tool handling can also end the operation (for example, chloroform
            // misuse). Completion owns the final feedback once the session ends.
            if (stateManager.getOperationId(playerId) != operation) {
                return;
            }

            // Play correct sound only if no skill fail occurred
            String skillFailMsg = stateManager.getSkillFail(playerId);
            if (skillFailMsg.isEmpty()) {
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0f, 1.0f);
            }
        } else {
            // Player doesn't have the item - show error in chat (menu covers action bar)
            Texts.send(player, MessageType.ERROR, "item-not-in-inventory");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
        }
    }

    // ==============================================
    // Updates the menu when specific items are clicked
    // ==============================================
    private void updateMenu(Player player, SurgeryTool tool) {
        Inventory menu = player.getOpenInventory().getTopInventory();
        UUID playerId = player.getUniqueId();
        long operation = stateManager.getOperationId(playerId);
        boolean skillFail = isSkillFail(playerId);

        // Consume the previous sponge's protection after this move's roll.
        // A successful sponge below can then protect the following move.
        stateManager.setSpongeEffect(playerId, false);

        Component skillFailDetail = switch (tool) {
            case SPONGE -> handleSponge(player, menu, playerId, skillFail);
            case SCALPEL -> handleScalpel(player, menu, playerId, skillFail);
            case SUTURE -> handleSuture(player, menu, playerId, skillFail);
            case TINCTURE -> handleTincture(player, menu, playerId, skillFail);
            case CARBOLIC_ACID -> handleCarbolicAcid(player, menu, playerId, skillFail);
            case DRESSING -> handleDressing(player, menu, playerId, skillFail);
            case STETHOSCOPE -> handleStethoscope(player, menu, playerId, skillFail);
            case THERMOMETER -> handleThermometer(player, menu, playerId, skillFail);
            case CHLOROFORM -> handleChloroform(player, menu, playerId, skillFail);
            case SMELLING_SALTS -> handleSmellingSalts(menu, playerId, skillFail);
            case SILVER_WIRE -> handleSilverWire(player, menu, playerId, skillFail);
            case SPLINT -> handleSplint(player, menu, playerId, skillFail);
            case ARTERY_FORCEPS -> handleArteryForceps(player, menu, playerId, skillFail);
            case TRANSFUSION -> handleTransfusion(menu, playerId, skillFail);
        };

        // Failing to use chloroform correctly can end the surgery outright
        if (stateManager.getOperationId(playerId) != operation) {
            return;
        }

        hintFever(player, playerId);
        if (stateManager.isBleeding(playerId)) {
            uiUpdater.sendNumberedMessage(player, MessageType.INFO, "bleeding-warning");
        }
        // Bleeding has no block of its own; the incisions block shows it
        uiUpdater.updateIncisionBlock(menu, playerId, stateManager.getIncisions(playerId));

        // ==============================================
        // Update skill fail block
        // ==============================================
        boolean failed = skillFailDetail != null;
        stateManager.setSkillFail(playerId, failed ? PLAIN.serialize(skillFailDetail) : "");
        uiUpdater.updateSkillFailBlock(menu, failed ? skillFailDetail : Component.empty(), failed);

        // Play "broken item" sound if skill fail occurred
        if (failed) {
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.0f, 1.0f);
        }

        // Check if surgery is complete after this move (if the ailment was already treated)
        if (stateManager.isCured(playerId)) {
            if (completionHandler.isSurgerySuccessful(playerId)) {
                completionHandler.handleSuccess(player);
            } else if (tool != SurgeryTool.DRESSING && !failed) {
                List<String> remaining = completionHandler.remainingSteps(playerId);
                if (!remaining.isEmpty()) {
                    uiUpdater.sendNumberedMessage(player, MessageType.WARNING, "remaining-steps",
                            "steps", String.join(", ", remaining));
                }
            }
        }
    }

    // ==============================================
    // Says once how to bring a fever down, since the tincture stays off the
    // tray until the thermometer has been used
    // ==============================================
    private void hintFever(Player player, UUID playerId) {
        if (stateManager.isFeverHinted(playerId) || !completionHandler.hasFever(playerId)) {
            return;
        }
        stateManager.setFeverHinted(playerId, true);
        uiUpdater.sendNumberedMessage(player, MessageType.WARNING,
                stateManager.isTemperatureTaken(playerId) ? "fever-give-tincture" : "fever-take-temperature");
    }

    // ==============================================
    // Clinical thermometer: reveals the fever tincture
    // ==============================================
    private Component handleThermometer(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.THERMOMETER);
        }
        menu.setItem(SurgeryTool.THERMOMETER.getSlot(), null);
        ItemStack tincture = api.getCreator().getItemFromPath(itemsConfig.getItemPath(SurgeryTool.TINCTURE));
        if (tincture != null) {
            menu.setItem(SurgeryTool.TINCTURE.getSlot(), tincture);
            stateManager.setTemperatureTaken(playerId, true);
            stateManager.setFeverHinted(playerId, true);
            uiUpdater.sendNumberedMessage(player, MessageType.SUCCESS, "tincture-available");
        }
        return null;
    }

    // ==============================================
    // Stethoscope: examines the patient, revealing the procedure and its bones
    // ==============================================
    private Component handleStethoscope(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.STETHOSCOPE);
        }
        menu.setItem(SurgeryTool.STETHOSCOPE.getSlot(), null);
        stateManager.setExamined(playerId, true);
        Procedure procedure = stateManager.getProcedure(playerId);

        // Sepsis: the patient is already feverish and the fever keeps climbing
        if (procedure.has(Complication.SEPSIS)) {
            double feverMin = plugin.getConfig().getDouble("complications.sepsis.fever-min", 100.0);
            double feverMax = plugin.getConfig().getDouble("complications.sepsis.fever-max", 104.0);
            double fever = Math.max(stateManager.getTemperature(playerId),
                feverMin + ThreadLocalRandom.current().nextDouble() * (feverMax - feverMin));
            stateManager.setHasRisingTemp(playerId, true);
            stateManager.setTemperature(playerId, fever);
            uiUpdater.updateTemperatureBlock(menu, playerId, fever);
            uiUpdater.sendNumberedMessage(player, MessageType.INFO, "sepsis-found");
            // An earlier fever hint may be long gone by now, so say it again
            stateManager.setFeverHinted(playerId, false);
        }

        stateManager.setBrokenBones(playerId, procedure.brokenBones());
        stateManager.setShatteredBones(playerId, procedure.shatteredBones());
        uiUpdater.updateDiagnosisBlock(menu, playerId);
        uiUpdater.sendNumberedMessage(player, MessageType.SUCCESS, "examined",
                "procedure", procedure.name(),
                "incisions", procedure.requiredIncisions());

        // Incisions made before the examination still count
        int incisions = stateManager.getIncisions(playerId);
        mechanicsManager.handleBoneReveal(player, menu, playerId, incisions);
        mechanicsManager.checkForDressing(player, menu, playerId, incisions);
        return null;
    }

    // ==============================================
    // Scalpel: creates incisions and affects pulse
    // ==============================================
    private Component handleScalpel(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            // On skill fail: lower pulse instead of creating incision
            worsenPulse(player, menu, playerId);
            return getRandomSkillFail(SurgeryTool.SCALPEL);
        }
        // Once the patient has been sedated or cut, walking away counts as a failed surgery
        stateManager.setOperated(playerId, true);
        int incisions = stateManager.getIncisions(playerId) + 1;
        stateManager.setIncisions(playerId, incisions);
        uiUpdater.updateIncisionBlock(menu, playerId, incisions);

        // Cutting makes a clean operation site unclean
        if (stateManager.getOperationSite(playerId).equals("Clean")) {
            stateManager.setOperationSite(playerId, "Unclean");
            uiUpdater.updateOperationSiteBlock(menu, playerId, "Unclean");
        }

        // Reveal bones at the procedure's incision count
        mechanicsManager.handleBoneReveal(player, menu, playerId, incisions);

        // Always refresh dynamic tools; the forceps depend on incision count and
        // bleeding, which can both be true before the examination
        mechanicsManager.updateDynamicTools(player, menu, playerId);

        // Chance for pulse to decrease when making incision
        if (ThreadLocalRandom.current().nextDouble() < plugin.getConfig().getDouble("pulse.scalpel-decrease-chance", 0.50)) {
            worsenPulse(player, menu, playerId);
        }

        mechanicsManager.checkForDressing(player, menu, playerId, incisions);
        return null;
    }

    private void worsenPulse(Player player, Inventory menu, UUID playerId) {
        String newPulse = SurgeryConstants.worsenPulse(stateManager.getPulse(playerId));
        stateManager.setPulse(playerId, newPulse);
        uiUpdater.updatePulseBlock(menu, playerId, newPulse);
        uiUpdater.sendNumberedMessage(player, MessageType.INFO, "pulse-weakening");
    }

    // ==============================================
    // Catgut suture: closes incisions and can stop bleeding
    // ==============================================
    private Component handleSuture(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.SUTURE);
        }
        int incisions = Math.max(0, stateManager.getIncisions(playerId) - 1);
        stateManager.setIncisions(playerId, incisions);
        uiUpdater.updateIncisionBlock(menu, playerId, incisions);
        if (incisions == 0) {
            stateManager.setBleeding(playerId, false);
        }
        mechanicsManager.updateDynamicTools(player, menu, playerId);
        return null;
    }

    // ==============================================
    // Willow-bark tincture: brings the fever down
    // ==============================================
    private Component handleTincture(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        double change = plugin.getConfig().getDouble("temperature.tincture-change", 5.4);
        if (skillFail) {
            double temp = stateManager.getTemperature(playerId) + change;
            temp = Math.min(temp, plugin.getConfig().getDouble("temperature.instant-death-threshold", 110.0));
            stateManager.setTemperature(playerId, temp);
            uiUpdater.updateTemperatureBlock(menu, playerId, temp);
            return getRandomSkillFail(SurgeryTool.TINCTURE);
        }
        double temp = stateManager.getTemperature(playerId) - change;
        temp = Math.max(temp, plugin.getConfig().getDouble("temperature.normal", 98.6));
        stateManager.setTemperature(playerId, temp);
        if (temp <= plugin.getConfig().getDouble("temperature.red-temp-threshold", 106.0)) {
            stateManager.setRedTempCounter(playerId, 0);
        }
        uiUpdater.updateTemperatureBlock(menu, playerId, temp);
        uiUpdater.sendNumberedMessage(player, MessageType.SUCCESS, "temperature-reduced");
        return null;
    }

    // ==============================================
    // Transfusion syringe: improves pulse
    // ==============================================
    private Component handleTransfusion(Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            stateManager.setOperationSite(playerId, "Unsanitary");
            uiUpdater.updateOperationSiteBlock(menu, playerId, "Unsanitary");
            return getRandomSkillFail(SurgeryTool.TRANSFUSION);
        }
        String newPulse = SurgeryConstants.improvePulse(stateManager.getPulse(playerId));
        stateManager.setPulse(playerId, newPulse);
        stateManager.setExtremelyWeakCounter(playerId, 0);
        uiUpdater.updatePulseBlock(menu, playerId, newPulse);
        return null;
    }

    // ==============================================
    // Carbolic acid: cleans the operation site and protects against fever
    // ==============================================
    private Component handleCarbolicAcid(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.CARBOLIC_ACID);
        }
        stateManager.setOperationSite(playerId, "Clean");
        uiUpdater.updateOperationSiteBlock(menu, playerId, "Clean");
        stateManager.setAntisepticProtection(playerId, true);
        uiUpdater.sendNumberedMessage(player, MessageType.SUCCESS, "operation-clean");
        return null;
    }

    // ==============================================
    // Sponge: removes bleeding and reduces the next move's skill fail chance
    // ==============================================
    private Component handleSponge(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.SPONGE);
        }
        stateManager.setBleeding(playerId, false);
        stateManager.setSpongeEffect(playerId, true);
        stateManager.setMovesSinceLastSponge(playerId, 0);
        mechanicsManager.updateDynamicTools(player, menu, playerId);
        uiUpdater.sendNumberedMessage(player, MessageType.SUCCESS, "vision-cleared");
        return null;
    }

    // ==============================================
    // Chloroform: puts the patient under
    // ==============================================
    private Component handleChloroform(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.CHLOROFORM);
        }
        Integer unconsciousTimer = stateManager.getUnconsciousTimer(playerId);
        String currentStatus = stateManager.getStatus(playerId);

        int reuseCooldown = plugin.getConfig().getInt("death-timers.anesthetic-reuse-cooldown", 4);
        if ((currentStatus.equals("Unconscious") || currentStatus.equals("Coming to")) &&
            unconsciousTimer != null && unconsciousTimer < reuseCooldown) {
            completionHandler.failSurgery(player, "failure-anesthetic-misuse");
            return null;
        }

        stateManager.setStatus(playerId, "Unconscious");
        uiUpdater.updateStatusBlock(menu, playerId, "Unconscious");
        stateManager.setUnconsciousTimer(playerId, 0);
        stateManager.setOperated(playerId, true);
        return null;
    }

    // ==============================================
    // Smelling salts: revive a collapsed patient
    // ==============================================
    private Component handleSmellingSalts(Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.SMELLING_SALTS);
        }
        if (stateManager.getStatus(playerId).equals("Collapsed")) {
            stateManager.setStatus(playerId, "Unconscious");
            uiUpdater.updateStatusBlock(menu, playerId, "Unconscious");
            stateManager.removeCollapseCountdown(playerId);
            menu.setItem(SurgeryTool.SMELLING_SALTS.getSlot(), null);
        }
        return null;
    }

    // ==============================================
    // Splint: sets broken bones
    // ==============================================
    private Component handleSplint(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            stateManager.setBleeding(playerId, true);
            mechanicsManager.updateDynamicTools(player, menu, playerId);
            return getRandomSkillFail(SurgeryTool.SPLINT);
        }
        int actualBroken = stateManager.getBrokenBones(playerId);
        if (actualBroken > 0) {
            stateManager.setBrokenBones(playerId, actualBroken - 1);
            int revealedBroken = stateManager.getRevealedBrokenBones(playerId);
            if (revealedBroken > 0) {
                stateManager.setRevealedBrokenBones(playerId, revealedBroken - 1);
            }
            uiUpdater.updateDiagnosisBlock(menu, playerId);
            mechanicsManager.updateDynamicTools(player, menu, playerId);
            int incisions = stateManager.getIncisions(playerId);
            mechanicsManager.checkForDressing(player, menu, playerId, incisions);

            // Stitching up before the bones are set keeps the dressing off the tray
            int missing = stateManager.getProcedure(playerId).requiredIncisions() - incisions;
            if (missing > 0 && stateManager.getBrokenBones(playerId) == 0
                    && stateManager.getShatteredBones(playerId) == 0) {
                uiUpdater.sendNumberedMessage(player, MessageType.WARNING, "dressing-needs-incisions",
                        "incisions", missing);
            }
        }
        return null;
    }

    // ==============================================
    // Silver wire: binds shattered bones into broken bones that can be splinted
    // ==============================================
    private Component handleSilverWire(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            stateManager.setBleeding(playerId, true);
            mechanicsManager.updateDynamicTools(player, menu, playerId);
            return getRandomSkillFail(SurgeryTool.SILVER_WIRE);
        }
        int shatteredBones = stateManager.getShatteredBones(playerId);
        if (shatteredBones > 0) {
            stateManager.setBrokenBones(playerId, stateManager.getBrokenBones(playerId) + 1);
            stateManager.setShatteredBones(playerId, shatteredBones - 1);

            int revealedShattered = stateManager.getRevealedShatteredBones(playerId);
            if (revealedShattered > 0) {
                stateManager.setRevealedShatteredBones(playerId, revealedShattered - 1);
            }
            stateManager.setRevealedBrokenBones(playerId, stateManager.getRevealedBrokenBones(playerId) + 1);

            uiUpdater.updateDiagnosisBlock(menu, playerId);
            mechanicsManager.updateDynamicTools(player, menu, playerId);
        }
        return null;
    }

    // ==============================================
    // Artery forceps: stop bleeding from an open wound
    // ==============================================
    private Component handleArteryForceps(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.ARTERY_FORCEPS);
        }
        if (stateManager.getIncisions(playerId) > 0 && stateManager.isBleeding(playerId)) {
            stateManager.setBleeding(playerId, false);
            // Clamping holds a haemorrhage back as long as a sponge would
            stateManager.setMovesSinceLastSponge(playerId, 0);
            mechanicsManager.updateDynamicTools(player, menu, playerId);
        }
        return null;
    }

    // ==============================================
    // Linen dressing: treats the ailment once the procedure is done
    // ==============================================
    private Component handleDressing(Player player, Inventory menu, UUID playerId, boolean skillFail) {
        if (skillFail) {
            return getRandomSkillFail(SurgeryTool.DRESSING);
        }
        stateManager.setCured(playerId, true);
        menu.setItem(SurgeryTool.DRESSING.getSlot(), null);
        uiUpdater.updateDiagnosisBlock(menu, playerId);

        // Don't show incomplete message if surgery is already successful
        if (!completionHandler.isSurgerySuccessful(playerId)) {
            uiUpdater.sendNumberedMessage(player, MessageType.WARNING, "condition-treated-incomplete");
            uiUpdater.sendNumberedMessage(player, MessageType.WARNING, "remaining-steps",
                    "steps", String.join(", ", completionHandler.remainingSteps(playerId)));
        }
        return null;
    }

    // ==============================================
    // Gets a random skill fail message for a tool (never empty so failure state is preserved)
    // ==============================================
    private Component getRandomSkillFail(SurgeryTool tool) {
        List<Component> messages = Texts.itemLines("skill-fail-" + tool.getConfigKey());
        if (!messages.isEmpty()) {
            return messages.get(ThreadLocalRandom.current().nextInt(messages.size()));
        }
        Message fallback = Texts.get(MessageType.INFO, "skill-fail-default");
        if (!fallback.isEmpty() && !fallback.plain().isBlank()) {
            return fallback.item();
        }
        return Component.text(Texts.bundledPlain("skill-fail-default"));
    }

    // ==============================================
    // Checks if skill fail should occur based on bleeding and sponge effect
    // ==============================================
    private boolean isSkillFail(UUID playerId) {
        double baseChance = plugin.getConfig().getDouble("skill-fail.base-chance", 0.25);

        if (stateManager.isBleeding(playerId)) {
            baseChance = plugin.getConfig().getDouble("skill-fail.bleeding-chance", 0.40);
        }

        if (stateManager.hasSpongeEffect(playerId)) {
            baseChance = plugin.getConfig().getDouble("skill-fail.with-sponge-chance", 0.10);
        }

        return ThreadLocalRandom.current().nextDouble() < baseChance;
    }

    // ==============================================
    // Removes one of the tool from the player's inventory
    // Matches by item path rather than exact meta, so tools crafted before a
    // rename or lore change still count
    // ==============================================
    private boolean removeItemFromPlayer(Player player, SurgeryTool tool) {
        String path = itemsConfig.getItemPath(tool);
        for (int i = 0; i < player.getInventory().getSize(); i++) {
            ItemStack item = player.getInventory().getItem(i);
            if (item != null && api.getChecker().checkItemWithPath(item, path)) {
                if (item.getAmount() > 1) {
                    item.setAmount(item.getAmount() - 1);
                } else {
                    player.getInventory().setItem(i, null);
                }
                return true;
            }
        }
        return false;
    }
}
