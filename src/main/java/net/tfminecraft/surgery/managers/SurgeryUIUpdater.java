package net.tfminecraft.surgery.managers;

import net.kyori.adventure.text.Component;
import net.tfminecraft.surgery.procedures.Procedure;
import net.tfminecraft.surgery.util.Texts;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

// ==============================================
// Handles all UI updates for the surgery menu
// ==============================================
public class SurgeryUIUpdater {

    private final SurgeryStateManager stateManager;

    public SurgeryUIUpdater(JavaPlugin plugin, SurgeryStateManager stateManager) {
        this.stateManager = stateManager;
    }

    // ==============================================
    // Creates an info block with material, name, and single lore line
    // ==============================================
    public ItemStack createInfoBlock(Material material, Component name, Component description) {
        return createInfoBlock(material, name, List.of(description));
    }

    // ==============================================
    // Creates an info block with material, name, and lore lines
    // ==============================================
    public ItemStack createInfoBlock(Material material, Component name, List<Component> lore) {
        ItemStack block = new ItemStack(material);
        ItemMeta meta = block.getItemMeta();
        if (meta != null) {
            meta.displayName(name);
            meta.lore(lore);
            block.setItemMeta(meta);
        }
        return block;
    }

    // ==============================================
    // Updates the incision block
    // ==============================================
    public void updateIncisionBlock(Inventory menu, UUID playerId, int incisions) {
        // A bleeding patient turns the block red, since bleeding blocks success too
        boolean bleeding = stateManager.isBleeding(playerId);
        Material incisionColor = bleeding ? Material.RED_CONCRETE : SurgeryConstants.getIncisionColor(incisions);
        List<Component> lore = new ArrayList<>();
        lore.add(Texts.item("menu.incisions.count", "count", incisions));
        if (bleeding) {
            Message warning = Texts.get(MessageType.INFO, "incisions-bleeding");
            if (!warning.isEmpty()) {
                lore.add(warning.item());
            }
        }
        menu.setItem(SurgeryConstants.SLOT_INCISIONS,
                createInfoBlock(incisionColor, Texts.item("menu.incisions.title"), lore));
    }

    // ==============================================
    // Updates the temperature block
    // ==============================================
    public void updateTemperatureBlock(Inventory menu, UUID playerId, double temp) {
        Material tempColor = SurgeryConstants.getTemperatureColor(temp);
        String tempDisplay = SurgeryConstants.formatTemperature(temp);
        ItemStack tempBlock = createInfoBlock(tempColor, Texts.item("menu.temperature.title"),
                Texts.item("menu.value-line", "value", tempDisplay));
        menu.setItem(SurgeryConstants.SLOT_TEMPERATURE, tempBlock);
    }

    // ==============================================
    // Updates the operation site block
    // ==============================================
    public void updateOperationSiteBlock(Inventory menu, UUID playerId, String status) {
        Material siteColor = SurgeryConstants.getOperationSiteColor(status);
        String label = switch (status) {
            case "Clean" -> Texts.plain("menu.site.clean");
            case "Not sanitized" -> Texts.plain("menu.site.not-sanitized");
            case "Unclean" -> Texts.plain("menu.site.unclean");
            case "Unsanitary" -> Texts.plain("menu.site.unsanitary");
            default -> status;
        };
        ItemStack siteBlock = createInfoBlock(siteColor, Texts.item("menu.operation-site.title"),
                Texts.item("menu.value-line", "value", label));
        menu.setItem(SurgeryConstants.SLOT_OPERATION_SITE, siteBlock);
    }

    // ==============================================
    // Updates the status block
    // ==============================================
    public void updateStatusBlock(Inventory menu, UUID playerId, String status) {
        Material statusColor = SurgeryConstants.getStatusColor(status);
        String label = switch (status) {
            case "Awake" -> Texts.plain("menu.status.awake");
            case "Unconscious" -> Texts.plain("menu.status.unconscious");
            case "Collapsed" -> Texts.plain("menu.status.collapsed");
            case "Coming to" -> Texts.plain("menu.status.coming-to");
            default -> status;
        };
        ItemStack statusBlock = createInfoBlock(statusColor, Texts.item("menu.status.title"),
                Texts.item("menu.value-line", "value", label));
        menu.setItem(SurgeryConstants.SLOT_STATUS, statusBlock);
    }

