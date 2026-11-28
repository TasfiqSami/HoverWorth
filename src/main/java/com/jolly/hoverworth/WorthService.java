package com.jolly.hoverworth;

import com.jolly.hoverworth.integrations.EconomyShopGUI;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Single place that answers "what is this item worth?".
 * Shop prices (EconomyShopGUI) win; worth.yml is the fallback and also supplies descriptions.
 * Both sources are immutable snapshots, so this is safe to call from the netty and main threads.
 */
public final class WorthService {
    public record Entry(double worth, String description) {}

    private final HoverWorth plugin;
    private volatile Map<Material, Entry> manual = Map.of();
    private volatile EconomyShopGUI shop;

    public WorthService(HoverWorth plugin) {
        this.plugin = plugin;
    }

    public void setShop(EconomyShopGUI shop) {
        this.shop = shop;
    }

    public void reload() {
        FileConfiguration config = plugin.getWorthFile().get();
        Map<Material, Entry> map = new HashMap<>();

        for (String key : config.getKeys(false)) {
            ConfigurationSection section = config.getConfigurationSection(key);
            if (section == null || !section.isSet("worth")) continue;

            Material material = Material.matchMaterial(key);
            if (material == null) {
                plugin.getLogger().warning("worth.yml: unknown material '" + key + "', skipping.");
                continue;
            }
            map.put(material, new Entry(section.getDouble("worth"), section.getString("description", "")));
        }
        this.manual = Collections.unmodifiableMap(map);
    }

    /** True if this material can have a worth (from the shop or worth.yml). */
    public boolean hasEntry(Material material) {
        EconomyShopGUI current = shop;
        return manual.containsKey(material) || (current != null && current.has(material));
    }

    public Double lookup(Material material, ItemMeta meta) {
        EconomyShopGUI current = shop;
        if (current != null) {
            Double price = current.sellPrice(material, meta);
            if (price != null) return price;
        }
        Entry entry = manual.get(material);
        return entry != null ? entry.worth() : null;
    }

    public String description(Material material) {
        Entry entry = manual.get(material);
        return entry != null && entry.description() != null ? entry.description() : "";
    }

    public int manualCount() {
        return manual.size();
    }

    public int shopCount() {
        EconomyShopGUI current = shop;
        return current != null ? current.itemCount() : 0;
    }
}
