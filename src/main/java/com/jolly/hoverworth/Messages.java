package com.jolly.hoverworth;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Loads messages.yml. Missing keys fall back to the defaults bundled in the jar,
 * so updating the plugin never leaves a message blank.
 */
public final class Messages {
    private final HoverWorth plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private volatile YamlConfiguration messages = new YamlConfiguration();

    public Messages(HoverWorth plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        File file = new File(plugin.getDataFolder(), "messages.yml");
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }

        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        try (InputStream in = plugin.getResource("messages.yml")) {
            if (in != null) {
                yaml.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read the default messages.yml: " + e.getMessage());
        }
        this.messages = yaml;
    }

    public Component get(String key, Map<String, String> placeholders) {
        YamlConfiguration current = messages;
        String raw = current.getString(key, "<red>Missing message: " + key);
        raw = raw.replace("{prefix}", current.getString("prefix", ""));
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            raw = raw.replace("{" + entry.getKey() + "}", mm.escapeTags(entry.getValue()));
        }
        return mm.deserialize(raw);
    }

    public void send(CommandSender sender, String key, Map<String, String> placeholders) {
        sender.sendMessage(get(key, placeholders));
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, Map.of());
    }
}
