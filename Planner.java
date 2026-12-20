package dev.personalworker;

import org.bukkit.Material;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Works out the steps needed to make an item from what is in the backpack:
 * gather raw materials, smelt, craft. Only the first step is executed, then it plans again
 * from the real backpack, so the plan always matches reality (and survives restarts).
 */
final class Planner {
    private Planner() {
    }

    abstract static class Step {
    }

    static final class Gather extends Step {
        final Resource res;
        final int amount;

        Gather(Resource res, int amount) {
            this.res = res;
            this.amount = amount;
        }
    }

    static final class Craft extends Step {
        final Recipe recipe;
        final int times;
        final Material result;
        final boolean needsTable;

        Craft(Recipe recipe, int times, Material result, boolean needsTable) {
            this.recipe = recipe;
            this.times = times;
            this.result = result;
            this.needsTable = needsTable;
        }
    }

    static final class Smelt extends Step {
        final Material input;
        final Material output;
        final int count;
        final int cookTime;

        Smelt(Material input, Material output, int count, int cookTime) {
            this.input = input;
            this.output = output;
            this.count = count;
            this.cookTime = cookTime;
        }
    }

    static final class Place extends Step {
        final Material item;

        Place(Material item) {
            this.item = item;
        }
    }

    static final class Result {
        final List<Step> steps;
        final String fail;

        Result(List<Step> steps, String fail) {
            this.steps = steps;
            this.fail = fail;
        }
    }

    private static final class State {
        Map<Material, Integer> inv = new EnumMap<>(Material.class);
        List<Step> steps = new ArrayList<>();
        Map<ToolType, Integer> harvest = new EnumMap<>(ToolType.class);
        boolean allowGather = true;
        boolean hasTable;
        boolean hasFurnace;
        boolean autoPlace = true;
        int radius = 16;
        String fail;
        // shared by every copy: items currently being resolved (stops loops) and a work budget
        Set<Material> path = new HashSet<>();
        int[] budget = {3000};

        State copy() {
            State c = new State();
            c.inv = new EnumMap<>(Material.class);
            c.inv.putAll(inv);
            c.steps = new ArrayList<>(steps);
            c.harvest = new EnumMap<>(ToolType.class);
            c.harvest.putAll(harvest);
            c.allowGather = allowGather;
            c.hasTable = hasTable;
            c.hasFurnace = hasFurnace;
            c.autoPlace = autoPlace;
            c.radius = radius;
            c.fail = fail;
            c.path = path;
            c.budget = budget;
            return c;
        }

        void adopt(State o) {
            inv = o.inv;
            steps = o.steps;
            harvest = o.harvest;
        }
    }

    static Result plan(Worker w, Material target, int needed) {
        State base = new State();
        for (ItemStack it : w.backpack().getContents()) {
            if (it != null && !it.getType().isAir()) {
                base.inv.merge(it.getType(), it.getAmount(), Integer::sum);
            }
        }
        base.inv.put(target, 0); // 'needed' is what is still missing, so ignore what we already hold
        base.radius = w.plugin().getConfig().getInt("crafting.station-radius", 16);
        base.autoPlace = w.plugin().getConfig().getBoolean("crafting.auto-place-stations", true);
        base.hasTable = w.findStation(m -> m == Material.CRAFTING_TABLE, false, false) != null;
        base.hasFurnace = w.findStation(m -> m == Material.FURNACE, false, false) != null;
        for (ToolType t : ToolType.values()) {
            base.harvest.put(t, w.bestHarvest(t));
        }

        State a = base.copy();
        a.allowGather = false;
        if (resolve(a, target, needed, 0)) {
            return new Result(a.steps, null);
        }
        State b = base.copy();
        b.allowGather = true;
        b.budget[0] = 3000;
        b.path.clear();
        if (resolve(b, target, needed, 0)) {
            return new Result(b.steps, null);
        }
        String why = b.fail != null ? b.fail : (a.fail != null ? a.fail : "I don't know how to make " + Recipes.pretty(target) + ".");
        return new Result(null, why);
    }

