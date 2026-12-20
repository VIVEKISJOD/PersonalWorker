package dev.personalworker;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Keeps the chunks around a far-away working worker loaded, with a hard limit on the total.
 * Tickets are released as soon as the worker is near its owner again or stops working.
 */
final class ChunkKeeper {
    private static final class Held {
        World world;
        final Set<Long> keys = new HashSet<>();
        long centre = Long.MIN_VALUE;
    }

    private final PersonalWorkerPlugin plugin;
    private final Map<UUID, Held> held = new HashMap<>();
    /** world id -> chunk key -> how many workers need it (so one worker can't release another's chunk). */
    private final Map<UUID, Map<Long, Integer>> refs = new HashMap<>();
    private int total;

    ChunkKeeper(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    private static long key(int x, int z) {
        return (x & 0xFFFFFFFFL) | ((long) z << 32);
    }

    private static int keyX(long k) {
        return (int) k;
    }

    private static int keyZ(long k) {
        return (int) (k >> 32);
    }

    int total() {
        return total;
    }

    /** Returns false if the worker needs chunks but the limit is reached. */
    boolean update(Worker w, Location loc, boolean needed) {
        if (!needed || loc == null || loc.getWorld() == null) {
            release(w);
            return true;
        }
        Held h = held.computeIfAbsent(w.owner, k -> new Held());
        World world = loc.getWorld();
        if (h.world != null && !h.world.equals(world)) {
            removeAll(h);
        }
        h.world = world;
        int cx = loc.getBlockX() >> 4;
        int cz = loc.getBlockZ() >> 4;
        long centre = key(cx, cz);
        if (centre == h.centre) {
            return true;
        }
        int r = Math.max(1, Math.min(4, plugin.getConfig().getInt("chunks.radius", 2)));
        int max = plugin.getConfig().getInt("chunks.max-total", 100);
        Set<Long> want = new HashSet<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                want.add(key(cx + dx, cz + dz));
            }
        }
        Iterator<Long> it = h.keys.iterator();
        while (it.hasNext()) {
            long k = it.next();
            if (!want.contains(k)) {
                unref(world, k);
                it.remove();
                total--;
            }
        }
        boolean ok = true;
        for (long k : want) {
            if (h.keys.contains(k)) {
                continue;
            }
            if (total >= max) {
                ok = false;
                continue;
            }
            ref(world, k);
            h.keys.add(k);
            total++;
        }
        h.centre = ok ? centre : Long.MIN_VALUE;
        return ok;
    }

    private void ref(World world, long k) {
        Map<Long, Integer> m = refs.computeIfAbsent(world.getUID(), u -> new HashMap<>());
        int n = m.merge(k, 1, Integer::sum);
        if (n == 1) {
            world.addPluginChunkTicket(keyX(k), keyZ(k), plugin);
        }
    }

    private void unref(World world, long k) {
        Map<Long, Integer> m = refs.get(world.getUID());
        if (m == null) {
            return;
        }
        Integer n = m.get(k);
        if (n == null) {
            return;
        }
        if (n <= 1) {
            m.remove(k);
            world.removePluginChunkTicket(keyX(k), keyZ(k), plugin);
        } else {
            m.put(k, n - 1);
        }
    }

    private void removeAll(Held h) {
        if (h.world != null) {
            for (long k : h.keys) {
                unref(h.world, k);
                total--;
            }
        }
        h.keys.clear();
        h.centre = Long.MIN_VALUE;
    }

    void release(Worker w) {
        Held h = held.remove(w.owner);
        if (h != null) {
            removeAll(h);
        }
    }

    void releaseAll() {
        for (Held h : new java.util.ArrayList<>(held.values())) {
            removeAll(h);
        }
        held.clear();
        refs.clear();
        total = 0;
    }
}
