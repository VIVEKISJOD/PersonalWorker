package dev.personalworker;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Harvests ripe crops (and replants them), sugar cane, cactus, bamboo, melons and pumpkins
 * near the dock, then stores everything in the dock chest.
 */
final class FarmTask extends Task {
    private enum Phase { FIND, MOVE, WORK, DELIVER }

    private static final String[] CROPS = {"wheat", "carrot", "potato", "beetroot", "sugarcane", "cactus", "bamboo",
            "melon", "pumpkin", "kelp"};
    private static final Set<String> SEEDS = Set.of("WHEAT_SEEDS", "CARROT", "POTATO", "BEETROOT_SEEDS");

    final String crop; // "all" or one of CROPS
    int harvested;
    boolean started;

    private Phase phase = Phase.FIND;
    private final ArrayDeque<Block> candidates = new ArrayDeque<>();
    private Block target;
    private Location stand;
    private int moveWaited;
    private int nextCheck = 20;
    private int moveRetries;
    private double progress;
    private int emptyScans;
    private final StuckDetector stuck = new StuckDetector();
    private Location depositStand;

    FarmTask(String crop) {
        this.crop = crop;
    }

    static String parseCrop(String input) {
        String s = input.toLowerCase(Locale.ROOT).replace("_", "").replace(" ", "");
        if (s.isEmpty() || s.startsWith("all") || s.equals("crops") || s.equals("everything") || s.equals("farm")) {
            return "all";
        }
        if (s.startsWith("wheat")) return "wheat";
        if (s.startsWith("carrot")) return "carrot";
        if (s.startsWith("potato")) return "potato";
        if (s.startsWith("beet")) return "beetroot";
        if (s.startsWith("sugar") || s.startsWith("reed") || s.startsWith("cane")) return "sugarcane";
        if (s.startsWith("cact")) return "cactus";
        if (s.startsWith("bamboo")) return "bamboo";
        if (s.startsWith("melon")) return "melon";
        if (s.startsWith("pumpkin")) return "pumpkin";
        if (s.startsWith("kelp")) return "kelp";
        return null;
    }

    static String cropList() {
        return "all, " + String.join(", ", CROPS);
    }

    static FarmTask load(ConfigurationSection s) {
        FarmTask t = new FarmTask(s.getString("crop", "all"));
        t.harvested = s.getInt("harvested", 0);
        t.started = s.getBoolean("started", false);
        t.paused = s.getBoolean("paused", false);
        t.pauseReason = s.getString("pause-reason", "");
        return t;
    }

    @Override
    void save(ConfigurationSection s) {
        s.set("type", "farm");
        s.set("crop", crop);
        s.set("harvested", harvested);
        s.set("started", started);
        s.set("paused", paused);
        s.set("pause-reason", pauseReason);
    }

    @Override
    String describe() {
        return "Farm " + (crop.equals("all") ? "all crops" : crop);
    }

    @Override
    String progress() {
        return harvested + " harvested";
    }

    @Override
    Material icon() {
        Material m = Material.matchMaterial(crop.equals("all") ? "WHEAT" : crop.equals("sugarcane") ? "SUGAR_CANE"
                : crop.equals("kelp") ? "KELP"
                : crop.equals("carrot") ? "CARROT" : crop.equals("potato") ? "POTATO"
                : crop.equals("beetroot") ? "BEETROOT" : crop.toUpperCase(Locale.ROOT));
        return m == null ? Material.WHEAT : m;
    }

    @Override
    void reset() {
        phase = Phase.FIND;
        candidates.clear();
        target = null;
        stand = null;
        moveWaited = 0;
        nextCheck = 20;
        moveRetries = 0;
        progress = 0;
        emptyScans = 0;
        depositStand = null;
        stuck.reset();
    }

    // ------------------------------------------------------------------ what is ripe?

    private boolean wanted(String kind) {
        return crop.equals("all") || crop.equals(kind);
    }

