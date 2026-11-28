package com.jolly.hoverworth;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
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
 * {@link #apply(ItemStack, boolean)} never mutates its argument: it returns the same instance
 * when nothing changed, or a modified copy.
 *
 * Items that have a price get the line written onto the real item (so it survives in
 * inventories). Items without a price only get the "not sellable" line in packets, so the
 * real item is never touched.
 */
public final class LoreService {
    // Same keys as earlier versions so existing items keep working.
    private static final NamespacedKey WORTH_KEY = new NamespacedKey("hoverworth", "worth");
    private static final NamespacedKey SIG_KEY = new NamespacedKey("hoverworth", "sig");
    private static final NamespacedKey LINE_KEY = new NamespacedKey("hoverworth", "line");
    private static final NamespacedKey DESC_KEY = new NamespacedKey("hoverworth", "desc");

    static final String DEFAULT_SELL =
            "<gradient:#FFD86B:#FF9A3C>✦ Worth</gradient> <#6B7089>»</#6B7089> "
                    + "<#6EF3C5>{currency-symbol}{worth}</#6EF3C5> <#6B7089>per piece</#6B7089>";
    static final String DEFAULT_BUY =
            "<gradient:#FFD86B:#FF9A3C>✦ Worth</gradient> <#6B7089>»</#6B7089> "
                    + "<#8FB8FF>{currency-symbol}{worth}</#8FB8FF> <#6B7089>buy price</#6B7089>";
    static final String DEFAULT_UNPRICED =
            "<gradient:#FFD86B:#FF9A3C>✦ Worth</gradient> <#6B7089>»</#6B7089> "
                    + "<#FF8FA3>Not sellable</#FF8FA3>";

    private static final Pattern LEGACY_LINE = Pattern.compile("^Worth: .+/pc$");
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
    private static final DecimalFormatSymbols SYMBOLS = DecimalFormatSymbols.getInstance(Locale.US);
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private record Settings(String symbol, String sellTemplate, String buyTemplate, String unpricedTemplate,
                            String pattern, boolean showUnpriced) {
        String template(Price.Kind kind) {
            return kind == Price.Kind.SELL ? sellTemplate : buyTemplate;
        }
    }

    private final HoverWorth plugin;
    private final WorthService worths;
    private final Scheduler scheduler;
    private final Set<UUID> pendingRefresh = ConcurrentHashMap.newKeySet();
    private volatile Settings settings =
            new Settings("$", DEFAULT_SELL, DEFAULT_BUY, DEFAULT_UNPRICED, "#,##0.##", true);

    public LoreService(HoverWorth plugin, WorthService worths, Scheduler scheduler) {
        this.plugin = plugin;
        this.worths = worths;
        this.scheduler = scheduler;
    }

    public void reload() {
        var config = plugin.getConfig();
        this.settings = new Settings(
                config.getString("settings.currency-symbol", "$"),
                config.getString("settings.lore-message", DEFAULT_SELL),
                config.getString("settings.lore-buy-message", DEFAULT_BUY),
                config.getString("settings.lore-unpriced-message", DEFAULT_UNPRICED),
                config.getString("settings.number-format", "#,##0.##"),
                config.getBoolean("settings.show-unpriced", true));
    }

    /** True if the material has a price, so its real items should carry the lore. */
    public boolean isCandidate(Material material) {
        return worths.hasEntry(material);
    }

    /** True if outgoing packets should be checked for this material. */
    public boolean wantsPacketLore(Material material) {
        return !material.isAir() && (settings.showUnpriced() || worths.hasEntry(material));
    }

    /** Server-side use: only items that have a price are changed. */
    public ItemStack apply(ItemStack item) {
        return apply(item, false);
    }

    public ItemStack apply(ItemStack item, boolean includeUnpriced) {
        if (item == null || item.getType().isAir()) return item;

        Settings current = settings;
        boolean candidate = worths.hasEntry(item.getType());
        boolean wantUnpriced = includeUnpriced && current.showUnpriced();
        if (!candidate && !wantUnpriced && !item.hasItemMeta()) return item;

        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        boolean marked = pdc.has(WORTH_KEY, PersistentDataType.DOUBLE);
        if (!candidate && !marked && !wantUnpriced) return item;

        Price price = candidate ? worths.lookup(item.getType(), meta) : null;
        List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();

        if (price == null) {
            boolean changed = false;

            // The item used to have a price but no longer does: remove everything we added.
            if (marked) {
                removeOurLines(lore, pdc);
                pdc.remove(WORTH_KEY);
                pdc.remove(SIG_KEY);
                pdc.remove(LINE_KEY);
                pdc.remove(DESC_KEY);
                changed = true;
            }

            if (wantUnpriced) {
                Component line = renderUnpriced(current);
                String plain = PLAIN.serialize(line);
                boolean alreadyThere = lore.stream().anyMatch(existing -> PLAIN.serialize(existing).equals(plain));
                if (!alreadyThere) {
                    lore.add(0, line);
                    changed = true;
                }
            }

            if (!changed) return item;
            meta.lore(lore.isEmpty() ? null : lore);
            return withMeta(item, meta);
        }

        String description = worths.description(item.getType());
        String signature = Integer.toHexString(Objects.hash(
                price.kind(), current.template(price.kind()), current.symbol(), current.pattern(),
                price.amount(), description));
        if (signature.equals(pdc.get(SIG_KEY, PersistentDataType.STRING))) return item;

        if (marked) removeOurLines(lore, pdc);

        Component line = render(current, price);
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

        pdc.set(WORTH_KEY, PersistentDataType.DOUBLE, price.amount());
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

    private static Component render(Settings settings, Price price) {
        String text = settings.template(price.kind())
                .replace("{currency-symbol}", MM.escapeTags(settings.symbol()))
                .replace("{symbol}", MM.escapeTags(settings.symbol()))
                .replace("{worth}", format(settings.pattern(), price.amount()));
        return MM.deserialize(text).decoration(TextDecoration.ITALIC, false);
    }

    private static Component renderUnpriced(Settings settings) {
        return MM.deserialize(settings.unpricedTemplate()).decoration(TextDecoration.ITALIC, false);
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

    /** Re-checks every slot of the player's inventory and persists the worth lore on priced items. */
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
