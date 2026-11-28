package com.jolly.hoverworth;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Scheduling helper that works on both Paper and Folia.
 */
public final class Scheduler {
    private final JavaPlugin plugin;

    public Scheduler(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /** Runs on the global region (the main thread on Paper). */
    public void runLater(Runnable task, long delayTicks) {
        if (!plugin.isEnabled()) return;
        plugin.getServer().getGlobalRegionScheduler()
                .runDelayed(plugin, scheduled -> task.run(), Math.max(1L, delayTicks));
    }

    /**
     * Runs on the thread that owns the player. {@code retired} runs instead if the player
     * is removed before the task could run.
     */
    public void runForPlayer(Player player, Runnable task, Runnable retired, long delayTicks) {
        if (!plugin.isEnabled()) return;
        player.getScheduler().runDelayed(plugin, scheduled -> task.run(), retired, Math.max(1L, delayTicks));
    }
}
