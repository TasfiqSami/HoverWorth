package com.jolly.hoverworth.integrations;

import com.jolly.hoverworth.HoverWorth;
import com.jolly.hoverworth.Price;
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
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Reads prices from EconomyShopGUI / EconomyShopGUI-Premium shop files (including sub folders).
 * The result is an immutable snapshot, so it is safe to read from any thread.
 */
public final class EconomyShopGUI implements PriceProvider {
    private static final String[] PLUGIN_NAMES = {"EconomyShopGUI-Premium", "EconomyShopGUI"};

    public record ESGUIItem(Material material, double sell, double buy, Map<String, Integer> enchantments,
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

        List<Path> files = new ArrayList<>();
        Path shopsFolder = new File(shop.getDataFolder(), "shops").toPath();
        if (Files.isDirectory(shopsFolder)) {
            try (Stream<Path> walk = Files.walk(shopsFolder)) {
                walk.filter(Files::isRegularFile).filter(EconomyShopGUI::isYaml).sorted().forEach(files::add);
            } catch (IOException e) {
                plugin.getLogger().warning("Could not read " + shopsFolder + ": " + e.getMessage());
            }
        }
        Path legacy = new File(shop.getDataFolder(), "shops.yml").toPath();
        if (Files.isRegularFile(legacy)) files.add(legacy);

        if (files.isEmpty()) {
            plugin.getLogger().warning("No shop files found in " + shopsFolder);
            return false;
        }

        Map<Material, List<ESGUIItem>> map = new HashMap<>();
        int[] stats = new int[3]; // [0] sellable, [1] buy-only, [2] skipped (custom or unknown material)
        for (Path file : files) {
            int before = stats[0] + stats[1];
            readFile(file.toFile(), map, stats);
            int found = stats[0] + stats[1] - before;
            if (plugin.isDebug()) {
                plugin.getLogger().info("  " + shopsFolder.getParent().relativize(file) + ": " + found + " priced items");
            }
        }

        Map<Material, List<ESGUIItem>> frozen = new HashMap<>();
        for (Map.Entry<Material, List<ESGUIItem>> entry : map.entrySet()) {
            List<ESGUIItem> list = new ArrayList<>(entry.getValue());
            list.sort(Comparator.comparingInt(ESGUIItem::specificity).reversed());
            frozen.put(entry.getKey(), Collections.unmodifiableList(list));
        }
        this.prices = Collections.unmodifiableMap(frozen);
        this.itemCount = stats[0] + stats[1];

        plugin.getLogger().info("EconomyShopGUI: " + files.size() + " shop files, " + stats[0] + " sell prices and "
                + stats[1] + " buy-only prices for " + frozen.size() + " materials"
                + (stats[2] > 0 ? " (" + stats[2] + " custom/unknown items skipped)" : "") + ".");
        return true;
    }

    private static boolean isYaml(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".yml") || name.endsWith(".yaml");
    }

    private void readFile(File file, Map<Material, List<ESGUIItem>> out, int[] stats) {
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);

        readPages(yml.getConfigurationSection("pages"), out, stats);
        // Rotating shops keep their items at the top level.
        readItems(yml.getConfigurationSection("items"), out, stats);

        // Old single-file layout: every top-level key is a shop with its own pages.
        for (String key : yml.getKeys(false)) {
            if (key.equals("pages") || key.equals("items")) continue;
            ConfigurationSection shop = yml.getConfigurationSection(key);
            if (shop != null) readPages(shop.getConfigurationSection("pages"), out, stats);
        }
    }

    private void readPages(ConfigurationSection pages, Map<Material, List<ESGUIItem>> out, int[] stats) {
        if (pages == null) return;
        for (String pageKey : pages.getKeys(false)) {
            readItems(pages.getConfigurationSection(pageKey + ".items"), out, stats);
        }
    }

    private void readItems(ConfigurationSection items, Map<Material, List<ESGUIItem>> out, int[] stats) {
        if (items == null) return;

        for (String key : items.getKeys(false)) {
            ConfigurationSection section = items.getConfigurationSection(key);
            if (section == null) continue;

            String materialName = section.getString("material");
            if (materialName == null) continue;

            double sell = readPrice(section, "sell", "sell-prices");
            double buy = readPrice(section, "buy", "buy-prices");
            if (sell <= 0 && buy <= 0) continue; // decoration / filler slot

            Material material = Material.matchMaterial(materialName.trim());
            if (material == null || material.isAir()) {
                stats[2]++; // ItemsAdder / Oraxen / Nexo items and unknown names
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
                stats[2]++;
                continue;
            }

            List<String> potionTypes = new ArrayList<>();
            for (String type : section.getStringList("potiontypes")) {
                potionTypes.add(type.trim());
            }
            int ominous = section.getInt("ominous-strength", 0);

            out.computeIfAbsent(material, k -> new ArrayList<>())
                    .add(new ESGUIItem(material, sell, buy, enchantments, ominous, potionTypes));
            if (sell > 0) stats[0]++;
            else stats[1]++;
        }
    }

    /** Price per single item, or -1 when there is none. */
    private static double readPrice(ConfigurationSection section, String key, String listKey) {
        double value = -1;
        if (section.isSet(key)) {
            value = section.getDouble(key, -1);
        }

        // EconomyShopGUI-Premium multi-economy format: "Vault::40"
        if (value <= 0) {
            value = fromPriceList(section.getStringList(listKey));
        }
        if (value <= 0) return -1;

        // The configured price covers the whole stack-size, so convert it to a per-item price.
        int stackSize = Math.max(1, section.getInt("stack-size", 1));
        return value / stackSize;
    }

    private static double fromPriceList(List<String> entries) {
        double fallback = -1;
        for (String entry : entries) {
            int idx = entry.lastIndexOf("::");
            if (idx < 0) continue;

            double amount;
            try {
                amount = Double.parseDouble(entry.substring(idx + 2).trim());
            } catch (NumberFormatException e) {
                continue;
            }
            if (amount <= 0) continue;

            if (entry.substring(0, idx).trim().equalsIgnoreCase("vault")) return amount;
            if (fallback <= 0) fallback = amount;
        }
        return fallback;
    }

    public boolean has(Material material) {
        return prices.containsKey(material);
    }

    public int itemCount() {
        return itemCount;
    }

    /** The sell price if there is one, otherwise the buy price, otherwise null. */
    public Price price(Material material, ItemMeta meta) {
        List<ESGUIItem> list = prices.get(material);
        if (list == null) return null;

        for (ESGUIItem item : list) {
            if (item.sell() > 0 && matches(item, meta)) return new Price(item.sell(), Price.Kind.SELL);
        }
        for (ESGUIItem item : list) {
            if (item.buy() > 0 && matches(item, meta)) return new Price(item.buy(), Price.Kind.BUY);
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
