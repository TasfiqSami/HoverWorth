package com.jolly.hoverworth.integrations;

import com.jolly.hoverworth.HoverWorth;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.OminousBottleMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionType;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reads sell prices from EconomyShopGUI / EconomyShopGUI-Premium shop files.
 * The result is an immutable snapshot, so it is safe to read from any thread.
 */
public final class EconomyShopGUI {
    private static final String[] PLUGIN_NAMES = {"EconomyShopGUI-Premium", "EconomyShopGUI"};

    public record ESGUIItem(Material material, double sell, Map<String, Integer> enchantments,
                            int ominousStrength, List<String> potionTypes) {
        int specificity() {
            return enchantments.size() * 2 + (potionTypes.isEmpty() ? 0 : 1) + (ominousStrength > 0 ? 1 : 0);
        }
    }

    private final HoverWorth plugin;
    private volatile Map<Material, List<ESGUIItem>> prices = Map.of();
    private volatile int itemCount = 0;

    public EconomyShopGUI(HoverWorth plugin) {
        this.plugin = plugin;
    }

    /** @return false if EconomyShopGUI was not found or has no shop files. */
    public boolean load() {
        Plugin shop = null;
        for (String name : PLUGIN_NAMES) {
            shop = Bukkit.getPluginManager().getPlugin(name);
            if (shop != null) break;
        }
        if (shop == null) {
            plugin.getLogger().warning("EconomyShopGUI integration is enabled, but EconomyShopGUI is not installed.");
            return false;
        }

        File folder = new File(shop.getDataFolder(), "shops");
        File[] files = folder.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".yml"));
        if (files == null || files.length == 0) {
            plugin.getLogger().warning("No shop files found in " + folder.getPath());
            return false;
        }
        Arrays.sort(files);

        Map<Material, List<ESGUIItem>> map = new HashMap<>();
        int[] stats = new int[2]; // [0] = priced items, [1] = skipped (custom/unknown material)
        for (File file : files) {
            YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);

            ConfigurationSection pages = yml.getConfigurationSection("pages");
            if (pages != null) {
                for (String pageKey : pages.getKeys(false)) {
                    readItems(pages.getConfigurationSection(pageKey + ".items"), map, stats);
                }
            }
            // Rotating shops keep their items at the top level.
            readItems(yml.getConfigurationSection("items"), map, stats);
        }

        Map<Material, List<ESGUIItem>> frozen = new HashMap<>();
        for (Map.Entry<Material, List<ESGUIItem>> entry : map.entrySet()) {
            List<ESGUIItem> list = new ArrayList<>(entry.getValue());
            list.sort(Comparator.comparingInt(ESGUIItem::specificity).reversed());
            frozen.put(entry.getKey(), Collections.unmodifiableList(list));
        }
        this.prices = Collections.unmodifiableMap(frozen);
        this.itemCount = stats[0];

        plugin.getLogger().info("EconomyShopGUI: loaded " + stats[0] + " sell prices for " + frozen.size()
                + " materials from " + files.length + " shop files"
                + (stats[1] > 0 ? " (" + stats[1] + " custom/unknown items skipped)" : "") + ".");
        return true;
    }

    private void readItems(ConfigurationSection items, Map<Material, List<ESGUIItem>> out, int[] stats) {
        if (items == null) return;

        for (String key : items.getKeys(false)) {
            ConfigurationSection section = items.getConfigurationSection(key);
            if (section == null) continue;

            String materialName = section.getString("material");
            if (materialName == null) continue;

            double sell = readSell(section);
            if (sell <= 0) continue;

            Material material = Material.matchMaterial(materialName.trim());
            if (material == null || material.isAir()) {
                stats[1]++; // ItemsAdder / Oraxen / Nexo items and unknown names
                continue;
            }

            Map<String, Integer> enchantments = new HashMap<>();
            boolean supported = true;
            for (String raw : section.getStringList("enchantments")) {
                String[] parts = raw.trim().split(":");
                try {
                    if (parts.length == 1) {
                        enchantments.put(parts[0].trim().toLowerCase(Locale.ROOT), 1);
                    } else if (parts.length == 2) {
                        enchantments.put(parts[0].trim().toLowerCase(Locale.ROOT), Integer.parseInt(parts[1].trim()));
                    } else if (parts.length == 3 && parts[0].trim().equalsIgnoreCase("minecraft")) {
                        enchantments.put(parts[1].trim().toLowerCase(Locale.ROOT), Integer.parseInt(parts[2].trim()));
                    } else {
                        supported = false; // external enchantment plugins cannot be matched
                    }
                } catch (NumberFormatException e) {
                    supported = false;
                }
            }
            if (!supported) {
                stats[1]++;
                continue;
            }

            List<String> potionTypes = new ArrayList<>();
            for (String type : section.getStringList("potiontypes")) {
                potionTypes.add(type.trim());
            }
            int ominous = section.getInt("ominous-strength", 0);

            out.computeIfAbsent(material, k -> new ArrayList<>())
                    .add(new ESGUIItem(material, sell, enchantments, ominous, potionTypes));
            stats[0]++;
        }
    }

    /** Price per single item, or -1 when the item cannot be sold. */
    private static double readSell(ConfigurationSection section) {
        double sell = -1;
        if (section.isSet("sell")) {
            sell = section.getDouble("sell", -1);
        }

        // EconomyShopGUI-Premium multi-economy format: "Vault::40"
        if (sell <= 0) {
            for (String entry : section.getStringList("sell-prices")) {
                int idx = entry.lastIndexOf("::");
                if (idx < 0) continue;
                if (!entry.substring(0, idx).trim().equalsIgnoreCase("vault")) continue;
                try {
                    sell = Double.parseDouble(entry.substring(idx + 2).trim());
                } catch (NumberFormatException ignored) {
                    continue;
                }
                if (sell > 0) break;
            }
        }
        if (sell <= 0) return -1;

        // The configured price covers the whole stack-size, so convert it to a per-item price.
        int stackSize = Math.max(1, section.getInt("stack-size", 1));
        return sell / stackSize;
    }

    public boolean has(Material material) {
        return prices.containsKey(material);
    }

    public int itemCount() {
        return itemCount;
    }

    public Double sellPrice(Material material, ItemMeta meta) {
        List<ESGUIItem> list = prices.get(material);
        if (list == null) return null;

        for (ESGUIItem item : list) {
            if (matches(item, meta)) return item.sell();
        }
        return null;
    }

    private static boolean matches(ESGUIItem item, ItemMeta meta) {
        if (!item.enchantments().isEmpty()) {
            Map<Enchantment, Integer> have = meta instanceof EnchantmentStorageMeta storage
                    ? storage.getStoredEnchants()
                    : meta.getEnchants();
            if (have.size() != item.enchantments().size()) return false;

            for (Map.Entry<String, Integer> required : item.enchantments().entrySet()) {
                boolean found = false;
                for (Map.Entry<Enchantment, Integer> present : have.entrySet()) {
                    if (present.getKey().getKey().getKey().equalsIgnoreCase(required.getKey())
                            && present.getValue().intValue() == required.getValue().intValue()) {
                        found = true;
                        break;
                    }
                }
                if (!found) return false;
            }
        }

        if (item.ominousStrength() > 0 && item.material() == Material.OMINOUS_BOTTLE) {
            int amplifier = 0;
            if (meta instanceof OminousBottleMeta bottle) {
                try {
                    amplifier = bottle.getAmplifier();
                } catch (RuntimeException ignored) {
                    // no amplifier set: treat as the default strength
                }
            }
            if (amplifier + 1 != item.ominousStrength()) return false;
        }

        if (!item.potionTypes().isEmpty()) {
            if (!(meta instanceof PotionMeta potion)) return false;
            PotionType base = potion.getBasePotionType();
            if (base == null) return false;

            String name = base.name();
            boolean found = false;
            for (String type : item.potionTypes()) {
                if (type.equalsIgnoreCase(name)) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }

        return true;
    }
}
