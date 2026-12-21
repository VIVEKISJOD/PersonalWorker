package dev.personalworker;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * "Collect N of a resource". The worker finds real blocks nearby (exploring further if there are none),
 * walks to them, mines them one by one, keeps the drops in its backpack and delivers to the dock chest.
 */
final class CollectTask extends Task {
    private enum Phase { FIND, MOVE, MINE, DELIVER, EXPLORE, DIG }

    final Resource resource;
    final int amount;
    int goal = -1;
    int collected;
    boolean started;
    /** true = collect exactly 'amount' more, ignoring what is already in the backpack (used inside bigger tasks). */
    boolean absolute;

    // temporary state (not saved)
    private Phase phase = Phase.FIND;
    private final ArrayDeque<Block> candidates = new ArrayDeque<>();
    private final Map<Long, Long> blacklist = new HashMap<>();
    private Block target;
    private Location stand;
    private int moveWaited;
    private int nextCheck = 20;
    private int moveRetries;
    private double mineProgress;
    private int deniedCount;
    // exploring
    private double exploreAngle = Double.NaN;
    private Location exploreTarget;
    private Location anchor;
    private int exploreFails;
    private int chunkWait;
    private boolean exploreAnnounced;
    private final StuckDetector stuck = new StuckDetector();
    // digging for ores
    private boolean digMode;
    private boolean tunnelTarget;
    private int digDx;
    private int digDz;
    private int digTargetY;
    private int digTunnel;
    private int digTurns;
    private Location digGoal;
    // making its own pickaxe
    private MakeTask toolChild;

    CollectTask(Resource resource, int amount) {
        this.resource = resource;
        this.amount = amount;
    }

    static CollectTask load(ConfigurationSection s) {
        Resource r = Resource.parse(s.getString("resource", ""));
        if (r == null) {
            return null;
        }
        CollectTask t = new CollectTask(r, Math.max(1, s.getInt("amount", 1)));
        t.goal = s.getInt("goal", -1);
        t.collected = s.getInt("collected", 0);
        t.started = s.getBoolean("started", false);
        t.paused = s.getBoolean("paused", false);
        t.pauseReason = s.getString("pause-reason", "");
        return t;
    }

    @Override
    void save(ConfigurationSection s) {
        s.set("type", "collect");
        s.set("resource", resource.key);
        s.set("amount", amount);
        s.set("goal", goal);
        s.set("collected", collected);
        s.set("started", started);
        s.set("paused", paused);
        s.set("pause-reason", pauseReason);
    }

    @Override
    String describe() {
        return "Collect " + amount + " " + resource.display;
    }

    @Override
    String progress() {
        return started ? collected + "/" + goal : "not started";
    }

    @Override
    Material icon() {
        return resource.iconMaterial();
    }

    @Override
    void reset() {
        phase = Phase.FIND;
        candidates.clear();
        blacklist.clear();
        target = null;
        stand = null;
        moveWaited = 0;
        nextCheck = 20;
        moveRetries = 0;
        mineProgress = 0;
        deniedCount = 0;
        exploreAngle = Double.NaN;
        exploreTarget = null;
        anchor = null;
        exploreFails = 0;
        chunkWait = 0;
        exploreAnnounced = false;
        stuck.reset();
        digMode = false;
        tunnelTarget = false;
        digDx = 0;
        digDz = 0;
        digTunnel = 0;
        digTurns = 0;
        digGoal = null;
        toolChild = null;
    }

    @Override
    void childFinished(Task c) {
        if (c == toolChild) {
            toolChild = null;
        }
    }

    // ------------------------------------------------------------------ main loop

