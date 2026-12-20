package dev.personalworker;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

/** Saves and loads workers as one YAML file each in plugins/PersonalWorker/workers/. */
final class WorkerStore {
    private final PersonalWorkerPlugin plugin;
    private final File dir;

    WorkerStore(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "workers");
    }

    List<Worker> loadAll() {
        List<Worker> out = new ArrayList<>();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".yml"));
        if (files == null) {
            return out;
        }
        for (File f : files) {
            try {
                Worker w = load(f);
                if (w != null) {
                    out.add(w);
                }
            } catch (Exception ex) {
                plugin.getLogger().log(Level.SEVERE, "Could not load " + f.getName()
                        + ". It was renamed to .corrupt so nothing is overwritten.", ex);
                File bad = new File(dir, f.getName() + ".corrupt");
                if (!f.renameTo(bad)) {
                    plugin.getLogger().warning("Could not rename " + f.getName());
                }
            }
        }
        return out;
    }

    private Worker load(File f) {
        String base = f.getName().substring(0, f.getName().length() - 4);
        UUID owner = UUID.fromString(base);
        YamlConfiguration yc = YamlConfiguration.loadConfiguration(f);
        Worker w = new Worker(plugin, owner, yc.getString("owner-name", "Player"));
        w.skin = yc.getString("skin", "");
        w.xp = yc.getInt("xp", 0);
        try {
            w.mode = Worker.Mode.valueOf(yc.getString("mode", "IDLE").toUpperCase());
        } catch (IllegalArgumentException ex) {
            w.mode = Worker.Mode.IDLE;
        }
        w.dock = LocUtil.read(yc, "dock");
        w.storage = LocUtil.read(yc, "storage");
        w.lastLocation = LocUtil.read(yc, "last-location");
        w.gotoLocation = LocUtil.read(yc, "goto");
        w.guardPost = LocUtil.read(yc, "guard-post");
        w.panel = yc.getBoolean("panel", true);
        CombatMode cm = CombatMode.parse(yc.getString("combat", "passive"));
        w.combat = cm == null ? CombatMode.PASSIVE : cm;

        List<?> inv = yc.getList("inventory");
        if (inv != null) {
            for (int i = 0; i < inv.size() && i < w.backpack().getSize(); i++) {
                if (inv.get(i) instanceof ItemStack it) {
                    w.backpack().setItem(i, it);
                }
            }
        }
        ConfigurationSection ts = yc.getConfigurationSection("tasks");
        if (ts != null) {
            for (String key : ts.getKeys(false)) {
                ConfigurationSection s = ts.getConfigurationSection(key);
                if (s == null) {
                    continue;
                }
                Task t = Task.load(s);
                if (t != null) {
                    w.tasks.add(t);
                }
            }
        }
        return w;
    }

    void save(Worker w) {
        try {
            if (!dir.exists() && !dir.mkdirs()) {
                plugin.getLogger().warning("Could not create " + dir);
                return;
            }
            YamlConfiguration yc = new YamlConfiguration();
            yc.set("format", 1);
            yc.set("owner-name", w.ownerName);
            yc.set("skin", w.skin);
            yc.set("xp", w.xp);
            yc.set("mode", w.mode.name());
            LocUtil.write(yc, "dock", w.dock);
            LocUtil.write(yc, "storage", w.storage);
            LocUtil.write(yc, "last-location", w.lastLocation);
            LocUtil.write(yc, "goto", w.gotoLocation);
            LocUtil.write(yc, "guard-post", w.guardPost);
            yc.set("panel", w.panel);
            yc.set("combat", w.combat.name().toLowerCase());
            yc.set("inventory", Arrays.asList(w.backpack().getContents()));
            ConfigurationSection ts = yc.createSection("tasks");
            int i = 0;
            for (Task t : w.tasks) {
                t.save(ts.createSection(String.format("%03d", i++)));
            }

            File target = new File(dir, w.owner + ".yml");
            File tmp = new File(dir, w.owner + ".yml.tmp");
            yc.save(tmp);
            if (target.exists()) {
                Files.copy(target.toPath(), new File(dir, w.owner + ".yml.bak").toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not save worker of " + w.ownerName, ex);
        }
    }

    void delete(UUID owner) {
        new File(dir, owner + ".yml").delete();
        new File(dir, owner + ".yml.bak").delete();
        new File(dir, owner + ".yml.tmp").delete();
    }
}
