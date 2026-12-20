package dev.personalworker;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.util.Locale;

/** Watches the server's tick time and tells workers to slow down or pause when it lags. */
final class PerformanceMonitor {
    enum Level { NORMAL, SLOW, PAUSED }

    private final PersonalWorkerPlugin plugin;
    private Level level = Level.NORMAL;
    private BukkitTask task;

    PerformanceMonitor(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::update, 100L, 40L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void update() {
        FileConfiguration c = plugin.getConfig();
        String mode = c.getString("performance.mode", "normal").toLowerCase(Locale.ROOT);
        switch (mode) {
            case "normal" -> level = Level.NORMAL;
            case "slow" -> level = Level.SLOW;
            case "paused" -> level = Level.PAUSED;
            default -> auto(c);
        }
    }

    private void auto(FileConfiguration c) {
        double mspt = Bukkit.getAverageTickTime();
        double slow = c.getDouble("performance.slow-mspt", 35);
        double pause = c.getDouble("performance.pause-mspt", 48);
        double recover = c.getDouble("performance.recover-mspt", 30);
        switch (level) {
            case NORMAL -> {
                if (mspt > pause) {
                    level = Level.PAUSED;
                } else if (mspt > slow) {
                    level = Level.SLOW;
                }
            }
            case SLOW -> {
                if (mspt > pause) {
                    level = Level.PAUSED;
                } else if (mspt < recover) {
                    level = Level.NORMAL;
                }
            }
            case PAUSED -> {
                if (mspt < slow) {
                    level = Level.SLOW;
                }
            }
        }
    }

    /** 1.0 = full speed, 0.5 = slowed down, 0 = paused. */
    double factor() {
        return switch (level) {
            case NORMAL -> 1.0;
            case SLOW -> 0.5;
            case PAUSED -> 0.0;
        };
    }

    String label() {
        return switch (level) {
            case NORMAL -> "normal";
            case SLOW -> "slowed (server is busy)";
            case PAUSED -> "paused (server is lagging)";
        };
    }
}
