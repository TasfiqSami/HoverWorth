package com.jolly.hoverworth.listeners;

import com.jolly.hoverworth.HoverWorth;
import com.jolly.hoverworth.LoreService;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerAttemptPickupItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Server-side half of the plugin: keeps real items (dropped, picked up, in the player's
 * inventory) in sync, and tells the packet listener which container a player has open.
 */
public final class ItemListener implements Listener {
    private final HoverWorth plugin;

    public ItemListener(HoverWorth plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent event) {
        updateEntity(event.getEntity());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemPickup(PlayerAttemptPickupItemEvent event) {
        updateEntity(event.getItem());
    }

    private void updateEntity(Item entity) {
        LoreService lore = plugin.lore();
        if (lore == null) return;

        ItemStack stack = entity.getItemStack();
        ItemStack updated = lore.apply(stack);
        if (updated != stack) entity.setItemStack(updated);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player player) {
            plugin.tracker().opened(player, event.getView());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;

        plugin.tracker().closed(player.getUniqueId());
        // Items may have been moved around inside the container.
        plugin.lore().scheduleRefresh(player, 2L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.lore().scheduleRefresh(event.getPlayer(), 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.tracker().closed(event.getPlayer().getUniqueId());
        plugin.lore().forget(event.getPlayer().getUniqueId());
    }
}
