package com.jolly.hoverworth.listeners;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import com.jolly.hoverworth.HoverWorth;
import com.jolly.hoverworth.LoreService;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

/**
 * Adds the worth line to items in the packets the server sends to players, so every
 * vanilla inventory (chests, anvils, furnaces, the player inventory, ...) shows it on hover.
 * Runs on a network thread, so it only reads immutable snapshots.
 */
public final class PacketLoreListener implements PacketListener {
    private final HoverWorth plugin;

    public PacketLoreListener(HoverWorth plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        LoreService lore = plugin.lore();
        if (lore == null) return;

        try {
            if (event.getPacketType() == PacketType.Play.Server.WINDOW_ITEMS) {
                onWindowItems(event, lore);
            } else if (event.getPacketType() == PacketType.Play.Server.SET_SLOT) {
                onSetSlot(event, lore);
            }
        } catch (Exception e) {
            // Never let a lore problem break the packet (that could kick the player).
            if (plugin.isDebug()) {
                plugin.getLogger().warning("Could not add worth lore to a packet: " + e);
            }
        }
    }

    private void onWindowItems(PacketSendEvent event, LoreService lore) {
        UUID id = playerId(event);
        if (id == null) return;

        WrapperPlayServerWindowItems wrapper = new WrapperPlayServerWindowItems(event);
        if (!plugin.tracker().isVanillaWindow(id, wrapper.getWindowId())) return;

        List<ItemStack> items = wrapper.getItems();
        if (items == null) return;

        boolean changed = false;
        for (int i = 0; i < items.size(); i++) {
            ItemStack item = items.get(i);
            if (item == null || item.isEmpty()) continue;

            ItemStack updated = convert(lore, item);
            if (updated != item) {
                items.set(i, updated);
                changed = true;
            }
        }

        if (changed) {
            wrapper.setItems(items);
            event.markForReEncode(true);
        }
    }

    private void onSetSlot(PacketSendEvent event, LoreService lore) {
        UUID id = playerId(event);
        if (id == null) return;

        WrapperPlayServerSetSlot wrapper = new WrapperPlayServerSetSlot(event);
        int windowId = wrapper.getWindowId();
        if (!plugin.tracker().isVanillaWindow(id, windowId)) return;

        ItemStack item = wrapper.getItem();
        if (item == null || item.isEmpty()) return;

        ItemStack updated = convert(lore, item);
        if (updated == item) return;

        wrapper.setItem(updated);
        event.markForReEncode(true);

        // Also write the lore onto the real items in the player's own inventory (priced items only).
        if (windowId == 0 && lore.isCandidate(SpigotConversionUtil.toBukkitItemMaterial(item.getType()))) {
            Player player = plugin.getServer().getPlayer(id);
            if (player != null) lore.scheduleRefresh(player, 2L);
        }
    }

    private static ItemStack convert(LoreService lore, ItemStack packetItem) {
        Material material = SpigotConversionUtil.toBukkitItemMaterial(packetItem.getType());
        if (!lore.wantsPacketLore(material)) return packetItem;

        org.bukkit.inventory.ItemStack bukkit = SpigotConversionUtil.toBukkitItemStack(packetItem);
        org.bukkit.inventory.ItemStack updated = lore.apply(bukkit, true);
        if (updated == bukkit) return packetItem;

        return SpigotConversionUtil.fromBukkitItemStack(updated);
    }

    private static UUID playerId(PacketSendEvent event) {
        return event.getUser() != null ? event.getUser().getUUID() : null;
    }
}