    private static boolean resolve(State s, Material m, int count, int depth) {
        if (count <= 0) {
            return true;
        }
        int have = s.inv.getOrDefault(m, 0);
        int use = Math.min(have, count);
        if (use > 0) {
            s.inv.put(m, have - use);
            count -= use;
        }
        if (count <= 0) {
            return true;
        }
        if (depth > 14 || --s.budget[0] < 0) {
            s.fail = "That recipe is too complicated for me.";
            return false;
        }
        if (!s.path.add(m)) {
            return false; // would go in circles
        }
        try {
            Resource r = Resource.byDrop(m);
            if (r != null && s.allowGather) {
                return gather(s, r, count, depth);
            }
            if (trySmelt(s, m, count, depth)) {
                return true;
            }
            if (tryCraft(s, m, count, depth)) {
                return true;
            }
            if (s.fail == null) {
                s.fail = "I don't know how to get " + Recipes.pretty(m) + ".";
            }
            return false;
        } finally {
            s.path.remove(m);
        }
    }

    // ------------------------------------------------------------------ gathering and tools

    private static boolean gather(State s, Resource r, int count, int depth) {
        if (!ensureTool(s, r, depth)) {
            return false;
        }
        s.steps.add(new Gather(r, count));
        return true;
    }

    static int harvestNeeded(Resource r) {
        return switch (r) {
            case IRON, COPPER, LAPIS -> 1;
            case GOLD, REDSTONE, DIAMOND, EMERALD -> 2;
            default -> 0;
        };
    }

    static Material toolFor(ToolType type, int level) {
        if (type != ToolType.PICKAXE) {
            return null;
        }
        String[] names = {"WOODEN_PICKAXE", "STONE_PICKAXE", "IRON_PICKAXE", "DIAMOND_PICKAXE"};
        return Material.matchMaterial(names[Math.max(0, Math.min(3, level))]);
    }

    private static boolean ensureTool(State s, Resource r, int depth) {
        if (!r.toolRequired) {
            return true;
        }
        int need = harvestNeeded(r);
        int have = s.harvest.getOrDefault(r.tool, -1);
        if (have >= need) {
            return true;
        }
        Material tool = toolFor(r.tool, need);
        if (tool == null) {
            s.fail = "I don't know which tool I need.";
            return false;
        }
        if (!resolve(s, tool, 1, depth + 1)) {
            return false;
        }
        s.harvest.put(r.tool, need);
        return true;
    }

    // ------------------------------------------------------------------ smelting

    private static boolean trySmelt(State s, Material m, int count, int depth) {
        List<FurnaceRecipe> rs = Recipes.smeltingFor(m);
        if (rs.isEmpty()) {
            return false;
        }
        if (!s.hasFurnace) {
            if (!s.autoPlace) {
                s.fail = "I need a furnace nearby. Please place one.";
                return false;
            }
            State t0 = s.copy();
            if (!resolve(t0, Material.FURNACE, 1, depth + 1)) {
                s.fail = "I can't get materials for a furnace.";
                return false;
            }
            t0.steps.add(new Place(Material.FURNACE));
            t0.hasFurnace = true;
            s.adopt(t0);
            s.hasFurnace = true;
        }
        for (FurnaceRecipe fr : rs) {
            int out = Math.max(1, fr.getResult().getAmount());
            int inputs = (int) Math.ceil(count / (double) out);
            int cook = Math.max(1, fr.getCookingTime());
            List<Material> cands = new ArrayList<>(Recipes.materialsOf(fr.getInputChoice()));
            cands.sort(Comparator.comparingInt((Material c) -> -s.inv.getOrDefault(c, 0)));
            for (Material in : cands) {
                State t = s.copy();
                if (!resolve(t, in, inputs, depth + 1)) {
                    continue;
                }
                if (!addFuel(t, inputs * cook, depth + 1)) {
                    continue;
                }
                t.steps.add(new Smelt(in, m, inputs, cook));
                s.adopt(t);
                return true;
            }
        }
        return false;
    }