    @Override
    void tick(Worker w, int interval, double work) {
        Messages msg = w.plugin().messages();

        if (!started) {
            if (absolute) {
                goal = amount;
            } else {
                int have = resource.count(w.backpack()) + w.storageCount(resource);
                goal = Math.max(0, amount - have);
            }
            started = true;
            w.markDirty();
            if (goal == 0) {
                w.finishTask(this, msg.raw("extra-already-have"));
                return;
            }
            if (parent == null) {
                w.notifyOwner("task-started", "task", describe());
            }
        }

        if (collected >= goal) {
            if (parent != null) {
                w.finishTask(this, "");
                return;
            }
            if (phase != Phase.DELIVER) {
                enterDeliver(w);
            }
            deliver(w, interval);
            return;
        }

        int slot = -1;
        if (phase != Phase.DELIVER) {
            slot = w.bestToolSlot(resource.tool);
            if (resource.toolRequired && slot < 0) {
                if (toolChild == null) {
                    Material tm = w.plugin().getConfig().getBoolean("tools.auto-craft", true) ? toolMaterial(w) : null;
                    if (tm == null) {
                        block(w, msg.raw("reason-need-tool", "tool", resource.tool.label));
                        return;
                    }
                    toolChild = new MakeTask(tm, 1);
                    toolChild.parent = this;
                    toolChild.backpackOnly = true;
                    w.notifyOwner("making-tool", "tool", Recipes.pretty(tm));
                }
                w.activity("Making my own " + resource.tool.label);
                toolChild.tick(w, interval, work);
                return;
            }
            toolChild = null;
            w.showTool(slot);
            if (w.backpack().firstEmpty() == -1) {
                w.dumpJunk(resource);
            }
            if (!w.hasRoomFor(resource)) {
                if (parent != null) {
                    block(w, msg.raw("reason-backpack-full"));
                    return;
                }
                enterDeliver(w);
            }
        }

        w.activity(switch (phase) {
            case FIND -> "Looking for " + resource.display;
            case MOVE -> "Walking to " + resource.display;
            case MINE -> "Mining " + resource.display;
            case DELIVER -> "Delivering to my chest";
            case EXPLORE -> "Exploring for " + resource.display;
            case DIG -> "Digging for " + resource.display;
        });
        switch (phase) {
            case FIND -> find(w);
            case MOVE -> move(w, interval);
            case MINE -> mine(w, work, slot);
            case DELIVER -> deliver(w, interval);
            case EXPLORE -> explore(w, interval);
            case DIG -> dig(w, interval, slot);
        }
    }

    private void block(Worker w, String reason) {
        w.blockTask(this, reason);
    }

    // ------------------------------------------------------------------ finding blocks

    private void find(Worker w) {
        Location me = w.location();
        if (me == null) {
            return;
        }
        if (candidates.isEmpty()) {
            scan(w, me);
            if (candidates.isEmpty()) {
                startExplore(w, me);
                return;
            }
        }
        while (!candidates.isEmpty()) {
            Block b = candidates.pollFirst();
            if (!resource.isBlockAt(b) || isBlacklisted(b)) {
                continue;
            }
            Location st = Nav.findStand(b, me, 2);
            if (st == null) {
                blacklist(w, b);
                continue;
            }
            target = b;
            stand = st;
            digMode = false;
            tunnelTarget = false;
            phase = Phase.MOVE;
            moveWaited = 0;
            nextCheck = 20;
            moveRetries = 0;
            w.navigateTo(st);
            return;
        }
    }

