package me.hsgamer.extrastorage.listener;

import io.github.projectunified.minelib.spigot.plugin.base.Loadable;
import me.hsgamer.extrastorage.Debug;
import me.hsgamer.extrastorage.ExtraStorage;
import me.hsgamer.extrastorage.api.storage.Storage;
import me.hsgamer.extrastorage.config.SettingConfig;
import me.hsgamer.extrastorage.manager.CacheManager;
import me.hsgamer.extrastorage.manager.UserManager;
import me.hsgamer.extrastorage.util.CompatItemUtil;
import me.hsgamer.extrastorage.util.ItemUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stores the crops that are put directly into the inventory by a right-click harvest (e.g. Nexo's harvesting mechanic).
 * <p>
 * The harvest runs inside {@link PlayerInteractEvent} and calls {@link BlockBreakEvent} for each crop before giving
 * the drops, so the inventory is compared between the first break and the end of the interaction.
 * Nexo calls the break event since 1.31.0, older versions are not supported.
 */
public class HarvestListener implements Loadable, Listener {
    // names, because some of them do not exist on older versions
    private static final Set<String> CROP_DROPS = new HashSet<>(Arrays.asList(
            "WHEAT", "WHEAT_SEEDS", "CARROT", "POTATO", "POISONOUS_POTATO", "BEETROOT", "BEETROOT_SEEDS",
            "NETHER_WART", "COCOA_BEANS", "SWEET_BERRIES"
    ));

    private final ExtraStorage instance;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public HarvestListener(ExtraStorage instance) {
        this.instance = instance;
    }

    private static Map<Material, Integer> countCrops(Player player) {
        Map<Material, Integer> count = new EnumMap<>(Material.class);
        for (ItemStack stack : CompatItemUtil.getStorageContents(player.getInventory())) {
            if (ItemUtil.isAir(stack) || stack.hasItemMeta() || !CROP_DROPS.contains(stack.getType().name())) continue;
            count.merge(stack.getType(), stack.getAmount(), Integer::sum);
        }
        return count;
    }

    @Override
    public void enable() {
        Bukkit.getPluginManager().registerEvents(this, instance);
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        sessions.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractStart(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        SettingConfig setting = instance.get(SettingConfig.class);
        // the harvested items are only given when they fit into the inventory
        if (!setting.autoStoreItem() || setting.onlyStoreWhenInvFull()) return;

        Player player = event.getPlayer();
        GameMode gameMode = player.getGameMode();
        if (gameMode == GameMode.CREATIVE || gameMode == GameMode.SPECTATOR) return;
        if (instance.get(CacheManager.class).isBlacklistedWorld(player.getWorld())) return;

        // a protection check may call another interaction inside this one, so the first one is kept
        sessions.putIfAbsent(player.getUniqueId(), new Session(event));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Session session = sessions.get(player.getUniqueId());
        if (session != null && session.before == null) session.before = countCrops(player);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }

    // not ignoring cancelled events, the state must always be cleaned up
    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteractEnd(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Session session = sessions.get(player.getUniqueId());
        if (session == null || session.event != event) return;
        sessions.remove(player.getUniqueId());
        if (session.before == null) return;

        CacheManager cacheManager = instance.get(CacheManager.class);
        boolean limitWhitelist = instance.get(SettingConfig.class).limitWhitelist();
        Storage storage = instance.get(UserManager.class).getUser(player).getStorage();

        countCrops(player).forEach((material, amount) -> {
            int gained = amount - session.before.getOrDefault(material, 0);
            if (gained <= 0) return;

            ItemStack item = new ItemStack(material, gained);
            String key = ItemUtil.toMaterialKey(item);
            boolean allowed = !cacheManager.getBlacklist().contains(key)
                    && (!limitWhitelist || cacheManager.getWhitelist().contains(key));
            boolean canStore = storage.canStore(key);
            Debug.log("[HARVEST] " + player.getName() + " harvested " + gained + "x " + key
                    + ", allowed: " + allowed + ", in filter: " + canStore);
            if (!allowed || !canStore) return;

            // what does not fit into the storage simply stays in the inventory
            int stored = storage.consumeStack(key, gained, residual -> {
            }, () -> {
            }, ListenerUtil.getStoredNotifier(player));
            if (stored > 0) player.getInventory().removeItem(new ItemStack(material, stored));
        });
    }

    private static final class Session {
        private final PlayerInteractEvent event;
        // null until the first crop is broken
        private Map<Material, Integer> before;

        private Session(PlayerInteractEvent event) {
            this.event = event;
        }
    }
}
