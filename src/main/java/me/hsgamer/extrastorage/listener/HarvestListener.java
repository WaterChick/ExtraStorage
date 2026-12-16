package me.hsgamer.extrastorage.listener;

import io.github.projectunified.minelib.spigot.plugin.base.Loadable;
import me.hsgamer.extrastorage.Debug;
import me.hsgamer.extrastorage.ExtraStorage;
import me.hsgamer.extrastorage.api.storage.Storage;
import me.hsgamer.extrastorage.config.SettingConfig;
import me.hsgamer.extrastorage.hook.nexo.NexoHook;
import me.hsgamer.extrastorage.manager.CacheManager;
import me.hsgamer.extrastorage.manager.HookManager;
import me.hsgamer.extrastorage.manager.UserManager;
import me.hsgamer.extrastorage.util.ItemUtil;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Stores the crops harvested by Nexo's harvesting mechanic.
 * <p>
 * Nexo harvests inside {@link PlayerInteractEvent}. For each crop, it calls {@link BlockBreakEvent} and then gives the
 * drops to the inventory, unless {@link BlockBreakEvent#isDropItems()} is false. So the drops are stored in the break
 * event and Nexo is told not to give them, which means they never go through the inventory.
 * <p>
 * Nexo calls the break event since 1.31.0, older versions are not supported.
 */
public class HarvestListener implements Loadable, Listener {
    private final ExtraStorage instance;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    public HarvestListener(ExtraStorage instance) {
        this.instance = instance;
    }

    /**
     * Get the same drops as Nexo would give
     */
    private static List<ItemStack> getDrops(Block block, Player player, Session session) {
        if (session.withFortune) return new ArrayList<>(block.getDrops(session.tool, player));
        switch (block.getType()) {
            case WHEAT:
                return new ArrayList<>(Arrays.asList(new ItemStack(Material.WHEAT), new ItemStack(Material.WHEAT_SEEDS)));
            case BEETROOTS:
                return new ArrayList<>(Arrays.asList(new ItemStack(Material.BEETROOT), new ItemStack(Material.BEETROOT_SEEDS)));
            default:
                return new ArrayList<>(block.getDrops());
        }
    }

    private static void give(Player player, ItemStack item, Location location) {
        player.getInventory().addItem(item).values().forEach(left -> player.getWorld().dropItemNaturally(location, left));
    }

    @Override
    public void enable() {
        if (!instance.get(HookManager.class).getNexoHook().isAvailable()) return;
        Bukkit.getPluginManager().registerEvents(this, instance);
    }

    @Override
    public void disable() {
        HandlerList.unregisterAll(this);
        sessions.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractStart(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        if (!instance.get(SettingConfig.class).autoStoreItem()) return;

        Player player = event.getPlayer();
        GameMode gameMode = player.getGameMode();
        if (gameMode == GameMode.CREATIVE || gameMode == GameMode.SPECTATOR) return;
        if (instance.get(CacheManager.class).isBlacklistedWorld(player.getWorld())) return;

        ItemStack tool = player.getInventory().getItemInMainHand();
        NexoHook nexoHook = instance.get(HookManager.class).getNexoHook();
        if (ItemUtil.isAir(tool) || !nexoHook.isHarvestingItem(tool)) return;

        // a protection check may call another interaction inside this one, so the first one is kept
        sessions.putIfAbsent(player.getUniqueId(), new Session(event, tool, nexoHook.isHarvestingWithFortune(tool)));
    }

    // MONITOR, because the event must not be cancelled anymore after the drops are stored
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        Session session = sessions.get(player.getUniqueId());
        if (session == null || !event.isDropItems()) return;

        Block block = event.getBlock();
        if (!(block.getBlockData() instanceof Ageable)) return;

        CacheManager cacheManager = instance.get(CacheManager.class);
        boolean limitWhitelist = instance.get(SettingConfig.class).limitWhitelist();
        Storage storage = instance.get(UserManager.class).getUser(player).getStorage();

        List<ItemStack> drops = getDrops(block, player, session);
        int stored = storage.consumeStack(drops,
                stack -> {
                    String key = ItemUtil.toMaterialKey(stack);
                    return !cacheManager.getBlacklist().contains(key)
                            && (!limitWhitelist || cacheManager.getWhitelist().contains(key))
                            && storage.canStore(stack)
                            && ItemUtil.canStore(player, stack);
                },
                null,
                (item, amount) -> session.stored.merge(item.getKey(), amount, Integer::sum),
                -1);
        // nothing is taken, so Nexo can give the drops by itself
        if (stored <= 0) return;

        event.setDropItems(false);
        // only what is not stored is left in the list
        Location location = block.getLocation().add(0.5, 0.5, 0.5);
        for (ItemStack left : drops) {
            if (!ItemUtil.isAir(left)) give(player, left, location);
        }
    }

    // not ignoring cancelled events, the session must always be closed
    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteractEnd(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        Session session = sessions.get(player.getUniqueId());
        if (session == null || session.event != event) return;
        sessions.remove(player.getUniqueId());
        if (session.stored.isEmpty()) return;

        Debug.log("[HARVEST] " + player.getName() + " stored " + session.stored);

        // notify once with the total, not for every crop
        Storage storage = instance.get(UserManager.class).getUser(player).getStorage();
        BiConsumer<me.hsgamer.extrastorage.api.item.Item, Integer> notifier = ListenerUtil.getStoredNotifier(player);
        session.stored.forEach((key, amount) -> storage.getItem(key).ifPresent(item -> notifier.accept(item, amount)));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }

    private static final class Session {
        private final PlayerInteractEvent event;
        private final ItemStack tool;
        private final boolean withFortune;
        private final Map<String, Integer> stored = new LinkedHashMap<>();

        private Session(PlayerInteractEvent event, ItemStack tool, boolean withFortune) {
            this.event = event;
            this.tool = tool;
            this.withFortune = withFortune;
        }
    }
}
