package com.jolly.hoverworth;

import org.bukkit.plugin.java.JavaPlugin;

/**
 * Small scheduling helper. Uses Paper's global region scheduler, which runs on
 * the main thread on Paper and on the global region on Folia.
 */
public final class Scheduler {
    private final JavaPlugin plugin;

    public Scheduler(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void runLater(Runnable task, long delayTicks) {
        long delay = Math.max(1L, delayTicks);
        plugin.getServer().getGlobalRegionScheduler().runDelayed(plugin, scheduled -> task.run(), delay);
    }
}
