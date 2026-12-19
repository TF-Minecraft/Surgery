package net.tfminecraft.surgery.managers;

import net.kyori.adventure.text.Component;
import net.tfminecraft.tlibs.objects.api.ItemAPI;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

// ==============================================
// Builds and initializes the surgery menu
// ==============================================
public class SurgeryMenuBuilder {

    private final JavaPlugin plugin;
    private final ItemAPI api;
    private final SurgeryStateManager stateManager;
    private final SurgeryUIUpdater uiUpdater;
    private final SurgeryItemsConfig itemsConfig;

    public SurgeryMenuBuilder(JavaPlugin plugin, ItemAPI api, SurgeryStateManager stateManager, SurgeryUIUpdater uiUpdater, SurgeryItemsConfig itemsConfig) {
        this.plugin = plugin;
        this.api = api;
        this.stateManager = stateManager;
        this.uiUpdater = uiUpdater;
        this.itemsConfig = itemsConfig;
    }

    // ==============================================
    // Builds and opens the surgery menu for a player
    // ==============================================
    public void buildAndOpenMenu(Player player) {
        Inventory menu = new SurgeryMenuHolder(player.getUniqueId(), stateManager.getOperationId(player.getUniqueId())).getInventory();

        // Tools on the table from the start; the tincture appears after the
        // thermometer, and the dressing, smelling salts, silver wire, splint,
        // and artery forceps appear when needed
        SurgeryTool[] startingTools = {
            SurgeryTool.SPONGE, SurgeryTool.SCALPEL, SurgeryTool.SUTURE, SurgeryTool.CARBOLIC_ACID,
            SurgeryTool.STETHOSCOPE, SurgeryTool.THERMOMETER, SurgeryTool.CHLOROFORM, SurgeryTool.TRANSFUSION
        };
        for (SurgeryTool tool : startingTools) {
            String itemPath = itemsConfig.getItemPath(tool);
            ItemStack item = itemPath == null ? null : api.getCreator().getItemFromPath(itemPath);
            if (item != null) {
                menu.setItem(tool.getSlot(), item);
            } else {
                plugin.getLogger().warning("[Surgery] Could not load item: " + itemPath);
            }
        }

        initializePlayerState(player, menu);
        player.openInventory(menu);
    }

    // ==============================================
    // Initializes player state when opening menu
    // ==============================================
    private void initializePlayerState(Player player, Inventory menu) {
        UUID playerId = player.getUniqueId();

        stateManager.setBleeding(playerId, false);
        stateManager.setCured(playerId, false);
        stateManager.setAntisepticProtection(playerId, false);
        stateManager.setSpongeEffect(playerId, false);
        stateManager.setMoveCount(playerId, 0);
        stateManager.setMovesSinceLastSponge(playerId, 0);
        stateManager.setUnconsciousTimer(playerId, 0);
        stateManager.setBrokenBones(playerId, 0);
        stateManager.setShatteredBones(playerId, 0);
        stateManager.setRevealedBrokenBones(playerId, 0);
        stateManager.setRevealedShatteredBones(playerId, 0);

        uiUpdater.updateDiagnosisBlock(menu, playerId);

        String pulseStatus = "Strong";
        stateManager.setPulse(playerId, pulseStatus);
        uiUpdater.updatePulseBlock(menu, playerId, pulseStatus);

        String patientStatus = "Awake";
        stateManager.setStatus(playerId, patientStatus);
        uiUpdater.updateStatusBlock(menu, playerId, patientStatus);

        boolean hasRisingTemp = ThreadLocalRandom.current().nextBoolean();
        stateManager.setHasRisingTemp(playerId, hasRisingTemp);
        double temperature;
        if (hasRisingTemp) {
            double minTemp = plugin.getConfig().getDouble("temperature.rising-temp-min", 98.6);
            double maxTemp = plugin.getConfig().getDouble("temperature.rising-temp-max", 104.0);
            temperature = minTemp + (ThreadLocalRandom.current().nextDouble() * (maxTemp - minTemp));
        } else {
            temperature = plugin.getConfig().getDouble("temperature.normal", 98.6);
        }
        stateManager.setTemperature(playerId, temperature);
        uiUpdater.updateTemperatureBlock(menu, playerId, temperature);

        String opSiteStatus = "Not sanitized";
        stateManager.setOperationSite(playerId, opSiteStatus);
        uiUpdater.updateOperationSiteBlock(menu, playerId, opSiteStatus);

        stateManager.setIncisions(playerId, 0);
        uiUpdater.updateIncisionBlock(menu, playerId, 0);

        stateManager.setSkillFail(playerId, "");
        uiUpdater.updateSkillFailBlock(menu, Component.empty(), false);
    }
}
