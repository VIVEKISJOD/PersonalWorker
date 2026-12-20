package dev.personalworker;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Furnace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;

import java.util.Map;
import java.util.function.Predicate;

/**
 * "Make N of an item". It plans the real steps (mine, smelt in a furnace, craft), runs the first one,
 * then plans again from the real backpack. Nothing is created from thin air.
 */
final class MakeTask extends Task {
    private enum Phase { WORK, DELIVER }

    private enum SPhase { GO, LOAD, WAIT }

    final Material target;
    final int amount;
    boolean started;
    /** true = only count what is in the backpack (used when a build needs materials). */
    boolean backpackOnly;
    private int lastHave;

    private Phase phase = Phase.WORK;
    private Planner.Step current;
    private CollectTask child;
    private int replans;

    // station walking
    private Block station;
    private Location stand;
    private int moveWaited;
    private int nextCheck = 20;
    private int moveRetries;

    // crafting
    private int craftDone;
    private double craftProgress;

    // smelting
    private SPhase sphase = SPhase.GO;
    private int smeltedTotal;
    private int batch;
    private int batchTaken;
    private double smeltWait;
    private double smeltLimit;

    MakeTask(Material target, int amount) {
        this.target = target;
        this.amount = amount;
    }

    static MakeTask load(ConfigurationSection s) {
        Material m = Material.matchMaterial(s.getString("item", ""));
        if (m == null) {
            return null;
        }
        MakeTask t = new MakeTask(m, Math.max(1, s.getInt("amount", 1)));
        t.started = s.getBoolean("started", false);
        t.paused = s.getBoolean("paused", false);
        t.pauseReason = s.getString("pause-reason", "");
        return t;
    }

    @Override
    void save(ConfigurationSection s) {
        s.set("type", "make");
        s.set("item", target.name());
        s.set("amount", amount);
        s.set("started", started);
        s.set("paused", paused);
        s.set("pause-reason", pauseReason);
    }

    @Override
    String describe() {
        return "Make " + amount + " " + Recipes.pretty(target);
    }

    @Override
    String progress() {
        return started ? lastHave + "/" + amount : "not started";
    }

    @Override
    Material icon() {
        return target;
    }

    @Override
    void reset() {
        phase = Phase.WORK;
        current = null;
        child = null;
        replans = 0;
        resetStep();
    }

    private void resetStep() {
        station = null;
        stand = null;
        moveWaited = 0;
        nextCheck = 20;
        moveRetries = 0;
        craftDone = 0;
        craftProgress = 0;
        sphase = SPhase.GO;
        smeltedTotal = 0;
        batch = 0;
        batchTaken = 0;
        smeltWait = 0;
    }

    @Override
    void childFinished(Task c) {
        if (c == child) {
            child = null;
            current = null;
        }
    }

    private void block(Worker w, String reason) {
        w.blockTask(this, reason);
    }

    private int have(Worker w) {
        return w.count(target) + (backpackOnly ? 0 : w.storageCountOf(target));
    }

    // ------------------------------------------------------------------ main loop

    @Override
    void tick(Worker w, int interval, double work) {
        Messages msg = w.plugin().messages();
        lastHave = have(w);
        if (!started) {
            started = true;
            w.markDirty();
            if (lastHave >= amount) {
                w.finishTask(this, msg.raw("extra-already-have"));
                return;
            }
            if (parent == null) {
                w.notifyOwner("task-started", "task", describe());
            }
        }
        if (phase == Phase.WORK) {
            if (lastHave >= amount) {
                if (parent != null) {
                    w.finishTask(this, "");
                    return;
                }
                phase = Phase.DELIVER;
                resetStep();
                current = null;
                child = null;
                w.stopMoving();
            } else {
                work(w, interval, work);
                return;
            }
        }
        deliver(w, interval);
    }

    private void work(Worker w, int interval, double work) {
        Messages msg = w.plugin().messages();
        if (current == null) {
            int max = w.plugin().getConfig().getInt("crafting.max-replans", 80);
            if (++replans > max) {
                block(w, msg.raw("reason-plan-loop"));
                return;
            }
            Planner.Result r = Planner.plan(w, target, amount - lastHave);
            if (r.steps == null) {
                block(w, msg.raw("reason-plan-failed", "why", r.fail));
                return;
            }
            if (r.steps.isEmpty()) {
                return;
            }
            current = r.steps.get(0);
            resetStep();
            if (current instanceof Planner.Gather g) {
                child = new CollectTask(g.res, g.amount);
                child.absolute = true;
                child.parent = this;
            }
        }
        if (current instanceof Planner.Gather) {
            if (child != null) {
                child.tick(w, interval, work);
            }
        } else if (current instanceof Planner.Craft c) {
            w.activity("Crafting " + Recipes.pretty(c.result));
            craft(w, c, interval, work);
        } else if (current instanceof Planner.Smelt s) {
            w.activity("Smelting " + Recipes.pretty(s.output));
            smelt(w, s, interval);
        } else if (current instanceof Planner.Place pl) {
            w.activity("Placing a " + Recipes.pretty(pl.item));
            placeStation(w, pl.item);
        }
    }

