package me.hsgamer.extrastorage.data.sale;

import io.github.projectunified.minelib.scheduler.Task;
import io.github.projectunified.minelib.spigot.plugin.base.Loadable;
import io.github.projectunified.minelib.spigot.scheduler.global.GlobalScheduler;
import me.hsgamer.extrastorage.ExtraStorage;
import me.hsgamer.extrastorage.api.component.Reloadable;
import me.hsgamer.extrastorage.config.SettingConfig;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PendingSalesManager implements Loadable, Reloadable {

    private final ExtraStorage plugin;
    private final Map<String, PendingSale> pendingSales = new ConcurrentHashMap<>();
    private volatile long timeoutMs;
    private Task cleanupTask;

    public PendingSalesManager(ExtraStorage plugin) {
        this.plugin = plugin;
    }

    private static String makeKey(UUID playerUUID, String itemKey) {
        return playerUUID.toString() + ":" + itemKey;
    }

    @Override
    public void enable() {
        reload();
    }

    @Override
    public void reload() {
        stopCleanup();
        SettingConfig.SellConfig config = plugin.get(SettingConfig.class).sell();
        this.timeoutMs = config.confirmTimeout() * 1000L;
        long intervalTicks = Math.max(1L, config.cleanupInterval()) * 20L;
        this.cleanupTask = GlobalScheduler.get(plugin).runTimer((Runnable) this::cleanupExpired, intervalTicks, intervalTicks);
    }

    @Override
    public void disable() {
        stopCleanup();
        pendingSales.clear();
    }

    private void stopCleanup() {
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
    }

    public boolean isPending(UUID playerUUID, String itemKey) {
        String key = makeKey(playerUUID, itemKey);
        PendingSale sale = pendingSales.get(key);
        if (sale == null) {
            return false;
        }
        if (sale.isExpired(timeoutMs)) {
            pendingSales.remove(key);
            return false;
        }
        return true;
    }

    public void addPending(UUID playerUUID, String itemKey, int amount, double pricePerUnit) {
        String key = makeKey(playerUUID, itemKey);
        pendingSales.put(key, new PendingSale(playerUUID, itemKey, amount, pricePerUnit));
    }

    public PendingSale confirmAndRemove(UUID playerUUID, String itemKey) {
        String key = makeKey(playerUUID, itemKey);
        PendingSale sale = pendingSales.remove(key);
        if (sale == null) return null;
        if (sale.isExpired(timeoutMs)) return null;
        return sale;
    }

    public void clearPlayer(UUID playerUUID) {
        String prefix = playerUUID.toString() + ":";
        pendingSales.keySet().removeIf(key -> key.startsWith(prefix));
    }

    private void cleanupExpired() {
        pendingSales.values().removeIf(sale -> sale.isExpired(timeoutMs));
    }
}
