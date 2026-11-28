package com.jolly.hoverworth;

import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers whether the container a player currently has open is a vanilla one
 * (chest, anvil, furnace, ...) or a plugin GUI such as a shop menu.
 * The answer is worked out on the server thread when the container opens, so the
 * packet listener (which runs on a network thread) never has to touch inventories.
 */
public final class InventoryTracker {
    private final Map<UUID, Boolean> windows = new ConcurrentHashMap<>();

    public void opened(Player player, InventoryView view) {
        windows.put(player.getUniqueId(), isVanilla(view));
    }

    public void closed(UUID id) {
        windows.remove(id);
    }

    /** Window 0 is always the player's own inventory. */
    public boolean isVanillaWindow(UUID id, int windowId) {
        if (windowId == 0) return true;
        return Boolean.TRUE.equals(windows.get(id));
    }

    private static boolean isVanilla(InventoryView view) {
        Inventory top = view.getTopInventory();
        InventoryType type = top.getType();
        InventoryHolder holder = top.getHolder(false);

        if (holder instanceof DoubleChest) return true;
        if (holder != null) {
            // Vanilla block and entity holders are CraftBukkit classes; plugin GUIs use their own.
            return holder.getClass().getName().startsWith("org.bukkit.craftbukkit.");
        }
        // No holder: plugin menus are almost always plain chests, while workstations
        // (anvil, enchanting table, loom, ...) have their own inventory type.
        return type != InventoryType.CHEST;
    }
}
