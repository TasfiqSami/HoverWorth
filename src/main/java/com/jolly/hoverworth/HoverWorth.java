package com.jolly.hoverworth;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.jolly.hoverworth.commands.HoverWorthCommand;
import com.jolly.hoverworth.integrations.EconomyShopGUI;
import com.jolly.hoverworth.integrations.UltimateShopIntegration;
import com.jolly.hoverworth.listeners.ItemListener;
import com.jolly.hoverworth.listeners.PacketLoreListener;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;

public final class HoverWorth extends JavaPlugin {
    private static final int CONFIG_VERSION = 3;
    private static final int BSTATS_ID = 27893;
    private static final String LEGACY_LORE = "<white>Worth: <gold>{currency-symbol}{worth}<white>/pc";

    private WorthFile worthFile;
    private Messages messages;
    private Scheduler scheduler;
    private InventoryTracker tracker;
    private WorthService worths;
    private LoreService lore;
    private PacketListenerCommon packetHandle;
    private volatile String integrationName = "none";

    @Override
    public void onEnable() {
        if (PacketEvents.getAPI() == null) {
            getLogger().severe("PacketEvents is not available. Install the PacketEvents plugin (2.14.0 or newer).");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        saveDefaultConfig();
        migrateConfig();

        worthFile = new WorthFile(this);
        messages = new Messages(this);
        scheduler = new Scheduler(this);
        tracker = new InventoryTracker();
        worths = new WorthService(this);
        lore = new LoreService(this, worths, scheduler);
        reloadAll();

        // PacketEvents is its own plugin (a hard dependency), so we only register a listener:
        // its lifecycle (load/init/terminate) belongs to that plugin.
        packetHandle = PacketEvents.getAPI().getEventManager()
                .registerListener(new PacketLoreListener(this), PacketListenerPriority.HIGHEST);
        getServer().getPluginManager().registerEvents(new ItemListener(this), this);

        HoverWorthCommand command = new HoverWorthCommand(this);
        for (String name : new String[]{"hoverworth", "hwreload"}) {
            PluginCommand pluginCommand = Objects.requireNonNull(getCommand(name), name + " missing from plugin.yml");
            pluginCommand.setExecutor(command);
            pluginCommand.setTabCompleter(command);
        }

        new Metrics(this, BSTATS_ID);
        getLogger().info("HoverWorth " + getPluginMeta().getVersion() + " enabled ✅");
    }

    @Override
    public void onDisable() {
        if (packetHandle != null && PacketEvents.getAPI() != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetHandle);
        }
    }

    /** Reloads config.yml, worth.yml, messages.yml and the shop prices. */
    public void reloadAll() {
        reloadConfig();
        worthFile.reload();
        messages.reload();
        loadIntegration();
        worths.reload();
        lore.reload();
    }

    private void loadIntegration() {
        String mode = getConfig().getString("settings.integration", "auto").trim();
        worths.setShop(null);
        integrationName = "none";
        if (mode.equalsIgnoreCase("none")) return;
        if (mode.equalsIgnoreCase("UltimateShop")) {
            loadUltimateShopIntegration();
            return;
        }

        boolean auto = mode.equalsIgnoreCase("auto");
        boolean economyShopGui = mode.equalsIgnoreCase("EconomyShopGUI")
                || mode.equalsIgnoreCase("EconomyShopGUI-Premium");
        if (!auto && !economyShopGui) {
            getLogger().warning("Unknown settings.integration '" + mode
                    + "'. Use auto, EconomyShopGUI, UltimateShop, or none.");
            return;
        }
        if (auto && !isEconomyShopGUIInstalled()
                && Bukkit.getPluginManager().getPlugin("UltimateShop") != null) {
            loadUltimateShopIntegration();
            return;
        }

        EconomyShopGUI shop = new EconomyShopGUI(this);
        if (!shop.load()) return;

        worths.setShop(shop);
        integrationName = "EconomyShopGUI";
    }

    private boolean isEconomyShopGUIInstalled() {
        return Bukkit.getPluginManager().getPlugin("EconomyShopGUI-Premium") != null
                || Bukkit.getPluginManager().getPlugin("EconomyShopGUI") != null;
    }

    private void loadUltimateShopIntegration() {
        UltimateShopIntegration shop = new UltimateShopIntegration(this);
        if (!shop.load()) return;
        worths.setShop(shop);
        integrationName = "UltimateShop";
    }

    /** Brings configs from older versions up to date without touching the owner's own values. */
    private void migrateConfig() {
        FileConfiguration config = getConfig();
        if (config.getInt("config-version", 1) >= CONFIG_VERSION) return;

        Configuration defaults = config.getDefaults();
        String current = config.getString("settings.lore-message");
        if (defaults != null && (current == null || current.equals(LEGACY_LORE))) {
            // Still the old plain default: switch to the new look. Custom messages are left alone.
            config.set("settings.lore-message", defaults.getString("settings.lore-message"));
        }

        config.options().copyDefaults(true);
        config.set("config-version", CONFIG_VERSION);
        saveConfig();
        getLogger().info("Updated config.yml to version " + CONFIG_VERSION + ".");
    }

    public boolean isDebug() {
        return getConfig().getBoolean("debug", false);
    }

    public String integrationName() {
        return integrationName;
    }

    public WorthFile getWorthFile() {
        return worthFile;
    }

    public Messages messages() {
        return messages;
    }

    public InventoryTracker tracker() {
        return tracker;
    }

    public WorthService worths() {
        return worths;
    }

    public LoreService lore() {
        return lore;
    }
}
