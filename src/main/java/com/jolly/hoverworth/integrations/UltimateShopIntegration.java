package com.jolly.hoverworth.integrations;

import com.jolly.hoverworth.HoverWorth;
import com.jolly.hoverworth.Price;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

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

/** Reads vanilla item buy and sell prices from UltimateShop's YAML shop files. */
public final class UltimateShopIntegration implements PriceProvider {
    private record ItemPrice(double sell, double buy, boolean vault) {
        int specificity() {
            return vault ? 1 : 0;
        }
    }

    private final HoverWorth plugin;
    private volatile Map<Material, List<ItemPrice>> prices = Map.of();
    private volatile int itemCount;

    public UltimateShopIntegration(HoverWorth plugin) {
        this.plugin = plugin;
    }

    /** Returns false when UltimateShop or its shop files are not available. */
    public boolean load() {
        Plugin ultimateShop = Bukkit.getPluginManager().getPlugin("UltimateShop");
        if (ultimateShop == null) {
            plugin.getLogger().warning("UltimateShop integration is enabled, but UltimateShop is not installed.");
            return false;
        }

        Path shopsFolder = new File(ultimateShop.getDataFolder(), "shops").toPath();
        if (!Files.isDirectory(shopsFolder)) {
            plugin.getLogger().warning("UltimateShop shops folder was not found: " + shopsFolder);
            return false;
        }

        Map<String, ConfigurationSection> sharedPrices = readSharedPrices(ultimateShop.getDataFolder());
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(shopsFolder)) {
            walk.filter(Files::isRegularFile)
                .filter(UltimateShopIntegration::isYaml)
                .sorted()
                .forEach(files::add);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read UltimateShop shops at " + shopsFolder + ": " + e.getMessage());
            return false;
        }
        if (files.isEmpty()) {
            plugin.getLogger().warning("No UltimateShop shop YAML files found in " + shopsFolder);
            return false;
        }

        Map<Material, List<ItemPrice>> loaded = new HashMap<>();
        int[] counts = new int[2]; // sell entries, buy-only entries
        for (Path file : files) {
            YamlConfiguration shop = YamlConfiguration.loadConfiguration(file.toFile());
            ConfigurationSection items = shop.getConfigurationSection("items");
            if (items == null) continue;
            for (String itemId : items.getKeys(false)) {
                ConfigurationSection item = items.getConfigurationSection(itemId);
                if (item == null) continue;

                double sell = readPrice(item.getConfigurationSection("sell-prices"), sharedPrices);
                double buy = readPrice(item.getConfigurationSection("buy-prices"), sharedPrices);
                if (sell <= 0 && buy <= 0) continue;

                ConfigurationSection products = item.getConfigurationSection("products");
                if (products == null) continue;
                for (String productId : products.getKeys(false)) {
                    ConfigurationSection product = products.getConfigurationSection(productId);
                    if (product == null) continue;
                    String materialName = product.getString("material");
                    if (materialName == null) continue; // Hook and third-party items need their provider API.

                    Material material = Material.matchMaterial(materialName.trim());
                    if (material == null || material.isAir()) continue;
                    double productAmount = product.getDouble("amount", 1.0);
                    if (productAmount <= 0) productAmount = 1.0;

                    double perItemSell = sell > 0 ? sell / productAmount : -1;
                    double perItemBuy = buy > 0 ? buy / productAmount : -1;
                    boolean vault = hasVaultPrice(item.getConfigurationSection("sell-prices"), sharedPrices)
                        || hasVaultPrice(item.getConfigurationSection("buy-prices"), sharedPrices);
                    loaded.computeIfAbsent(material, ignored -> new ArrayList<>())
                        .add(new ItemPrice(perItemSell, perItemBuy, vault));
                    if (perItemSell > 0) counts[0]++;
                    else if (perItemBuy > 0) counts[1]++;
                }
            }
        }

