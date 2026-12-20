package dev.personalworker;

import net.citizensnpcs.api.CitizensAPI;
import net.citizensnpcs.api.npc.MemoryNPCDataStore;
import net.citizensnpcs.api.npc.NPCRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/** Owns all workers: loading, saving, spawning and the main tick loop. */
final class WorkerManager {
    private final PersonalWorkerPlugin plugin;
    private final WorkerStore store;
    private final Map<UUID, Worker> workers = new LinkedHashMap<>();
    private final Map<UUID, Long> lastError = new HashMap<>();
    private NPCRegistry registry;
    private BukkitTask tickTask;
    private BukkitTask saveTask;
    private int tickInterval = 5;

    WorkerManager(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
        this.store = new WorkerStore(plugin);
    }

    NPCRegistry registry() {
        return registry;
    }

    void start() {
        // A private, memory-only registry: Citizens never saves our NPCs. All data lives in our own files.
        registry = CitizensAPI.createAnonymousNPCRegistry(new MemoryNPCDataStore());
        for (Worker w : store.loadAll()) {
            workers.put(w.owner, w);
        }
        plugin.getLogger().info("Loaded " + workers.size() + " worker(s).");
        for (Player p : Bukkit.getOnlinePlayers()) {
            onJoin(p);
        }
        tickInterval = Math.max(1, plugin.getConfig().getInt("performance.tick-interval", 5));
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, tickInterval);
        long save = Math.max(200L, plugin.getConfig().getLong("autosave-seconds", 60) * 20L);
        saveTask = Bukkit.getScheduler().runTaskTimer(plugin, this::saveAll, save, save);
    }

    void stop() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        if (saveTask != null) {
            saveTask.cancel();
        }
        for (Worker w : workers.values()) {
            w.despawn();
            w.wantSpawned = false;
        }
        saveAll();
        plugin.keeper().releaseAll();
        if (registry != null) {
            registry.deregisterAll();
        }
    }

    void saveAll() {
        for (Worker w : workers.values()) {
            store.save(w);
        }
    }

    private void tick() {
        for (Worker w : new ArrayList<>(workers.values())) {
            try {
                w.tick(tickInterval);
            } catch (Exception ex) {
                long now = System.currentTimeMillis();
                Long last = lastError.get(w.owner);
                if (last == null || now - last > 60_000L) {
                    lastError.put(w.owner, now);
                    plugin.getLogger().log(Level.WARNING, "Error while ticking the worker of " + w.ownerName, ex);
                }
            }
        }
    }

    Worker get(UUID owner) {
        return workers.get(owner);
    }

    Collection<Worker> all() {
        return workers.values();
    }

    int count() {
        return workers.size();
    }

    Worker byOwnerName(String name) {
        for (Worker w : workers.values()) {
            if (w.ownerName.equalsIgnoreCase(name)) {
                return w;
            }
        }
        return null;
    }

    Worker workerOf(Entity e) {
        for (Worker w : workers.values()) {
            if (w.ownsEntity(e)) {
                return w;
            }
        }
        return null;
    }

    boolean isWorkerEntity(Entity e) {
        return workerOf(e) != null;
    }

    Worker create(Player p) {
        Worker w = new Worker(plugin, p.getUniqueId(), p.getName());
        w.dock = p.getLocation().clone();
        w.wantSpawned = true;
        workers.put(p.getUniqueId(), w);
        w.spawn(p.getLocation());
        store.save(w);
        return w;
    }

    void remove(Worker w) {
        w.despawn();
        w.dropEverything();
        w.destroy();
        w.wantSpawned = false;
        workers.remove(w.owner);
        store.delete(w.owner);
    }

    void onJoin(Player p) {
        Worker w = workers.get(p.getUniqueId());
        if (w == null) {
            return;
        }
        w.ownerName = p.getName();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            w.wantSpawned = true;
            Location last = w.lastLocation;
            Location where = p.getLocation();
            boolean working = w.activeTask() != null;
            if (last != null && LocUtil.sameWorld(last, where)
                    && (working || last.distanceSquared(where) <= 48.0 * 48.0)) {
                where = last;
            }
            if (!w.spawn(where)) {
                plugin.getLogger().warning("Could not spawn the worker of " + p.getName() + " yet; will retry.");
            }
        }, 20L);
    }

    void onQuit(Player p) {
        Worker w = workers.get(p.getUniqueId());
        if (w == null) {
            return;
        }
        w.despawn();
        w.wantSpawned = false;
        plugin.panel().hide(p);
        store.save(w);
    }
}
