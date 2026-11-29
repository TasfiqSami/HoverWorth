package com.jolly.hoverworth.integrations;

import com.jolly.hoverworth.Price;
import org.bukkit.Material;
import org.bukkit.inventory.meta.ItemMeta;

/** A read-only source of per-item shop prices. */
public interface PriceProvider {
    boolean has(Material material);

    int itemCount();

    Price price(Material material, ItemMeta meta);
}
