package me.hsgamer.extrastorage.manager;

import io.github.projectunified.minelib.spigot.plugin.base.Loadable;
import me.hsgamer.extrastorage.ExtraStorage;
import me.hsgamer.extrastorage.api.component.Reloadable;
import me.hsgamer.extrastorage.config.SettingConfig;
import me.hsgamer.extrastorage.hook.placeholder.ESPlaceholder;
import me.hsgamer.extrastorage.hook.sellgui.SellGUIHook;
import me.hsgamer.extrastorage.util.SoundUtil;
import org.bukkit.entity.Player;

import java.util.function.Consumer;

public class HookManager implements Loadable, Reloadable {
    private final ExtraStorage plugin;
    private final SellGUIHook sellGUIHook = new SellGUIHook();
    private Consumer<Player> pickupSoundPlayer;
    private ESPlaceholder placeholder;

    public HookManager(ExtraStorage plugin) {
        this.plugin = plugin;
    }

    @Override
    public void enable() {
        reload();
        sellGUIHook.init();
        if (sellGUIHook.isAvailable()) {
            plugin.getLogger().info("Hooked into SellGUI");
        }
        if (plugin.getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            this.placeholder = new ESPlaceholder(plugin);
            if (placeholder.register()) {
                plugin.getLogger().info("Hooked into PlaceholderAPI");
            }
        }
    }

    @Override
    public void disable() {
        if (placeholder != null) {
            if (placeholder.isRegistered()) {
                placeholder.unregister();
            }
            this.placeholder = null;
        }
    }

    @Override
    public void reload() {
        SettingConfig setting = plugin.get(SettingConfig.class);
        this.pickupSoundPlayer = SoundUtil.getSoundPlayer(setting.pickupSound());
    }

    public SellGUIHook getSellGUIHook() {
        return sellGUIHook;
    }

    public Consumer<Player> getPickupSoundPlayer() {
        return pickupSoundPlayer;
    }
}
