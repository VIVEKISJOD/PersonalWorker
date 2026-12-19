package dev.personalworker;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

/** Small helpers for saving, loading and printing locations. */
final class LocUtil {
    private LocUtil() {
    }

    static void write(ConfigurationSection root, String path, Location l) {
        if (l == null || l.getWorld() == null) {
            root.set(path, null);
            return;
        }
        ConfigurationSection s = root.createSection(path);
        s.set("world", l.getWorld().getName());
        s.set("x", l.getX());
        s.set("y", l.getY());
        s.set("z", l.getZ());
        s.set("yaw", (double) l.getYaw());
        s.set("pitch", (double) l.getPitch());
    }

    static Location read(ConfigurationSection root, String path) {
        ConfigurationSection s = root.getConfigurationSection(path);
        if (s == null) {
            return null;
        }
        World w = Bukkit.getWorld(s.getString("world", ""));
        if (w == null) {
            return null;
        }
        return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"),
                (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
    }

    static String fmt(Location l) {
        if (l == null || l.getWorld() == null) {
            return "not set";
        }
        return l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ();
    }

    static boolean sameWorld(Location a, Location b) {
        return a != null && b != null && a.getWorld() != null && a.getWorld().equals(b.getWorld());
    }
}