        Map<Material, List<ItemPrice>> immutable = new HashMap<>();
        for (Map.Entry<Material, List<ItemPrice>> entry : loaded.entrySet()) {
            List<ItemPrice> entries = new ArrayList<>(entry.getValue());
            entries.sort(Comparator.comparingInt(ItemPrice::specificity).reversed());
            immutable.put(entry.getKey(), Collections.unmodifiableList(entries));
        }
        prices = Collections.unmodifiableMap(immutable);
        itemCount = counts[0] + counts[1];
        plugin.getLogger().info("UltimateShop: " + files.size() + " shop files, " + counts[0]
            + " sell prices and " + counts[1] + " buy-only prices for " + immutable.size() + " materials.");
        return true;
    }

    private Map<String, ConfigurationSection> readSharedPrices(File dataFolder) {
        Map<String, ConfigurationSection> result = new HashMap<>();
        Path folder = new File(dataFolder, "shared_prices").toPath();
        if (!Files.isDirectory(folder)) return result;
        try (Stream<Path> walk = Files.walk(folder)) {
            walk.filter(Files::isRegularFile).filter(UltimateShopIntegration::isYaml).forEach(path -> {
                String filename = path.getFileName().toString();
                int extension = filename.lastIndexOf('.');
                String id = extension < 0 ? filename : filename.substring(0, extension);
                result.put(id.toLowerCase(Locale.ROOT), YamlConfiguration.loadConfiguration(path.toFile()));
            });
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read UltimateShop shared prices: " + e.getMessage());
        }
        return result;
    }

    private static boolean isYaml(Path path) {
        String filename = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return filename.endsWith(".yml") || filename.endsWith(".yaml");
    }

    private static double readPrice(ConfigurationSection prices, Map<String, ConfigurationSection> sharedPrices) {
        if (prices == null) return -1;
        double first = -1;
        for (String key : prices.getKeys(false)) {
            ConfigurationSection entry = prices.getConfigurationSection(key);
            if (entry == null) continue;
            ConfigurationSection template = sharedTemplate(entry, sharedPrices);
            double amount = numericValue(entry.get("amount"));
            if (amount <= 0 && template != null) amount = numericValue(template.get("amount"));
            if (amount <= 0) continue;

            String economy = entry.getString("economy-plugin");
            if (economy == null && template != null) economy = template.getString("economy-plugin", "");
            if ("vault".equalsIgnoreCase(economy)) return amount;
            if (first <= 0) first = amount;
        }
        return first;
    }

    private static boolean hasVaultPrice(ConfigurationSection prices,
                                         Map<String, ConfigurationSection> sharedPrices) {
        if (prices == null) return false;
        for (String key : prices.getKeys(false)) {
            ConfigurationSection entry = prices.getConfigurationSection(key);
            if (entry == null) continue;
            ConfigurationSection template = sharedTemplate(entry, sharedPrices);
            String economy = entry.getString("economy-plugin");
            if (economy == null && template != null) economy = template.getString("economy-plugin", "");
            if ("vault".equalsIgnoreCase(economy) && numericValue(entry.get("amount")) > 0) return true;
        }
        return false;
    }

    private static ConfigurationSection sharedTemplate(ConfigurationSection entry,
                                                        Map<String, ConfigurationSection> sharedPrices) {
        String id = entry.getString("shared-price");
        return id == null ? null : sharedPrices.get(id.toLowerCase(Locale.ROOT));
    }

    private static double numericValue(Object raw) {
        if (raw instanceof Number number) return number.doubleValue();
        if (raw == null) return -1;
        try {
            return Double.parseDouble(raw.toString().trim());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    @Override
    public boolean has(Material material) {
        return prices.containsKey(material);
    }

    @Override
    public int itemCount() {
        return itemCount;
    }

    /** Sell prices take precedence, with buy prices as a fallback for shop-only items. */
    @Override
    public Price price(Material material, ItemMeta meta) {
        List<ItemPrice> entries = prices.get(material);
        if (entries == null) return null;
        for (ItemPrice item : entries) {
            if (item.sell() > 0) return new Price(item.sell(), Price.Kind.SELL);
        }
        for (ItemPrice item : entries) {
            if (item.buy() > 0) return new Price(item.buy(), Price.Kind.BUY);
        }
        return null;
    }
}
