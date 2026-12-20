package dev.personalworker;

import net.citizensnpcs.api.CitizensAPI;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** PersonalWorker - Phase 1. */
public final class PersonalWorkerPlugin extends JavaPlugin {
    private Messages messages;
    private WorkerManager manager;
    private PerformanceMonitor performance;
    private Protection protection;
    private Laptop laptop;
    private Gui gui;
    private ChunkKeeper keeper;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        messages = new Messages(this);
        messages.load();

        if (!CitizensAPI.hasImplementation()) {
            getLogger().severe("Citizens is not ready. PersonalWorker needs the Citizens plugin. Disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        laptop = new Laptop(this);
        protection = new Protection(this);
        performance = new PerformanceMonitor(this);
        gui = new Gui(this);
        keeper = new ChunkKeeper(this);
        manager = new WorkerManager(this);

        getServer().getPluginManager().registerEvents(new WorkerListener(this), this);
        getServer().getPluginManager().registerEvents(new GuiListener(this), this);

        PluginCommand cmd = getCommand("worker");
        if (cmd != null) {
            WorkerCommand wc = new WorkerCommand(this);
            cmd.setExecutor(wc);
            cmd.setTabCompleter(wc);
        }

        performance.start();
        manager.start();
        getLogger().info("PersonalWorker enabled.");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.stop();
        }
        if (keeper != null) {
            keeper.releaseAll();
        }
        if (performance != null) {
            performance.stop();
        }
    }

    void reload() {
        reloadConfig();
        messages.load();
    }

    boolean canControl(Player p, Worker w) {
        return p.getUniqueId().equals(w.owner) || p.hasPermission("personalworker.admin");
    }

    Messages messages() {
        return messages;
    }

    WorkerManager manager() {
        return manager;
    }

    PerformanceMonitor performance() {
        return performance;
    }

    Protection protection() {
        return protection;
    }

    Laptop laptop() {
        return laptop;
    }

    Gui gui() {
        return gui;
    }

    ChunkKeeper keeper() {
        return keeper;
    }
}
