package com.jolly.hoverworth;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Adds, updates and removes the worth line on items.
 * {@link #apply(ItemStack)} never mutates its argument: it returns the same instance when
 * nothing changed, or a modified copy.
 */
public final class LoreService {
    // Same keys as earlier versions so existing items keep working.
    private static final NamespacedKey WORTH_KEY = new NamespacedKey("hoverworth", "worth");
    private static final NamespacedKey SIG_KEY = new NamespacedKey("hoverworth", "sig");
    private static final NamespacedKey LINE_KEY = new NamespacedKey("hoverworth", "line");
    private static final NamespacedKey DESC_KEY = new NamespacedKey("hoverworth", "desc");

    static final String DEFAULT_TEMPLATE =
            "<gradient:#FFD86B:#FF9A3C>✦ Worth</gradient> <#6B7089>»</#6B7089> "
                    + "<#6EF3C5>{currency-symbol}{worth}</#6EF3C5> <#6B7089>per piece</#6B7089>";

    private static final Pattern LEGACY_LINE = Pattern.compile("^Worth: .+/pc$");
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final DecimalFormatSymbols SYMBOLS = DecimalFormatSymbols.getInstance(Locale.US);
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private record Settings(String symbol, String template, String pattern) {}

    private final HoverWorth plugin;
    private final WorthService worths;
    private final Scheduler scheduler;
    private final Set<UUID> pendingRefresh = ConcurrentHashMap.newKeySet();
    private volatile Settings settings = new Settings("$", DEFAULT_TEMPLATE, "#,##0.##");

    public LoreService(HoverWorth plugin, WorthService worths, Scheduler scheduler) {
        this.plugin = plugin;
        this.worths = worths;
        this.scheduler = scheduler;
    }

    public void reload() {
        this.settings = new Settings(
                plugin.getConfig().getString("settings.currency-symbol", "$"),
                plugin.getConfig().getString("settings.lore-message", DEFAULT_TEMPLATE),
                plugin.getConfig().getString("settings.number-format", "#,##0.##"));
    }

    /** Cheap pre-check used by the packet listener before it converts an item. */
    public boolean isCandidate(org.bukkit.Material material) {
        return worths.hasEntry(material);
    }

    public ItemStack apply(ItemStack item) {
        if (item == null || item.getType().isAir()) return item;

        boolean priced = worths.hasEntry(item.getType());
        if (!priced && !item.hasItemMeta()) return item;

        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        boolean marked = pdc.has(WORTH_KEY, PersistentDataType.DOUBLE);
        if (!priced && !marked) return item;

        Double worth = priced ? worths.lookup(item.getType(), meta) : null;
        List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();

        // The item used to have a worth but no longer does: remove everything we added.
        if (worth == null) {
            if (!marked) return item;
            removeOurLines(lore, pdc);
            pdc.remove(WORTH_KEY);
            pdc.remove(SIG_KEY);
            pdc.remove(LINE_KEY);
            pdc.remove(DESC_KEY);
            meta.lore(lore.isEmpty() ? null : lore);
            return withMeta(item, meta);
        }

        Settings current = settings;
        String description = worths.description(item.getType());
        String signature = Integer.toHexString(
                Objects.hash(current.template(), current.symbol(), current.pattern(), worth, description));
        if (signature.equals(pdc.get(SIG_KEY, PersistentDataType.STRING))) return item;

        if (marked) removeOurLines(lore, pdc);

        Component line = render(current, worth);
        lore.add(0, line);

        String addedDescription = "";
        if (!description.isEmpty()) {
            Component descLine = renderDescription(description);
            String plain = PLAIN.serialize(descLine);
            boolean alreadyThere = lore.stream()
                    .anyMatch(existing -> PLAIN.serialize(existing).trim().equalsIgnoreCase(plain.trim()));
            if (!alreadyThere) {
                lore.add(descLine);
                addedDescription = plain;
            }
        }

        pdc.set(WORTH_KEY, PersistentDataType.DOUBLE, worth);
        pdc.set(SIG_KEY, PersistentDataType.STRING, signature);
        pdc.set(LINE_KEY, PersistentDataType.STRING, PLAIN.serialize(line));
        pdc.set(DESC_KEY, PersistentDataType.STRING, addedDescription);
        meta.lore(lore);
        return withMeta(item, meta);
    }

    private static ItemStack withMeta(ItemStack item, ItemMeta meta) {
        ItemStack copy = item.clone();
        copy.setItemMeta(meta);
        return copy;
    }

    private static void removeOurLines(List<Component> lore, PersistentDataContainer pdc) {
        String line = pdc.get(LINE_KEY, PersistentDataType.STRING);
        if (line == null) {
            // Item was marked by version 1.5.1 or older, which used "Worth: $x/pc".
            lore.removeIf(component -> LEGACY_LINE.matcher(PLAIN.serialize(component)).matches());
            return;
        }
        removeFirst(lore, line);
        removeFirst(lore, pdc.get(DESC_KEY, PersistentDataType.STRING));
    }

    private static void removeFirst(List<Component> lore, String plain) {
        if (plain == null || plain.isEmpty()) return;
        for (Iterator<Component> it = lore.iterator(); it.hasNext(); ) {
            if (PLAIN.serialize(it.next()).equals(plain)) {
                it.remove();
                return;
            }
        }
    }

    private static Component render(Settings settings, double worth) {
        String text = settings.template()
                .replace("{currency-symbol}", MM.escapeTags(settings.symbol()))
                .replace("{symbol}", MM.escapeTags(settings.symbol()))
                .replace("{worth}", format(settings.pattern(), worth));
        return MM.deserialize(text).decoration(TextDecoration.ITALIC, false);
    }

    private static Component renderDescription(String description) {
        Component component = MM.deserialize(description);
        if (!description.contains("<italic>") && !description.contains("<i>")) {
            component = component.decoration(TextDecoration.ITALIC, false);
        }
        return component;
    }

    private static String format(String pattern, double worth) {
        try {
            return new DecimalFormat(pattern, SYMBOLS).format(worth);
        } catch (IllegalArgumentException e) {
            return String.valueOf(worth);
        }
    }

    /** Re-checks every slot of the player's inventory and persists the worth lore on real items. */
    public void refreshInventory(Player player) {
        PlayerInventory inventory = player.getInventory();
        boolean changed = false;

        for (int slot = 0; slot < inventory.getSize(); slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item == null || item.getType().isAir()) continue;

            ItemStack updated = apply(item);
            if (updated != item) {
                inventory.setItem(slot, updated);
                changed = true;
            }
        }
        if (changed) player.updateInventory();
    }

    /** Schedules one inventory refresh; repeated calls before it runs are merged into one. */
    public void scheduleRefresh(Player player, long delayTicks) {
        if (!plugin.isEnabled()) return;

        UUID id = player.getUniqueId();
        if (!pendingRefresh.add(id)) return;

        try {
            scheduler.runForPlayer(player, () -> {
                pendingRefresh.remove(id);
                if (player.isOnline()) refreshInventory(player);
            }, () -> pendingRefresh.remove(id), delayTicks);
        } catch (RuntimeException e) {
            pendingRefresh.remove(id);
        }
    }

    public void forget(UUID id) {
        pendingRefresh.remove(id);
    }
}