    // ==============================================
    // Updates the pulse block
    // ==============================================
    public void updatePulseBlock(Inventory menu, UUID playerId, String pulse) {
        Material pulseColor = SurgeryConstants.getPulseColor(pulse);
        String label = switch (pulse) {
            case "Strong" -> Texts.plain("menu.pulse.strong");
            case "Steady" -> Texts.plain("menu.pulse.steady");
            case "Weak" -> Texts.plain("menu.pulse.weak");
            case "Extremely Weak" -> Texts.plain("menu.pulse.extremely-weak");
            default -> pulse;
        };
        ItemStack pulseBlock = createInfoBlock(pulseColor, Texts.item("menu.pulse.title"),
                Texts.item("menu.value-line", "value", label));
        menu.setItem(SurgeryConstants.SLOT_PULSE, pulseBlock);
    }

    // ==============================================
    // Updates the skill fail block
    // ==============================================
    public void updateSkillFailBlock(Inventory menu, Component detail, boolean failed) {
        Material color = failed ? Material.RED_CONCRETE : Material.LIME_CONCRETE;
        Component lore = failed ? Texts.item("menu.skill-fail.entry", "message", detail)
                : Texts.item("menu.skill-fail.none");
        menu.setItem(SurgeryConstants.SLOT_SKILL_FAIL,
                createInfoBlock(color, Texts.item("menu.skill-fail.title"), lore));
    }

    // ==============================================
    // Updates the diagnosis block
    // Before the stethoscope examination only the patient's complaint is known
    // ==============================================
    public void updateDiagnosisBlock(Inventory menu, UUID playerId) {
        String ailment = stateManager.getAilmentName(playerId);
        List<Component> lore = new ArrayList<>();
        Material color;

        Procedure procedure = stateManager.getProcedure(playerId);
        if (!stateManager.isExamined(playerId) || procedure == null) {
            color = Material.RED_CONCRETE;
            lore.add(Texts.item("menu.diagnosis.complaint", "ailment", ailment));
            lore.add(Texts.item("menu.diagnosis.examine-hint"));
        } else {
            // Stays yellow after the dressing: success closes the menu, so green
            // here only ever meant "dressed" and read as "done"
            color = Material.YELLOW_CONCRETE;
            lore.add(Texts.item("menu.diagnosis.procedure", "procedure", procedure.name()));
            lore.add(Texts.item("menu.diagnosis.ailment", "ailment", ailment));
            lore.add(Texts.item("menu.diagnosis.incisions-needed", "count", procedure.requiredIncisions()));
            if (procedure.hasBones()) {
                lore.add(Texts.item("menu.diagnosis.broken-bones", "count", stateManager.getRevealedBrokenBones(playerId)));
                lore.add(Texts.item("menu.diagnosis.shattered-bones", "count", stateManager.getRevealedShatteredBones(playerId)));
            }
            if (stateManager.isCured(playerId)) {
                lore.add(Texts.item("menu.diagnosis.cured"));
                lore.add(Texts.item("menu.diagnosis.finish-hint"));
            }
        }

        menu.setItem(SurgeryConstants.SLOT_DIAGNOSIS,
                createInfoBlock(color, Texts.item("menu.diagnosis.title"), lore));
    }

    // ==============================================
    // Sends a numbered message to the player (never sends an orphan prefix)
    // ==============================================
    public void sendNumberedMessage(Player player, Message message) {
        if (message.isEmpty() || message.plain().isBlank()) {
            return;
        }
        int moveNumber = stateManager.getMoveCount(player.getUniqueId()) + 1;
        Texts.send(player, MessageType.INFO, "move-format",
                "move", moveNumber,
                "message", message.component());
    }

    // ==============================================
    // Sends a numbered message by key and placeholders
    // ==============================================
    public void sendNumberedMessage(Player player, MessageType type, String key, Object... values) {
        sendNumberedMessage(player, Texts.get(type, key, values));
    }
}
