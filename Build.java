package dev.personalworker;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** The "plan, show, ask, build" part of building. */
final class Build {
    private Build() {
    }

    static final class Pending {
        String design;
        int tier;
        String wood;
        Location origin;
        int rot;
        Blueprint bp;
    }

    private static int tierInt(String s) {
        String t = s.toLowerCase(Locale.ROOT);
        return switch (t) {
            case "1", "small" -> 1;
            case "2", "medium" -> 2;
            case "3", "large" -> 3;
            case "4", "mega" -> 4;
            default -> -1;
        };
    }

    static int parseTier(String s) {
        return tierInt(s);
    }

    static List<String> allDesigns(PersonalWorkerPlugin plugin) {
        List<String> out = new ArrayList<>(Blueprint.DESIGNS);
        java.io.File dir = new java.io.File(plugin.getDataFolder(), "blueprints");
        java.io.File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files != null) {
            for (java.io.File f : files) {
                out.add(f.getName().replaceFirst("\\.yml$", ""));
            }
        }
        return out;
    }

    /** Makes the plan and shows it to the owner. Nothing is built until /worker build confirm. */
    static void prepare(Player p, Worker w, String design, int tier, String wood) {
        PersonalWorkerPlugin plugin = w.plugin();
        Messages msg = plugin.messages();
        String wd = wood == null || wood.isBlank() ? plugin.getConfig().getString("building.wood-type", "OAK") : wood;
        Blueprint bp = BuildTask.blueprintFor(plugin, design, tier, wd);
        if (bp == null) {
            msg.send(p, "build-unknown", "design", design, "list", String.join(", ", allDesigns(plugin)));
            return;
        }
        ConfigurationSection lim = plugin.getConfig().getConfigurationSection("building.tiers." + tier);
        int maxW = lim == null ? 130 : lim.getInt("max-width", 130);
        int maxH = lim == null ? 100 : lim.getInt("max-height", 100);
        int maxBlocks = lim == null ? 250000 : lim.getInt("max-blocks", 250000);
        if (Math.max(bp.sx, bp.sz) > maxW || bp.sy > maxH || bp.count() > maxBlocks) {
            msg.send(p, "build-too-big", "tier", tier, "w", maxW, "h", maxH, "blocks", maxBlocks);
            return;
        }
        float yaw = ((p.getLocation().getYaw() % 360) + 360) % 360;
        int fx = 0;
        int fz = 0;
        if (yaw >= 315 || yaw < 45) {
            fz = 1;      // looking south
        } else if (yaw < 135) {
            fx = -1;     // west
        } else if (yaw < 225) {
            fz = -1;     // north
        } else {
            fx = 1;      // east
        }
        int rot;
        if (fx == 0 && fz < 0) {
            rot = 2;
        } else if (fx == 0) {
            rot = 0;
        } else if (fx > 0) {
            rot = 3;
        } else {
            rot = 1;
        }
        int[] size = BuildTask.rotatedSize(bp, rot);
        Location pl = p.getLocation();
        int px = pl.getBlockX();
        int pz = pl.getBlockZ();
        int minX = fx > 0 ? px + 3 : fx < 0 ? px - 3 - (size[0] - 1) : px - size[0] / 2;
        int minZ = fz > 0 ? pz + 3 : fz < 0 ? pz - 3 - (size[1] - 1) : pz - size[1] / 2;
        Location origin = new Location(pl.getWorld(), minX, pl.getBlockY() - 1, minZ);

        // can the owner build here? (asks protection plugins at the corners)
        int[][] pts = {{0, 0}, {size[0] - 1, 0}, {0, size[1] - 1}, {size[0] - 1, size[1] - 1}, {size[0] / 2, size[1] / 2}};
        for (int[] pt : pts) {
            if (!plugin.protection().canBuildAt(p, pl.getWorld().getBlockAt(minX + pt[0], origin.getBlockY() + 1, minZ + pt[1]))) {
                msg.send(p, "build-protected");
                return;
            }
        }
        List<BuildTask.Cell> cells = BuildTask.createCells(plugin, bp, origin, rot);
        Map<Material, Integer> needs = new EnumMap<>(Material.class);
        for (BuildTask.Cell c : cells) {
            if (!BuildTask.isDone(pl.getWorld(), c)) {
                BuildTask.addNeed(needs, c);
            }
        }
        Pending pd = new Pending();
        pd.design = design.toLowerCase(Locale.ROOT);
        pd.tier = tier;
        pd.wood = wd;
        pd.origin = origin;
        pd.rot = rot;
        pd.bp = bp;
        w.pending = pd;

        msg.send(p, "build-plan", "design", pd.design, "tier", tier, "w", size[0], "h", bp.sy, "d", size[1],
                "blocks", cells.size());
        List<Map.Entry<Material, Integer>> sorted = new ArrayList<>(needs.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        int shown = 0;
        for (Map.Entry<Material, Integer> e : sorted) {
            if (shown++ >= 8) {
                break;
            }
            int have = w.count(e.getKey());
            msg.sendPlain(p, "build-material", "item", Recipes.pretty(e.getKey()), "need", e.getValue(), "have", have);
        }
        msg.send(p, "build-ask");
        preview(p, pd, size);
    }

    static void preview(Player p, Pending pd, int[] size) {
        final int[] sz = size != null ? size : BuildTask.rotatedSize(pd.bp, pd.rot);
        new BukkitRunnable() {
            int runs = 0;

            @Override
            public void run() {
                if (!p.isOnline() || runs++ > 30) {
                    cancel();
                    return;
                }
                double y = pd.origin.getBlockY() + 1.2;
                for (int i = 0; i < sz[0]; i++) {
                    spawn(p, pd.origin.getBlockX() + i + 0.5, y, pd.origin.getBlockZ() + 0.5);
                    spawn(p, pd.origin.getBlockX() + i + 0.5, y, pd.origin.getBlockZ() + sz[1] - 0.5);
                }
                for (int i = 0; i < sz[1]; i++) {
                    spawn(p, pd.origin.getBlockX() + 0.5, y, pd.origin.getBlockZ() + i + 0.5);
                    spawn(p, pd.origin.getBlockX() + sz[0] - 0.5, y, pd.origin.getBlockZ() + i + 0.5);
                }
                for (int h = 0; h < Math.min(pd.bp.sy, 40); h += 2) {
                    spawn(p, pd.origin.getBlockX() + 0.5, y + h, pd.origin.getBlockZ() + 0.5);
                    spawn(p, pd.origin.getBlockX() + sz[0] - 0.5, y + h, pd.origin.getBlockZ() + 0.5);
                    spawn(p, pd.origin.getBlockX() + 0.5, y + h, pd.origin.getBlockZ() + sz[1] - 0.5);
                    spawn(p, pd.origin.getBlockX() + sz[0] - 0.5, y + h, pd.origin.getBlockZ() + sz[1] - 0.5);
                }
            }
        }.runTaskTimer(p.getServer().getPluginManager().getPlugin("PersonalWorker"), 0L, 10L);
    }

    private static void spawn(Player p, double x, double y, double z) {
        p.spawnParticle(Particle.END_ROD, new Location(p.getWorld(), x, y, z), 1, 0, 0, 0, 0);
    }

    static void confirm(Player p, Worker w) {
        Messages msg = w.plugin().messages();
        Pending pd = w.pending;
        if (pd == null) {
            msg.send(p, "build-nothing");
            return;
        }
        BuildTask t = new BuildTask(pd.design, pd.tier, pd.wood, pd.origin, pd.rot);
        if (!w.addTask(t, false)) {
            msg.send(p, "task-queue-full", "max", w.plugin().getConfig().getInt("limits.max-tasks", 10));
            return;
        }
        w.pending = null;
        msg.send(p, "task-added", "task", t.describe(), "pos", w.tasks.indexOf(t) + 1);
    }

    static void cancelPending(Player p, Worker w) {
        w.pending = null;
        w.plugin().messages().send(p, "build-cancelled");
    }
}
