package com.jolly.hoverworth.commands;

import com.jolly.hoverworth.HoverWorth;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * /hoverworth [reload|info] and the older /hwreload.
 */
public final class HoverWorthCommand implements TabExecutor {
    private static final String PERMISSION = "hoverworth.reload";

    private final HoverWorth plugin;

    public HoverWorthCommand(HoverWorth plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission(PERMISSION)) {
            plugin.messages().send(sender, "no-permission");
            return true;
        }

        boolean legacy = command.getName().equalsIgnoreCase("hwreload");
        String sub = legacy ? "reload" : (args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "info");

        switch (sub) {
            case "reload" -> {
                plugin.reloadAll();
                plugin.messages().send(sender, "reload-success", Map.of(
                        "items", String.valueOf(plugin.worths().shopCount() + plugin.worths().manualCount())));
            }
            case "info" -> plugin.messages().send(sender, "info", Map.of(
                    "version", plugin.getPluginMeta().getVersion(),
                    "integration", plugin.integrationName(),
                    "shop_items", String.valueOf(plugin.worths().shopCount()),
                    "manual_items", String.valueOf(plugin.worths().manualCount())));
            default -> plugin.messages().send(sender, "usage", Map.of("label", label));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && sender.hasPermission(PERMISSION) && !command.getName().equalsIgnoreCase("hwreload")) {
            String typed = args[0].toLowerCase(Locale.ROOT);
            return List.of("reload", "info").stream().filter(s -> s.startsWith(typed)).toList();
        }
        return List.of();
    }
}
