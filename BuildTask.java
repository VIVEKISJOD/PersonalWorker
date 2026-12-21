package dev.personalworker;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Door;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a design block by block. Progress is read from the world itself, so after a restart the
 * worker simply continues with the blocks that are still missing.
 *
 * Special blocks: WATER needs one bucket in the backpack, LAVA uses up a lava bucket (the owner must
 * supply it), FARMLAND needs a hoe and uses up one dirt per block.
 */
final class BuildTask extends Task {
    static final class Cell {
        final int x;
        final int y;
        final int z;
        final Material mat;
        final BlockData data;

        Cell(int x, int y, int z, Material mat, BlockData data) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.mat = mat;
            this.data = data;
        }
    }

    final String design;
    final int tier;
    final String wood;
    final Location origin; // lowest corner of the footprint, at floor height
    final int rot;
    boolean started;

    private List<Cell> cells;
    private int next;
    private int done;
    private int skipped;
    private int denied;
    private double progress;
    private Task child;
    private Location stand;
    private boolean moving;
    private int moveWaited;
    private final StuckDetector stuck = new StuckDetector();

    BuildTask(String design, int tier, String wood, Location origin, int rot) {
        this.design = design;
        this.tier = tier;
        this.wood = wood;
        this.origin = origin;
        this.rot = rot;
    }

    static BuildTask load(ConfigurationSection s) {
        Location o = LocUtil.read(s, "origin");
        if (o == null) {
            return null;
        }
        BuildTask t = new BuildTask(s.getString("design", "cottage"), s.getInt("tier", 1),
                s.getString("wood", "OAK"), o, s.getInt("rot", 0));
        t.started = s.getBoolean("started", false);
        t.paused = s.getBoolean("paused", false);
        t.pauseReason = s.getString("pause-reason", "");
        return t;
    }

    @Override
    void save(ConfigurationSection s) {
        s.set("type", "build");
        s.set("design", design);
        s.set("tier", tier);
        s.set("wood", wood);
        LocUtil.write(s, "origin", origin);
        s.set("rot", rot);
        s.set("started", started);
        s.set("paused", paused);
        s.set("pause-reason", pauseReason);
    }

    @Override
    String describe() {
        return "Build " + design + (tier > 1 ? " (tier " + tier + ")" : "");
    }

    @Override
    String progress() {
        return cells == null ? "planning" : done + "/" + cells.size() + " blocks";
    }

    @Override
    Material icon() {
        return Material.BRICKS;
    }

    @Override
    void reset() {
        cells = null;
        next = 0;
        done = 0;
        skipped = 0;
        denied = 0;
        progress = 0;
        child = null;
        stand = null;
        moving = false;
        moveWaited = 0;
        stuck.reset();
    }

    @Override
    void childFinished(Task c) {
        if (c == child) {
            child = null;
        }
    }

    // ------------------------------------------------------------------ the list of blocks to place

    static Blueprint blueprintFor(PersonalWorkerPlugin plugin, String design, int tier, String wood) {
        Blueprint bp = Blueprint.generate(design, tier, wood);
        if (bp != null) {
            return bp;
        }
        java.io.File f = new java.io.File(new java.io.File(plugin.getDataFolder(), "blueprints"), design + ".yml");
        return f.exists() ? Blueprint.load(f) : null;
    }

    static int rotatedX(Blueprint bp, int x, int z, int rot) {
        return switch (rot) {
            case 1 -> bp.sz - 1 - z;
            case 2 -> bp.sx - 1 - x;
            case 3 -> z;
            default -> x;
        };
    }

    static int rotatedZ(Blueprint bp, int x, int z, int rot) {
        return switch (rot) {
            case 1 -> x;
            case 2 -> bp.sz - 1 - z;
            case 3 -> bp.sx - 1 - x;
            default -> z;
        };
    }

    /** Footprint size after rotation: {width in x, depth in z}. */
    static int[] rotatedSize(Blueprint bp, int rot) {
        return rot % 2 == 0 ? new int[]{bp.sx, bp.sz} : new int[]{bp.sz, bp.sx};
    }

    private static final BlockFace[] CLOCKWISE = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    static BlockFace rotateFace(BlockFace f, int rot) {
        for (int i = 0; i < 4; i++) {
            if (CLOCKWISE[i] == f) {
                return CLOCKWISE[(i + rot) % 4];
            }
        }
        return f;
    }

    /** Turns a block's direction together with the building (ladders, chests, furnaces, doors ...). */
    private static BlockData rotateData(BlockData original, int rot) {
        BlockData d = original.clone();
        if (rot == 0) {
            return d;
        }
        if (d instanceof Directional dir) {
            dir.setFacing(rotateFace(dir.getFacing(), rot));
        }
        if (d instanceof Orientable o && rot % 2 == 1) {
            if (o.getAxes().contains(org.bukkit.Axis.X) && o.getAxes().contains(org.bukkit.Axis.Z)) {
                o.setAxis(o.getAxis() == org.bukkit.Axis.X ? org.bukkit.Axis.Z
                        : o.getAxis() == org.bukkit.Axis.Z ? org.bukkit.Axis.X : o.getAxis());
            }
        }
        return d;
    }

    private static boolean isFluid(Material m) {
        return m == Material.WATER || m == Material.LAVA;
    }

    /** All blocks of the build in building order: bottom layer first, solid blocks before water and lava. */
    static List<Cell> createCells(PersonalWorkerPlugin plugin, Blueprint bp, Location origin, int rot) {
        World world = origin.getWorld();
        int ox = origin.getBlockX();
        int oy = origin.getBlockY();
        int oz = origin.getBlockZ();
        int fill = plugin.getConfig().getInt("building.fill-depth", 10);
        List<Cell> out = new ArrayList<>();
        for (int y = 0; y < bp.sy; y++) {
            for (int z = 0; z < bp.sz; z++) {
                for (int x = 0; x < bp.sx; x++) {
                    Material m = bp.get(x, y, z);
                    if (m == null) {
                        continue;
                    }
                    BlockData d = bp.getData(x, y, z);
                    out.add(new Cell(ox + rotatedX(bp, x, z, rot), oy + y, oz + rotatedZ(bp, x, z, rot), m,
                            d == null ? null : rotateData(d, rot)));
                }
            }
        }
        // a foundation under every floor block, so the building does not float over holes
        if (world != null) {
            List<Cell> foundation = new ArrayList<>();
            for (int z = 0; z < bp.sz; z++) {
                for (int x = 0; x < bp.sx; x++) {
                    Material floor = bp.get(x, 0, z);
                    if (floor == null || floor == Material.AIR) {
                        continue;
                    }
                    int wx = ox + rotatedX(bp, x, z, rot);
                    int wz = oz + rotatedZ(bp, x, z, rot);
                    if (!world.isChunkLoaded(wx >> 4, wz >> 4)) {
                        continue;
                    }
                    for (int dd = 1; dd <= fill; dd++) {
                        int wy = oy - dd;
                        if (wy <= world.getMinHeight()) {
                            break;
                        }
                        Material t = world.getType(wx, wy, wz);
                        if (t.isSolid() && !t.name().contains("LEAVES")) {
                            break;
                        }
                        foundation.add(new Cell(wx, wy, wz, Material.COBBLESTONE, null));
                    }
                }
            }
            out.addAll(foundation);
        }
        out.sort(Comparator.comparingInt((Cell c) -> c.y)
                .thenComparingInt(c -> isFluid(c.mat) ? 1 : 0)
                .thenComparingInt(c -> c.z)
                .thenComparingInt(c -> (c.z % 2 == 0) ? c.x : -c.x));
        return out;
    }

    static boolean isDone(World world, Cell c) {
        Material cur = world.getType(c.x, c.y, c.z);
        if (c.mat == Material.AIR) {
            return cur.isAir();
        }
        if (isFluid(c.mat)) {
            if (cur != c.mat) {
                return false;
            }
            BlockData bd = world.getBlockData(c.x, c.y, c.z);
            return !(bd instanceof Levelled l) || l.getLevel() == 0; // must be a source block
        }
        return cur == c.mat;
    }

    /** The item that places this block (wall torches are placed with torches, and so on). */
    static Material itemFor(Material m) {
        return switch (m.name()) {
            case "WALL_TORCH" -> Material.TORCH;
            case "REDSTONE_WALL_TORCH" -> Material.REDSTONE_TORCH;
            case "KELP_PLANT" -> Material.KELP;
            default -> m;
        };
    }

    /** Adds what the worker must have in its backpack to place this block. */
    static void addNeed(Map<Material, Integer> needs, Cell c) {
        if (c.mat == Material.AIR) {
            return;
        }
        switch (c.mat) {
            case WATER -> needs.put(Material.BUCKET, 1);
            case LAVA -> needs.merge(Material.LAVA_BUCKET, 1, Integer::sum);
            case FARMLAND -> {
                needs.merge(Material.DIRT, 1, Integer::sum);
                needs.put(Material.WOODEN_HOE, 1);
            }
            default -> needs.merge(itemFor(c.mat), 1, Integer::sum);
        }
    }

    private static int have(Worker w, Material m) {
        if (m == Material.BUCKET) {
            return w.count(Material.BUCKET) + w.count(Material.WATER_BUCKET);
        }
        if (m == Material.WOODEN_HOE) {
            int n = 0;
            for (ItemStack it : w.backpack().getContents()) {
                if (it != null && it.getType().name().endsWith("_HOE")) {
                    n += it.getAmount();
                }
            }
            return n;
        }
        return w.count(m);
    }

    // ------------------------------------------------------------------ main loop

    @Override
    void tick(Worker w, int interval, double work) {
        PersonalWorkerPlugin plugin = w.plugin();
        Messages msg = plugin.messages();
        FileConfiguration cfg = plugin.getConfig();
        World world = origin.getWorld();
        if (world == null) {
            w.blockTask(this, msg.raw("reason-build-world"));
            return;
        }
        w.wantChunks = true;
        if (cells == null) {
            Blueprint bp = blueprintFor(plugin, design, tier, wood);
            if (bp == null) {
                w.blockTask(this, msg.raw("reason-build-design", "design", design));
                return;
            }
            cells = createCells(plugin, bp, origin, rot);
            next = 0;
            done = 0;
            if (!started) {
                started = true;
                w.notifyOwner("task-started", "task", describe());
            }
        }
        // skip everything that is already correct (this is how a restart continues)
        while (next < cells.size() && isDone(world, cells.get(next))) {
            next++;
            done++;
        }
        if (next >= cells.size()) {
            w.finishTask(this, msg.raw("extra-built", "design", design));
            return;
        }
        w.activity("Building " + design + " " + done + "/" + cells.size());

        if (child != null) {
            w.activity("Getting materials for " + design);
            child.tick(w, interval, work);
            return;
        }

        // materials for the next batch of blocks
        int batch = cfg.getInt("building.batch-cells", 400);
        Map<Material, Integer> needs = new EnumMap<>(Material.class);
        for (int i = next; i < cells.size() && i < next + batch; i++) {
            Cell c = cells.get(i);
            if (c.mat != Material.AIR && !isDone(world, c)) {
                addNeed(needs, c);
            }
        }
        for (Map.Entry<Material, Integer> e : needs.entrySet()) {
            int missing = e.getValue() - have(w, e.getKey());
            if (missing > 0) {
                if (!Recipes.canMake(e.getKey())) {
                    w.blockTask(this, msg.raw("reason-need-item", "item", Recipes.pretty(e.getKey()), "amount", missing));
                    return;
                }
                startChild(w, e.getKey(), missing);
                return;
            }
        }

        // place blocks
        Location me = w.location();
        if (me == null) {
            return;
        }
        if (moving) {
            Cell c = cells.get(next);
            Block b = world.getBlockAt(c.x, c.y, c.z);
            if (reachable(me, b)) {
                moving = false;
                w.stopMoving();
                stuck.reset();
            } else {
                moveWaited += interval;
                boolean teleportAllowed = cfg.getBoolean("building.teleport-up", true);
                if (stand != null && teleportAllowed && (stuck.update(me, interval, 40) || moveWaited > 200)) {
                    w.teleportTo(stand);
                    moving = false;
                    stuck.reset();
                } else if (moveWaited > 600) {
                    skipCell(w, msg);
                    moving = false;
                } else if (moveWaited >= 20 && !w.isNavigating() && stand != null) {
                    w.navigateTo(stand);
                    moveWaited = 10;
                }
                return;
            }
        }
        progress += work;
        double per = Math.max(1, cfg.getInt("building.ticks-per-block", 4));
        int guard = 0;
        while (progress >= per && next < cells.size() && guard++ < 6) {
            Cell c = cells.get(next);
            Block b = world.getBlockAt(c.x, c.y, c.z);
            if (isDone(world, c)) {
                next++;
                done++;
                continue;
            }
            if (!reachable(me, b)) {
                stand = Nav.findStandAvoiding(b, me, 3);
                if (stand == null) {
                    skipCell(w, msg);
                    return;
                }
                moving = true;
                moveWaited = 0;
                stuck.reset();
                w.navigateTo(stand);
                return;
            }
            if (!w.plugin().protection().canBreak(w, b)) {
                denied++;
                next++;
                if (denied > 25) {
                    w.blockTask(this, msg.raw("reason-protected"));
                    return;
                }
                continue;
            }
            if (!placeCell(w, c, b, world)) {
                return; // something ran out: the next tick gets more
            }
            w.face(b);
            w.swing();
            progress -= per;
            next++;
            done++;
            w.progressed();
            if (done % 25 == 0) {
                w.addXp(1);
            }
        }
        progress = Math.min(progress, per * 2);
    }

    /** Places one block. Returns false if a needed item is missing. */
    private boolean placeCell(Worker w, Cell c, Block b, World world) {
        Material cur = b.getType();
        if (c.mat == Material.AIR) {
            if (!cur.isAir()) {
                b.breakNaturally();
            }
            return true;
        }
        if (!cur.isAir() && !cur.isLiquid()) {
            if (cur.getHardness() < 0) {
                skipped++;
                return true;
            }
            b.breakNaturally();
        }
        switch (c.mat) {
            case WATER -> {
                if (have(w, Material.BUCKET) < 1) {
                    return false;
                }
                b.setType(Material.WATER, true);
            }
            case LAVA -> {
                if (!w.removeItems(Material.LAVA_BUCKET, 1)) {
                    return false;
                }
                w.backpack().addItem(new ItemStack(Material.BUCKET));
                b.setType(Material.LAVA, true);
            }
            case FARMLAND -> {
                if (have(w, Material.WOODEN_HOE) < 1 || !w.removeItems(Material.DIRT, 1)) {
                    return false;
                }
                b.setType(Material.FARMLAND, true);
            }
            default -> {
                if (!w.removeItems(itemFor(c.mat), 1)) {
                    return false;
                }
                if (c.data != null) {
                    boolean physics = !(c.data instanceof Bed) && !(c.data instanceof Door);
                    b.setBlockData(c.data, physics);
                } else {
                    b.setType(c.mat, true);
                }
            }
        }
        world.playSound(b.getLocation().add(0.5, 0.5, 0.5),
                c.mat.createBlockData().getSoundGroup().getPlaceSound(), 1.0f, 1.0f);
        return true;
    }

    private boolean reachable(Location me, Block b) {
        if (!Nav.inReach(me, b, 5.0)) {
            return false;
        }
        // never stand inside the block that is about to be placed
        double dx = Math.abs(me.getX() - (b.getX() + 0.5));
        double dz = Math.abs(me.getZ() - (b.getZ() + 0.5));
        return !(dx < 0.75 && dz < 0.75 && me.getY() > b.getY() - 1.9 && me.getY() < b.getY() + 1.0);
    }

    private void skipCell(Worker w, Messages msg) {
        next++;
        skipped++;
        moving = false;
        if (skipped > 40) {
            w.blockTask(this, msg.raw("reason-build-unreachable"));
        }
    }

    private void startChild(Worker w, Material mat, int missing) {
        Resource r = Resource.byDrop(mat);
        if (r != null) {
            CollectTask c = new CollectTask(r, missing);
            c.absolute = true;
            c.parent = this;
            child = c;
        } else {
            MakeTask m = new MakeTask(mat, w.count(mat) + missing);
            m.backpackOnly = true;
            m.parent = this;
            child = m;
        }
        w.notifyOwner("build-getting", "amount", missing, "item", Recipes.pretty(mat));
    }
}