    private static boolean addFuel(State t, int ticks, int depth) {
        int remaining = ticks;
        List<Material> fuels = new ArrayList<>();
        for (Map.Entry<Material, Integer> e : t.inv.entrySet()) {
            if (e.getValue() > 0 && Recipes.fuelTicks(e.getKey()) > 0) {
                fuels.add(e.getKey());
            }
        }
        fuels.sort(Comparator.comparingInt((Material f) -> -Recipes.fuelTicks(f)));
        for (Material f : fuels) {
            int burn = Recipes.fuelTicks(f);
            int have = t.inv.get(f);
            int need = (int) Math.ceil(remaining / (double) burn);
            int use = Math.min(have, need);
            t.inv.put(f, have - use);
            remaining -= use * burn;
            if (remaining <= 0) {
                return true;
            }
        }
        if (!t.allowGather) {
            t.fail = "I have no fuel (coal or wood).";
            return false;
        }
        int coal = (int) Math.ceil(remaining / (double) Recipes.fuelTicks(Material.COAL));
        return resolve(t, Material.COAL, coal, depth + 1);
    }

    // ------------------------------------------------------------------ crafting

    private static boolean tryCraft(State s, Material m, int count, int depth) {
        List<Recipe> rs = Recipes.craftingFor(m);
        if (rs.isEmpty()) {
            return false;
        }
        for (Recipe r : rs) {
            boolean table = Recipes.needsTable(r);
            if (table && !s.hasTable) {
                if (!s.autoPlace) {
                    s.fail = "I need a crafting table nearby. Please place one.";
                    continue;
                }
                State t0 = s.copy();
                if (!resolve(t0, Material.CRAFTING_TABLE, 1, depth + 1)) {
                    s.fail = "I can't get materials for a crafting table.";
                    continue;
                }
                t0.steps.add(new Place(Material.CRAFTING_TABLE));
                t0.hasTable = true;
                s.adopt(t0);
                s.hasTable = true;
            }
            int out = Math.max(1, r.getResult().getAmount());
            int times = (int) Math.ceil(count / (double) out);
            Map<String, Integer> counts = new LinkedHashMap<>();
            Map<String, RecipeChoice> choices = new HashMap<>();
            for (RecipeChoice ch : Recipes.ingredients(r)) {
                String k = Recipes.keyOf(ch);
                counts.merge(k, 1, Integer::sum);
                choices.putIfAbsent(k, ch);
            }
            if (counts.isEmpty()) {
                continue;
            }
            State t = s.copy();
            boolean ok = true;
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                List<Material> cands = Recipes.materialsOf(choices.get(e.getKey()));
                if (cands.isEmpty() || !satisfy(t, cands, e.getValue() * times, depth + 1)) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                if (s.fail == null) {
                    s.fail = t.fail;
                }
                continue;
            }
            t.steps.add(new Craft(r, times, m, table));
            int extra = out * times - count;
            if (extra > 0) {
                t.inv.merge(m, extra, Integer::sum);
            }
            s.adopt(t);
            return true;
        }
        return false;
    }

    /** Gets 'total' items out of a list of acceptable materials: use the backpack first, then make the rest. */
    private static boolean satisfy(State t, List<Material> cands, int total, int depth) {
        int remaining = total;
        for (Material c : cands) {
            int have = t.inv.getOrDefault(c, 0);
            if (have <= 0) {
                continue;
            }
            int use = Math.min(have, remaining);
            t.inv.put(c, have - use);
            remaining -= use;
            if (remaining <= 0) {
                return true;
            }
        }
        boolean originalGather = t.allowGather;
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1 && !originalGather) {
                break;
            }
            for (Material c : cands) {
                State trial = t.copy();
                trial.allowGather = pass == 1;
                if (resolve(trial, c, remaining, depth)) {
                    t.adopt(trial);
                    return true;
                }
            }
        }
        return false;
    }
}
