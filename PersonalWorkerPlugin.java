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
    private Combat combat;
    private Panel panel;
    private AiClient ai;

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
        combat = new Combat(this);
        panel = new Panel(this);
        ai = new AiClient(this);
        copyExampleBlueprint();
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
        panel.start();
        getLogger().info("PersonalWorker enabled.");
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.stop();
        }
        if (panel != null) {
            panel.stop();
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

    Combat combat() {
        return combat;
    }

    Panel panel() {
        return panel;
    }

    /** One sentence from the owner: the free AI (if turned on) or the built-in understanding. */
    void say(Player p, Worker w, String text) {
        Runnable builtIn = () -> TextInterpreter.handle(this, p, w, text);
        if (ai.enabled()) {
            ai.interpret(p, w, text, builtIn);
        } else {
            builtIn.run();
        }
    }

    private void copyExampleBlueprint() {
        java.io.File dir = new java.io.File(getDataFolder(), "blueprints");
        if (dir.exists()) {
            return;
        }
        dir.mkdirs();
        try (java.io.InputStream in = getResource("example-hut.yml")) {
            if (in != null) {
                java.nio.file.Files.copy(in, new java.io.File(dir, "example-hut.yml").toPath());
            }
        } catch (java.io.IOException ex) {
            getLogger().warning("Could not write the example blueprint: " + ex.getMessage());
        }
    }
}
