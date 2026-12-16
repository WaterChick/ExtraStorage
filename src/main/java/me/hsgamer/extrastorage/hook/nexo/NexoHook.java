package me.hsgamer.extrastorage.hook.nexo;

import com.nexomc.nexo.mechanics.farming.harvesting.HarvestingMechanic;
import com.nexomc.nexo.mechanics.farming.harvesting.HarvestingMechanicFactory;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;

import java.util.logging.Level;

public final class NexoHook {
    private boolean available = false;

    public void init() {
        available = Bukkit.getPluginManager().isPluginEnabled("Nexo");
    }

    public boolean isAvailable() {
        return available;
    }

    private HarvestingMechanic getHarvestingMechanic(ItemStack item) {
        if (!available) return null;
        try {
            // not cached, Nexo creates a new factory on reload
            HarvestingMechanicFactory factory = HarvestingMechanicFactory.Companion.instance();
            return factory != null ? factory.getMechanic(item) : null;
        } catch (LinkageError e) {
            available = false;
            Bukkit.getLogger().log(Level.WARNING, "[ExtraStorage] This Nexo version is not supported, harvested crops will not be stored", e);
            return null;
        }
    }

    /**
     * Check if the item has Nexo's harvesting mechanic
     */
    public boolean isHarvestingItem(ItemStack item) {
        return getHarvestingMechanic(item) != null;
    }

    /**
     * Check if the harvesting mechanic of the item uses its Fortune for the drops
     */
    public boolean isHarvestingWithFortune(ItemStack item) {
        HarvestingMechanic mechanic = getHarvestingMechanic(item);
        return mechanic != null && mechanic.getScaleWithFortune();
    }
}