    private void scan(Worker w, Location me) {
        FileConfiguration c = w.plugin().getConfig();
        int r = c.getInt("mining.search-radius", 16);
        int h = c.getInt("mining.search-height", 10);
        int max = c.getInt("mining.max-candidates", 40);
        World world = me.getWorld();
        if (world == null) {
            return;
        }
        int cx = me.getBlockX();
        int cy = me.getBlockY();
        int cz = me.getBlockZ();
        int minY = Math.max(world.getMinHeight(), cy - h);
        int maxY = Math.min(world.getMaxHeight() - 1, cy + h);
        List<Block> found = new ArrayList<>();
        for (int x = cx - r; x <= cx + r; x++) {
            for (int z = cz - r; z <= cz + r; z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    if (resource.isBlock(world.getType(x, y, z))) {
                        Block b = world.getBlockAt(x, y, z);
                        if (resource.isBlockAt(b) && !isBlacklisted(b) && world.getWorldBorder().isInside(b.getLocation())) {
                            found.add(b);
                        }
                    }
                }
            }
        }
        found.sort(Comparator.comparingDouble((Block b) -> distSq(b, me)));
        for (int i = 0; i < found.size() && i < max; i++) {
            candidates.add(found.get(i));
        }
    }

    private static double distSq(Block b, Location me) {
        double dx = b.getX() + 0.5 - me.getX();
        double dy = b.getY() + 0.5 - me.getY();
        double dz = b.getZ() + 0.5 - me.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    // ------------------------------------------------------------------ exploring

    private void startExplore(Worker w, Location me) {
        FileConfiguration c = w.plugin().getConfig();
        Messages msg = w.plugin().messages();
        World world = me.getWorld();
        if (world == null || world.getEnvironment() != World.Environment.NORMAL) {
            block(w, msg.raw("reason-none-found", "resource", resource.display,
                    "radius", c.getInt("mining.search-radius", 16)));
            return;
        }
        if (resource == Resource.COBBLEGEN) {
            block(w, msg.raw("reason-none-found", "resource", resource.display,
                    "radius", c.getInt("mining.search-radius", 16)));
            return;
        }
        if (resource.digY() != -999 && c.getBoolean("dig.enabled", true)) {
            startDig(w, me);
            return;
        }
        if (!c.getBoolean("explore.enabled", true)) {
            block(w, msg.raw("reason-none-found", "resource", resource.display,
                    "radius", c.getInt("mining.search-radius", 16)));
            return;
        }
        if (Double.isNaN(exploreAngle)) {
            exploreAngle = ThreadLocalRandom.current().nextDouble() * Math.PI * 2;
        }
        if (anchor == null) {
            anchor = (w.dock != null && LocUtil.sameWorld(w.dock, me)) ? w.dock.clone() : me.clone();
        }
        phase = Phase.EXPLORE;
        exploreTarget = null;
        if (!exploreAnnounced) {
            exploreAnnounced = true;
            w.notifyOwner("exploring", "resource", resource.display);
        }
    }

    private void explore(Worker w, int interval) {
        Location me = w.location();
        if (me == null) {
            return;
        }
        w.wantChunks = true;
        FileConfiguration c = w.plugin().getConfig();
        Messages msg = w.plugin().messages();
        double max = c.getDouble("explore.max-distance", 300);
        if (anchor != null && LocUtil.sameWorld(anchor, me) && me.distanceSquared(anchor) > max * max) {
            block(w, msg.raw("reason-explore-limit", "resource", resource.display, "max", (int) max));
            return;
        }
        if (exploreFails >= c.getInt("explore.max-failures", 12)) {
            block(w, msg.raw("reason-explore-stuck", "resource", resource.display));
            return;
        }
        if (exploreTarget == null) {
            exploreTarget = pickExploreTarget(me, c);
            if (exploreTarget == null) {
                chunkWait += interval;
                if (chunkWait > 200) {
                    exploreFails++;
                    exploreAngle += 1.2;
                    chunkWait = 0;
                }
                return;
            }
            chunkWait = 0;
            moveWaited = 0;
            nextCheck = 20;
            moveRetries = 0;
            w.navigateTo(exploreTarget);
            return;
        }
        double dx = exploreTarget.getX() - me.getX();
        double dz = exploreTarget.getZ() - me.getZ();
        double dy = exploreTarget.getY() - me.getY();
        if (dx * dx + dz * dz <= 9 && Math.abs(dy) < 4) {
            exploreFails = 0;
            exploreTarget = null;
            w.stopMoving();
            w.progressed();
            candidates.clear();
            phase = Phase.FIND;
            return;
        }
        moveWaited += interval;
        int timeout = c.getInt("explore.step-timeout-seconds", 40) * 20;
        if (stuck.update(me, interval, 60)) {
            stuck.reset();
            if (c.getBoolean("explore.teleport-when-stuck", true)) {
                w.teleportTo(exploreTarget);
            } else {
                exploreStepFailed(w);
            }
            return;
        }
        if (moveWaited > timeout) {
            exploreStepFailed(w);
        } else if (moveWaited >= nextCheck && !w.isNavigating()) {
            if (moveRetries < 2) {
                moveRetries++;
                nextCheck = moveWaited + 20;
                w.navigateTo(exploreTarget);
            } else {
                exploreStepFailed(w);
            }
        }
    }

    private void exploreStepFailed(Worker w) {
        exploreFails++;
        double sign = ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
        exploreAngle += sign * (Math.PI / 2) * (0.5 + ThreadLocalRandom.current().nextDouble());
        exploreTarget = null;
        w.stopMoving();
    }

    /** A spot on the surface ahead of the worker, only inside chunks that are already loaded. */
    private Location pickExploreTarget(Location me, FileConfiguration c) {
        World world = me.getWorld();
        double step = c.getDouble("explore.step", 24);
        for (int tries = 0; tries < 6; tries++) {
            double a = exploreAngle + (ThreadLocalRandom.current().nextDouble() - 0.5) * 0.7 + tries * 0.5;
            int x = (int) Math.floor(me.getX() + Math.cos(a) * step);
            int z = (int) Math.floor(me.getZ() + Math.sin(a) * step);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                world.getChunkAtAsync(x >> 4, z >> 4, true); // ask the server to load it; try again next time
                continue;
            }
            if (!world.getWorldBorder().isInside(new Location(world, x, me.getY(), z))) {
                continue;
            }
            int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            Block ground = world.getBlockAt(x, y, z);
            if (ground.isLiquid() || !ground.getType().isSolid()) {
                continue;
            }
            if (!Nav.standable(world.getBlockAt(x, y + 1, z))) {
                continue;
            }
            exploreAngle = a;
            return new Location(world, x + 0.5, y + 1, z + 0.5);
        }
        return null;
    }

    // ------------------------------------------------------------------ digging for ores

    /** Which pickaxe the worker should make for itself (never lower than the ore needs). */
    private Material toolMaterial(Worker w) {
        if (resource.tool != ToolType.PICKAXE) {
            return null;
        }
        Material cfg = Material.matchMaterial(w.plugin().getConfig().getString("tools.min-pickaxe", "IRON_PICKAXE"));
        int level = Planner.harvestNeeded(resource);
        if (cfg != null) {
            level = Math.max(level, Worker.harvestLevel(cfg.name()));
        }
        return Planner.toolFor(ToolType.PICKAXE, level);
    }

    private void startDig(Worker w, Location me) {
        FileConfiguration c = w.plugin().getConfig();
        World world = me.getWorld();
        if (digDx == 0 && digDz == 0) {
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            int[] d = dirs[ThreadLocalRandom.current().nextInt(4)];
            digDx = d[0];
            digDz = d[1];
        }
        digTargetY = Math.max(world.getMinHeight() + 4, Math.min(world.getMaxHeight() - 10, resource.digY()));
        if (anchor == null) {
            anchor = me.clone();
        }
        digMode = true;
        phase = Phase.DIG;
        digGoal = null;
        moveWaited = 0;
        if (!exploreAnnounced) {
            exploreAnnounced = true;
            w.notifyOwner("digging", "resource", resource.display);
        }
    }

    private void turn(Worker w) {
        int t = digDx;
        digDx = -digDz;
        digDz = t;
        digTurns++;
        digTunnel = 0;
        digGoal = null;
        if (digTurns > 14) {
            block(w, w.plugin().messages().raw("reason-dig-done", "resource", resource.display));
        }
    }

    private Block findOreNear(Location me, int radius, double reach) {
        World world = me.getWorld();
        int cx = me.getBlockX();
        int cy = me.getBlockY();
        int cz = me.getBlockZ();
        Block best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int x = cx + dx;
                    int y = cy + dy;
                    int z = cz + dz;
                    if (y < world.getMinHeight() || y >= world.getMaxHeight()) {
                        continue;
                    }
                    if (!world.isChunkLoaded(x >> 4, z >> 4) || !resource.isBlock(world.getType(x, y, z))) {
                        continue;
                    }
                    Block b = world.getBlockAt(x, y, z);
                    if (isBlacklisted(b) || !Nav.inReach(me, b, reach)) {
                        continue;
                    }
                    double d = dx * dx + dy * dy + dz * dz;
                    if (d < bestD) {
                        bestD = d;
                        best = b;
                    }
                }
            }
        }
        return best;
    }

    private void dig(Worker w, int interval, int slot) {
        Location me = w.location();
        if (me == null) {
            return;
        }
        FileConfiguration c = w.plugin().getConfig();
        Messages msg = w.plugin().messages();
        w.wantChunks = true;
        double max = c.getDouble("explore.max-distance", 1000);
        if (anchor != null && LocUtil.sameWorld(anchor, me) && me.distanceSquared(anchor) > max * max) {
            block(w, msg.raw("reason-explore-limit", "resource", resource.display, "max", (int) max));
            return;
        }
        if (slot < 0) {
            block(w, msg.raw("reason-need-tool", "tool", resource.tool.label));
            return;
        }
        if (digGoal != null) {
            double dx = digGoal.getX() - me.getX();
            double dz = digGoal.getZ() - me.getZ();
            double dy = digGoal.getY() - me.getY();
            if (dx * dx + dz * dz < 0.7 && Math.abs(dy) < 1.3) {
                digGoal = null;
                stuck.reset();
                w.progressed();
                return;
            }
            moveWaited += interval;
            if (moveWaited >= 10 && !w.isNavigating()) {
                w.navigateTo(digGoal);
            }
            if (stuck.update(me, interval, 40) || moveWaited > 160) {
                w.teleportTo(digGoal);
                digGoal = null;
                stuck.reset();
            }
            return;
        }
        Block ore = findOreNear(me, c.getInt("dig.ore-scan-radius", 5), c.getDouble("mining.reach", 4.0));
        if (ore != null) {
            target = ore;
            stand = null;
            tunnelTarget = false;
            phase = Phase.MINE;
            mineProgress = 0;
            return;
        }
        digStep(w, me, c);
    }

    private void digStep(Worker w, Location me, FileConfiguration c) {
        World world = me.getWorld();
        int x = me.getBlockX();
        int y = me.getBlockY();
        int z = me.getBlockZ();
        if (digTunnel >= c.getInt("dig.max-tunnel", 100)) {
            turn(w);
            return;
        }
        int dy = Math.abs(digTargetY - y) > 2 ? (digTargetY < y ? -1 : 1) : 0;
        int qx = x + digDx;
        int qz = z + digDz;
        int qy = y + dy;
        if (qy <= world.getMinHeight() + 1 || qy >= world.getMaxHeight() - 4) {
            turn(w);
            return;
        }
        if (!world.isChunkLoaded(qx >> 4, qz >> 4)) {
            return; // wait for the chunk
        }
        List<Block> need = new ArrayList<>();
        need.add(world.getBlockAt(qx, qy, qz));
        need.add(world.getBlockAt(qx, qy + 1, qz));
        if (dy < 0) {
            need.add(world.getBlockAt(qx, qy + 2, qz));
        }
        if (dy > 0) {
            need.add(world.getBlockAt(x, y + 2, z));
        }
        Block floor = world.getBlockAt(qx, qy - 1, qz);
        String fn = floor.getType().name();
        boolean danger = floor.isLiquid() || fn.equals("MAGMA_BLOCK") || fn.equals("CACTUS") || fn.contains("FIRE");
        for (Block b : need) {
            if (b.isLiquid() || Nav.touchesLiquid(b)) {
                danger = true;
            }
        }
        if (!floor.getType().isSolid() && !world.getBlockAt(qx, qy - 2, qz).getType().isSolid()) {
            danger = true;
        }
        if (danger) {
            turn(w);
            return;
        }
        for (Block b : need) {
            if (!b.isPassable()) {
                if (b.getType().getHardness() < 0) {
                    turn(w);
                    return;
                }
                target = b;
                stand = null;
                tunnelTarget = true;
                mineProgress = 0;
                phase = Phase.MINE;
                return;
            }
        }
        digGoal = new Location(world, qx + 0.5, qy, qz + 0.5);
        moveWaited = 0;
        stuck.reset();
        w.navigateTo(digGoal);
        if (dy == 0) {
            digTunnel++;
        }
    }

    // ------------------------------------------------------------------ walking

    private void move(Worker w, int interval) {
        if (target == null || stand == null) {
            phase = Phase.FIND;
            return;
        }
        if (!resource.isBlockAt(target)) {
            w.stopMoving();
            phase = Phase.FIND;
            return;
        }
        Location me = w.location();
        if (me == null) {
            return;
        }
        double reach = w.plugin().getConfig().getDouble("mining.reach", 4.0);
        if (Nav.inReach(me, target, reach)) {
            w.stopMoving();
            w.progressed();
            phase = Phase.MINE;
            mineProgress = 0;
            return;
        }
        moveWaited += interval;
        int timeout = w.plugin().getConfig().getInt("mining.move-timeout-seconds", 30) * 20;
        if (stuck.update(me, interval, 60)) {
            stuck.reset();
            if (w.plugin().getConfig().getBoolean("mining.teleport-when-stuck", true)) {
                w.teleportTo(stand);
                return;
            }
        }
        if (moveWaited > timeout) {
            blacklist(w, target);
            w.stopMoving();
            phase = Phase.FIND;
            return;
        }
        if (moveWaited >= nextCheck && !w.isNavigating()) {
            if (moveRetries < 2) {
                moveRetries++;
                nextCheck = moveWaited + 20;
                w.navigateTo(stand);
            } else {
                blacklist(w, target);
                phase = Phase.FIND;
            }
        }
    }

    // ------------------------------------------------------------------ mining

    private Phase afterMine() {
        return digMode ? Phase.DIG : Phase.FIND;
    }

    private void mine(Worker w, double work, int slot) {
        if (target == null || (tunnelTarget ? target.getType().isAir() : !resource.isBlockAt(target))) {
            tunnelTarget = false;
            phase = afterMine();
            return;
        }
        Location me = w.location();
        if (me == null) {
            return;
        }
        FileConfiguration c = w.plugin().getConfig();
        double reach = c.getDouble("mining.reach", 4.0);
        if (!Nav.inReach(me, target, reach + 0.5)) {
            if (stand == null) {
                tunnelTarget = false;
                phase = afterMine();
                return;
            }
            phase = Phase.MOVE;
            moveWaited = 0;
            nextCheck = 20;
            moveRetries = 0;
            w.navigateTo(stand);
            return;
        }
        Messages msg = w.plugin().messages();
        if (mineProgress == 0) {
            if (!w.plugin().protection().canBreak(w, target)) {
                blacklist(w, target);
                boolean wasTunnel = tunnelTarget;
                tunnelTarget = false;
                phase = afterMine();
                if (wasTunnel) {
                    turn(w);
                    return;
                }
                deniedCount++;
                if (deniedCount >= 3) {
                    block(w, msg.raw("reason-protected"));
                }
                return;
            }
            if (c.getBoolean("mining.avoid-liquids", true) && resource != Resource.COBBLEGEN && Nav.touchesLiquid(target)) {
                blacklist(w, target);
                boolean wasTunnel = tunnelTarget;
                tunnelTarget = false;
                phase = afterMine();
                if (wasTunnel) {
                    turn(w);
                }
                return;
            }
            ItemStack tool = slot >= 0 ? w.backpack().getItem(slot) : null;
            Collection<ItemStack> test = tool != null ? target.getDrops(tool) : target.getDrops();
            if (tunnelTarget && test.isEmpty() && target.getType().getHardness() != 0) {
                blacklist(w, target);
                tunnelTarget = false;
                phase = afterMine();
                turn(w);
                return;
            }
            if (!tunnelTarget && test.isEmpty() && resource.toolRequired) {
                blacklist(w, target);
                block(w, msg.raw("reason-weak-tool", "tool", resource.tool.label));
                return;
            }
        }
        w.face(target);
        w.swing();
        mineProgress += work;
        double hardness = target.getType().getHardness();
        double base = Math.max(c.getDouble("mining.min-ticks-per-block", 8),
                hardness * c.getDouble("mining.ticks-per-hardness", 8));
        double required = base * w.toolSpeedFactor(slot);
        if (mineProgress < required) {
            return;
        }
        breakBlock(w, slot);
    }

    private void breakBlock(Worker w, int slot) {
        Block b = target;
        ItemStack tool = slot >= 0 ? w.backpack().getItem(slot) : null;
        Collection<ItemStack> drops = tool != null ? b.getDrops(tool) : b.getDrops();
        for (ItemStack d : drops) {
            if (!w.canFit(d)) {
                if (parent != null) {
                    block(w, w.plugin().messages().raw("reason-backpack-full"));
                } else {
                    enterDeliver(w);
                }
                return;
            }
        }
        World world = b.getWorld();
        Location center = b.getLocation().add(0.5, 0.5, 0.5);
        BlockData data = b.getBlockData();
        b.setType(Material.AIR, true);
        world.playSound(center, data.getSoundGroup().getBreakSound(), 1.0f, 0.9f);
        for (ItemStack d : drops) {
            Map<Integer, ItemStack> left = w.backpack().addItem(d);
            for (ItemStack l : left.values()) {
                world.dropItemNaturally(center, l);
            }
            if (resource.isDrop(d.getType())) {
                collected += d.getAmount();
            }
        }
        w.damageTool(slot);
        w.addXp(w.plugin().getConfig().getInt("xp.per-block", 1));
        mineProgress = 0;
        target = null;
        deniedCount = 0;
        tunnelTarget = false;
        phase = afterMine();
        w.progressed();
        w.markDirty();
    }

    // ------------------------------------------------------------------ delivering

    private void enterDeliver(Worker w) {
        phase = Phase.DELIVER;
        mineProgress = 0;
        target = null;
        stand = null;
        moveWaited = 0;
        nextCheck = 20;
        moveRetries = 0;
        w.stopMoving();
    }

    private void deliver(Worker w, int interval) {
        Messages msg = w.plugin().messages();
        boolean finished = collected >= goal;
        Location chest = w.storage();
        if (chest == null) {
            if (finished) {
                w.finishTask(this, msg.raw("extra-in-backpack"));
            } else {
                block(w, msg.raw("reason-full-no-storage"));
            }
            return;
        }
        Location me = w.location();
        if (me == null) {
            return;
        }
        if (!w.nearStorage(3.5)) {
            if (stand == null) {
                if (!LocUtil.sameWorld(me, chest)) {
                    block(w, msg.raw("reason-storage-unreachable"));
                    return;
                }
                stand = Nav.findStand(chest.getBlock(), me, 2);
                if (stand == null) {
                    block(w, msg.raw("reason-storage-unreachable"));
                    return;
                }
                w.navigateTo(stand);
                moveWaited = 0;
                nextCheck = 20;
                moveRetries = 0;
            }
            moveWaited += interval;
            int timeout = w.plugin().getConfig().getInt("mining.move-timeout-seconds", 30) * 20 * 2;
            if (moveWaited > timeout) {
                block(w, msg.raw("reason-storage-unreachable"));
                return;
            }
            if (moveWaited >= nextCheck && !w.isNavigating()) {
                moveRetries++;
                nextCheck = moveWaited + 20;
                if (moveRetries > 3) {
                    block(w, msg.raw("reason-storage-unreachable"));
                } else {
                    w.navigateTo(stand);
                }
            }
            return;
        }
        w.stopMoving();
        int moved = w.depositToStorage();
        if (moved < 0) {
            block(w, msg.raw("reason-storage-missing"));
            return;
        }
        w.progressed();
        if (finished) {
            w.finishTask(this, msg.raw("extra-stored"));
            return;
        }
        if (!w.hasRoomFor(resource)) {
            block(w, msg.raw("reason-storage-full"));
            return;
        }
        phase = Phase.FIND;
        stand = null;
        moveWaited = 0;
    }

    // ------------------------------------------------------------------ blacklist

    private static long key(Block b) {
        return ((long) b.getX() & 0x3FFFFFFL) << 38 | ((long) b.getZ() & 0x3FFFFFFL) << 12 | ((long) b.getY() & 0xFFFL);
    }

    private boolean isBlacklisted(Block b) {
        Long until = blacklist.get(key(b));
        if (until == null) {
            return false;
        }
        if (System.currentTimeMillis() > until) {
            blacklist.remove(key(b));
            return false;
        }
        return true;
    }

    private void blacklist(Worker w, Block b) {
        long secs = w.plugin().getConfig().getLong("mining.blacklist-seconds", 120);
        blacklist.put(key(b), System.currentTimeMillis() + secs * 1000L);
    }
}