    /** The crop kind of this block if it can be harvested right now, else null. */
    private String ripeKind(Block b) {
        String n = b.getType().name();
        switch (n) {
            case "WHEAT", "CARROTS", "POTATOES", "BEETROOTS" -> {
                String kind = n.equals("WHEAT") ? "wheat" : n.equals("CARROTS") ? "carrot"
                        : n.equals("POTATOES") ? "potato" : "beetroot";
                if (b.getBlockData() instanceof Ageable a && a.getAge() >= a.getMaximumAge()) {
                    return kind;
                }
                return null;
            }
            case "SUGAR_CANE" -> {
                return b.getRelative(BlockFace.DOWN).getType() == Material.SUGAR_CANE ? "sugarcane" : null;
            }
            case "KELP", "KELP_PLANT" -> {
                String below = b.getRelative(BlockFace.DOWN).getType().name();
                return below.equals("KELP") || below.equals("KELP_PLANT") ? "kelp" : null;
            }
            case "CACTUS" -> {
                return b.getRelative(BlockFace.DOWN).getType() == Material.CACTUS ? "cactus" : null;
            }
            case "BAMBOO" -> {
                return b.getRelative(BlockFace.DOWN).getType() == Material.BAMBOO ? "bamboo" : null;
            }
            case "MELON", "PUMPKIN" -> {
                String stem = n.equals("MELON") ? "MELON_STEM" : "PUMPKIN_STEM";
                for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
                    String rn = b.getRelative(f).getType().name();
                    if (rn.equals(stem) || rn.equals("ATTACHED_" + stem)) {
                        return n.equals("MELON") ? "melon" : "pumpkin";
                    }
                }
                return null;
            }
            default -> {
                return null;
            }
        }
    }

    private static boolean interesting(Material m) {
        String n = m.name();
        return n.equals("WHEAT") || n.equals("CARROTS") || n.equals("POTATOES") || n.equals("BEETROOTS")
                || n.equals("SUGAR_CANE") || n.equals("CACTUS") || n.equals("BAMBOO") || n.equals("MELON")
                || n.equals("PUMPKIN") || n.equals("KELP") || n.equals("KELP_PLANT");
    }

    // ------------------------------------------------------------------ main loop

    @Override
    void tick(Worker w, int interval, double work) {
        Messages msg = w.plugin().messages();
        if (!started) {
            started = true;
            w.notifyOwner("task-started", "task", describe());
        }
        w.wantChunks = true;
        if (phase != Phase.DELIVER && w.backpack().firstEmpty() == -1) {
            w.dumpJunk(null);
            if (w.backpack().firstEmpty() == -1) {
                enterDeliver(w);
            }
        }
        switch (phase) {
            case FIND -> {
                w.activity("Looking for ripe crops");
                find(w);
            }
            case MOVE -> {
                w.activity("Walking to the crops");
                move(w, interval);
            }
            case WORK -> {
                w.activity("Harvesting");
                work(w, work);
            }
            case DELIVER -> {
                w.activity("Delivering the harvest");
                deliver(w, interval, msg);
            }
        }
    }

    private void find(Worker w) {
        Location me = w.location();
        if (me == null) {
            return;
        }
        if (candidates.isEmpty()) {
            scan(w, me);
            if (candidates.isEmpty()) {
                emptyScans++;
                if (emptyScans >= 2) {
                    phase = Phase.DELIVER;
                    enterDeliver(w);
                }
                return;
            }
            emptyScans = 0;
        }
        while (!candidates.isEmpty()) {
            Block b = candidates.pollFirst();
            if (ripeKind(b) == null || !wanted(ripeKind(b))) {
                continue;
            }
            Location st = Nav.findStandReach(b, me, 4, 4.2);
            if (st == null) {
                continue;
            }
            target = b;
            stand = st;
            phase = Phase.MOVE;
            moveWaited = 0;
            nextCheck = 20;
            moveRetries = 0;
            stuck.reset();
            w.navigateTo(st);
            return;
        }
    }

    private void scan(Worker w, Location me) {
        FileConfiguration c = w.plugin().getConfig();
        int r = c.getInt("farming.radius", 24);
        int h = c.getInt("farming.height", 6);
        Location centre = (w.dock != null && LocUtil.sameWorld(w.dock, me)) ? w.dock : me;
        World world = centre.getWorld();
        List<Block> found = new ArrayList<>();
        int cx = centre.getBlockX();
        int cy = centre.getBlockY();
        int cz = centre.getBlockZ();
        for (int x = cx - r; x <= cx + r; x++) {
            for (int z = cz - r; z <= cz + r; z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                for (int y = Math.max(world.getMinHeight(), cy - h); y <= Math.min(world.getMaxHeight() - 1, cy + h); y++) {
                    if (!interesting(world.getType(x, y, z))) {
                        continue;
                    }
                    Block b = world.getBlockAt(x, y, z);
                    String k = ripeKind(b);
                    if (k != null && wanted(k)) {
                        found.add(b);
                    }
                }
            }
        }
        // nearest column first, highest block first (so stacked cane is cut from the top)
        found.sort(Comparator.comparingDouble((Block b) -> flat(b, me)).thenComparingInt(b -> -b.getY()));
        for (int i = 0; i < found.size() && i < 80; i++) {
            candidates.add(found.get(i));
        }
    }

    private static double flat(Block b, Location me) {
        double dx = b.getX() + 0.5 - me.getX();
        double dz = b.getZ() + 0.5 - me.getZ();
        return dx * dx + dz * dz;
    }

    private void move(Worker w, int interval) {
        Location me = w.location();
        if (me == null || target == null || stand == null) {
            phase = Phase.FIND;
            return;
        }
        if (ripeKind(target) == null) {
            phase = Phase.FIND;
            return;
        }
        if (Nav.inReach(me, target, 4.0)) {
            w.stopMoving();
            w.progressed();
            phase = Phase.WORK;
            progress = 0;
            return;
        }
        moveWaited += interval;
        if (stuck.update(me, interval, 60) && w.plugin().getConfig().getBoolean("mining.teleport-when-stuck", true)) {
            stuck.reset();
            w.teleportTo(stand);
            return;
        }
        if (moveWaited > 600) {
            phase = Phase.FIND;
            return;
        }
        if (moveWaited >= nextCheck && !w.isNavigating()) {
            if (moveRetries < 2) {
                moveRetries++;
                nextCheck = moveWaited + 20;
                w.navigateTo(stand);
            } else {
                phase = Phase.FIND;
            }
        }
    }

    private void work(Worker w, double work) {
        Messages msg = w.plugin().messages();
        if (target == null || ripeKind(target) == null) {
            phase = Phase.FIND;
            return;
        }
        if (progress == 0 && !w.plugin().protection().canBreak(w, target)) {
            phase = Phase.FIND;
            return;
        }
        w.face(target);
        w.swing();
        progress += work;
        if (progress < w.plugin().getConfig().getInt("farming.ticks-per-block", 6)) {
            return;
        }
        Block b = target;
        Collection<ItemStack> drops = b.getDrops();
        for (ItemStack d : drops) {
            if (!w.canFit(d)) {
                w.dumpJunk(null);
                if (!w.canFit(d)) {
                    enterDeliver(w);
                    return;
                }
            }
        }
        Material cropType = b.getType();
        boolean replant = b.getBlockData() instanceof Ageable && b.getRelative(BlockFace.DOWN).getType() == Material.FARMLAND;
        b.setType(cropType.name().startsWith("KELP") ? Material.WATER : Material.AIR, true);
        for (ItemStack d : drops) {
            Map<Integer, ItemStack> left = w.backpack().addItem(d);
            for (ItemStack l : left.values()) {
                b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.5, 0.5), l);
            }
        }
        if (replant) {
            Material seed = seedFor(cropType);
            if (seed != null && w.removeItems(seed, 1)) {
                b.setType(cropType, true);
                if (b.getBlockData() instanceof Ageable a) {
                    a.setAge(0);
                    b.setBlockData(a);
                }
            }
        }
        harvested++;
        w.addXp(1);
        w.progressed();
        target = null;
        progress = 0;
        phase = Phase.FIND;
    }

    private static Material seedFor(Material crop) {
        String s = switch (crop.name()) {
            case "WHEAT" -> "WHEAT_SEEDS";
            case "CARROTS" -> "CARROT";
            case "POTATOES" -> "POTATO";
            case "BEETROOTS" -> "BEETROOT_SEEDS";
            default -> null;
        };
        return s == null ? null : Material.matchMaterial(s);
    }

    private void enterDeliver(Worker w) {
        phase = Phase.DELIVER;
        depositStand = null;
        moveWaited = 0;
        nextCheck = 20;
        moveRetries = 0;
        target = null;
        w.stopMoving();
    }

    private void deliver(Worker w, int interval, Messages msg) {
        Location chest = w.storage();
        if (chest == null) {
            if (candidates.isEmpty() && emptyScans >= 2) {
                w.finishTask(this, "Harvested " + harvested + ". Everything is in my backpack.");
            } else {
                w.blockTask(this, msg.raw("reason-full-no-storage"));
            }
            return;
        }
        Location me = w.location();
        if (me == null) {
            return;
        }
        if (!w.nearStorage(3.5)) {
            if (depositStand == null) {
                if (!LocUtil.sameWorld(me, chest)) {
                    w.blockTask(this, msg.raw("reason-storage-unreachable"));
                    return;
                }
                depositStand = Nav.findStand(chest.getBlock(), me, 2);
                if (depositStand == null) {
                    w.blockTask(this, msg.raw("reason-storage-unreachable"));
                    return;
                }
                w.navigateTo(depositStand);
                moveWaited = 0;
                stuck.reset();
            }
            moveWaited += interval;
            if (stuck.update(me, interval, 60) || moveWaited > 1200) {
                stuck.reset();
                w.teleportTo(depositStand);
            }
            return;
        }
        w.stopMoving();
        Set<Material> reserve = new java.util.HashSet<>();
        for (String s : SEEDS) {
            Material m = Material.matchMaterial(s);
            if (m != null) {
                reserve.add(m);
            }
        }
        int moved = w.depositToStorage(true, reserve);
        if (moved < 0) {
            w.blockTask(this, msg.raw("reason-storage-missing"));
            return;
        }
        w.progressed();
        if (candidates.isEmpty() && emptyScans >= 2) {
            w.finishTask(this, "Harvested " + harvested + ". Everything is in the dock chest.");
            return;
        }
        emptyScans = 0;
        phase = Phase.FIND;
    }
}