    // ------------------------------------------------------------------ walking to a crafting table / furnace

    /** Walks next to a station of this kind. Returns true once the worker is close enough to use it. */
    private boolean goToStation(Worker w, int interval, Predicate<Material> kind, boolean emptyFurnace, String failKey) {
        Messages msg = w.plugin().messages();
        if (station == null || !kind.test(station.getType())) {
            station = w.findStation(kind, emptyFurnace, true);
            stand = null;
            moveWaited = 0;
            nextCheck = 20;
            moveRetries = 0;
            if (station == null) {
                block(w, msg.raw(failKey, "radius", w.plugin().getConfig().getInt("crafting.station-radius", 16)));
                return false;
            }
        }
        if (w.nearBlock(station, 3.5)) {
            w.stopMoving();
            return true;
        }
        Location me = w.location();
        if (me == null) {
            return false;
        }
        if (stand == null) {
            stand = Nav.findStand(station, me, 2);
            if (stand == null) {
                block(w, msg.raw("reason-station-unreachable"));
                return false;
            }
            w.navigateTo(stand);
        }
        moveWaited += interval;
        int timeout = w.plugin().getConfig().getInt("mining.move-timeout-seconds", 30) * 20 * 2;
        if (moveWaited > timeout) {
            block(w, msg.raw("reason-station-unreachable"));
            return false;
        }
        if (moveWaited >= nextCheck && !w.isNavigating()) {
            moveRetries++;
            nextCheck = moveWaited + 20;
            if (moveRetries > 3) {
                block(w, msg.raw("reason-station-unreachable"));
            } else {
                w.navigateTo(stand);
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ placing a crafting table / furnace

    private void placeStation(Worker w, Material item) {
        Location me = w.location();
        if (me == null) {
            return;
        }
        org.bukkit.World world = me.getWorld();
        int bx = me.getBlockX();
        int by = me.getBlockY();
        int bz = me.getBlockZ();
        Block spot = null;
        search:
        for (int r = 1; r <= 3; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    Block b = world.getBlockAt(bx + dx, by, bz + dz);
                    if (b.getType().isAir() && world.getBlockAt(bx + dx, by + 1, bz + dz).getType().isAir()
                            && world.getBlockAt(bx + dx, by - 1, bz + dz).getType().isSolid()) {
                        spot = b;
                        break search;
                    }
                }
            }
        }
        Messages msg = w.plugin().messages();
        if (spot == null) {
            block(w, msg.raw("reason-no-room"));
            return;
        }
        if (!w.plugin().protection().canBreak(w, spot)) {
            block(w, msg.raw("reason-protected"));
            return;
        }
        if (!w.removeItems(item, 1)) {
            current = null;
            return;
        }
        spot.setType(item, true);
        w.progressed();
        w.addXp(1);
        current = null;
    }

    // ------------------------------------------------------------------ crafting

    private void craft(Worker w, Planner.Craft c, int interval, double work) {
        if (c.needsTable && !goToStation(w, interval, m -> m == Material.CRAFTING_TABLE, false, "reason-need-table")) {
            return;
        }
        FileConfiguration cfg = w.plugin().getConfig();
        double per = Math.max(1, cfg.getInt("crafting.ticks-per-craft", 10));
        craftProgress += work;
        while (craftProgress >= per && craftDone < c.times) {
            craftProgress -= per;
            if (!craftOnce(w, c.recipe)) {
                current = null;
                return;
            }
            craftDone++;
        }
        if (craftDone >= c.times) {
            current = null;
        }
    }

    /** Uses up real ingredients from the backpack and adds the real result. Returns false if something is missing. */
    private boolean craftOnce(Worker w, Recipe recipe) {
        ItemStack[] contents = w.backpack().getContents();
        ItemStack[] copy = new ItemStack[contents.length];
        for (int i = 0; i < contents.length; i++) {
            copy[i] = contents[i] == null ? null : contents[i].clone();
        }
        for (RecipeChoice ch : Recipes.ingredients(recipe)) {
            boolean found = false;
            for (int i = 0; i < copy.length; i++) {
                ItemStack it = copy[i];
                if (it != null && it.getAmount() > 0 && ch.test(it)) {
                    it.setAmount(it.getAmount() - 1);
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        for (int i = 0; i < copy.length; i++) {
            ItemStack it = copy[i];
            w.backpack().setItem(i, (it == null || it.getAmount() <= 0) ? null : it);
        }
        Map<Integer, ItemStack> left = w.backpack().addItem(recipe.getResult().clone());
        Location where = w.location();
        for (ItemStack l : left.values()) {
            if (where != null) {
                where.getWorld().dropItemNaturally(where, l);
            }
        }
        w.addXp(1);
        w.progressed();
        return true;
    }

    // ------------------------------------------------------------------ smelting

    private void smelt(Worker w, Planner.Smelt s, int interval) {
        Messages msg = w.plugin().messages();
        if (smeltedTotal >= s.count) {
            current = null;
            return;
        }
        boolean needEmpty = sphase == SPhase.GO || sphase == SPhase.LOAD;
        if (!goToStation(w, interval, m -> m == Material.FURNACE, needEmpty && station == null, "reason-need-furnace")) {
            return;
        }
        if (sphase == SPhase.GO) {
            sphase = SPhase.LOAD;
        }
        BlockState st = station.getState();
        if (!(st instanceof Furnace f)) {
            station = null;
            sphase = SPhase.GO;
            return;
        }
        FurnaceInventory fi = f.getInventory();

        if (sphase == SPhase.LOAD) {
            if (!isEmpty(fi.getSmelting()) || !isEmpty(fi.getFuel()) || !isEmpty(fi.getResult())) {
                station = null; // somebody else's items: never touch them, find another furnace
                sphase = SPhase.GO;
                return;
            }
            Material fuel = w.pickFuel(s.input);
            if (fuel == null) {
                current = null; // plan again: it will add a "mine coal" step
                return;
            }
            int burn = Recipes.fuelTicks(fuel);
            int remaining = s.count - smeltedTotal;
            int maxByFuel = Math.max(1, (int) Math.floor(64.0 * burn / s.cookTime));
            int b = Math.min(Math.min(remaining, 64), maxByFuel);
            b = Math.min(b, w.count(s.input));
            if (b <= 0) {
                current = null;
                return;
            }
            int fuelItems = (int) Math.ceil(b * (double) s.cookTime / burn);
            fuelItems = Math.min(fuelItems, w.count(fuel));
            if (fuelItems * (long) burn < (long) b * s.cookTime) {
                b = (int) Math.floor(fuelItems * (double) burn / s.cookTime);
            }
            if (b <= 0 || fuelItems <= 0) {
                current = null;
                return;
            }
            w.removeItems(s.input, b);
            w.removeItems(fuel, fuelItems);
            fi.setSmelting(new ItemStack(s.input, b));
            fi.setFuel(new ItemStack(fuel, fuelItems));
            batch = b;
            batchTaken = 0;
            smeltWait = 0;
            smeltLimit = (double) b * s.cookTime + 600;
            sphase = SPhase.WAIT;
            return;
        }

        // WAIT: collect finished items as they appear
        smeltWait += interval;
        w.progressed();
        ItemStack res = fi.getResult();
        if (!isEmpty(res)) {
            int take = res.getAmount();
            Map<Integer, ItemStack> left = w.backpack().addItem(res.clone());
            int notMoved = 0;
            for (ItemStack l : left.values()) {
                notMoved += l.getAmount();
            }
            int moved = take - notMoved;
            if (moved > 0) {
                batchTaken += moved;
                if (notMoved == 0) {
                    fi.setResult(null);
                } else {
                    ItemStack rest = res.clone();
                    rest.setAmount(notMoved);
                    fi.setResult(rest);
                }
                w.addXp(1);
            } else if (smeltWait > 100 && w.backpack().firstEmpty() == -1) {
                returnLeftovers(w, fi);
                block(w, msg.raw("reason-backpack-full"));
                return;
            }
        }
        if (batchTaken >= batch) {
            returnLeftovers(w, fi);
            smeltedTotal += batch;
            batch = 0;
            sphase = SPhase.LOAD;
            station = null;
            if (smeltedTotal >= s.count) {
                current = null;
            }
        } else if (smeltWait > smeltLimit) {
            returnLeftovers(w, fi);
            block(w, msg.raw("reason-furnace-stuck"));
        }
    }

    private static boolean isEmpty(ItemStack it) {
        return it == null || it.getType().isAir() || it.getAmount() <= 0;
    }

    /** Takes back unused input and fuel from the furnace (only things the worker put there). */
    private void returnLeftovers(Worker w, FurnaceInventory fi) {
        ItemStack in = fi.getSmelting();
        if (!isEmpty(in)) {
            Map<Integer, ItemStack> left = w.backpack().addItem(in.clone());
            fi.setSmelting(left.isEmpty() ? null : left.values().iterator().next());
        }
        ItemStack fuel = fi.getFuel();
        if (!isEmpty(fuel)) {
            Map<Integer, ItemStack> left = w.backpack().addItem(fuel.clone());
            fi.setFuel(left.isEmpty() ? null : left.values().iterator().next());
        }
    }

    // ------------------------------------------------------------------ delivering the finished items

    private void deliver(Worker w, int interval) {
        w.activity("Delivering " + Recipes.pretty(target));
        Messages msg = w.plugin().messages();
        Location chest = w.storage();
        if (chest == null) {
            w.finishTask(this, msg.raw("extra-in-backpack"));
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
        w.finishTask(this, msg.raw("extra-stored"));
    }
}
