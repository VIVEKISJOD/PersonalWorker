package dev.personalworker;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Looks up the server's real crafting and smelting recipes. */
final class Recipes {
    private static Map<Material, List<Recipe>> crafting;
    private static Map<Material, List<FurnaceRecipe>> smelting;

    private Recipes() {
    }

    private static synchronized void ensure() {
        if (crafting != null) {
            return;
        }
        Map<Material, List<Recipe>> c = new HashMap<>();
        Map<Material, List<FurnaceRecipe>> s = new HashMap<>();
        Iterator<Recipe> it = Bukkit.recipeIterator();
        while (it.hasNext()) {
            Recipe r;
            try {
                r = it.next();
            } catch (RuntimeException ex) {
                continue;
            }
            ItemStack res = r.getResult();
            if (res == null || res.getType().isAir()) {
                continue;
            }
            if (r instanceof ShapedRecipe || r instanceof ShapelessRecipe) {
                c.computeIfAbsent(res.getType(), k -> new ArrayList<>()).add(r);
            } else if (r instanceof FurnaceRecipe fr) {
                s.computeIfAbsent(res.getType(), k -> new ArrayList<>()).add(fr);
            }
        }
        crafting = c;
        smelting = s;
    }

    static List<Recipe> craftingFor(Material m) {
        ensure();
        return crafting.getOrDefault(m, List.of());
    }

    static List<FurnaceRecipe> smeltingFor(Material m) {
        ensure();
        return smelting.getOrDefault(m, List.of());
    }

    static List<Material> materialsOf(RecipeChoice c) {
        List<Material> out = new ArrayList<>();
        if (c instanceof RecipeChoice.MaterialChoice mc) {
            out.addAll(mc.getChoices());
        } else if (c instanceof RecipeChoice.ExactChoice ec) {
            for (ItemStack it : ec.getChoices()) {
                out.add(it.getType());
            }
        }
        return out;
    }

    static String keyOf(RecipeChoice c) {
        return materialsOf(c).toString();
    }

    /** Every ingredient slot of a recipe, one entry per item needed. */
    static List<RecipeChoice> ingredients(Recipe r) {
        List<RecipeChoice> out = new ArrayList<>();
        if (r instanceof ShapedRecipe sr) {
            Map<Character, RecipeChoice> map = sr.getChoiceMap();
            for (String row : sr.getShape()) {
                for (char ch : row.toCharArray()) {
                    if (ch == ' ') {
                        continue;
                    }
                    RecipeChoice c = map.get(ch);
                    if (c != null) {
                        out.add(c);
                    }
                }
            }
        } else if (r instanceof ShapelessRecipe sl) {
            out.addAll(sl.getChoiceList());
        }
        return out;
    }

    /** True if the recipe does not fit in the 2x2 grid of the player's own inventory. */
    static boolean needsTable(Recipe r) {
        if (r instanceof ShapedRecipe sr) {
            String[] shape = sr.getShape();
            if (shape.length > 2) {
                return true;
            }
            for (String row : shape) {
                if (row.length() > 2) {
                    return true;
                }
            }
            return false;
        }
        return ingredients(r).size() > 4;
    }

    /** How long this item burns in a furnace, in ticks (0 = not used as fuel by the worker). */
    static int fuelTicks(Material m) {
        String n = m.name();
        if (n.equals("COAL") || n.equals("CHARCOAL")) return 1600;
        if (n.equals("COAL_BLOCK")) return 16000;
        if (n.equals("BLAZE_ROD")) return 2400;
        if (n.equals("DRIED_KELP_BLOCK")) return 4000;
        if (n.equals("STICK")) return 100;
        if (Tag.LOGS.isTagged(m) || Tag.PLANKS.isTagged(m)) return 300;
        return 0;
    }

    static String pretty(Material m) {
        return m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /** Turns "iron ingots" into IRON_INGOT, or null. */
    static Material parseItem(String input) {
        if (input == null) {
            return null;
        }
        String s = input.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
        for (String strip : new String[]{"some ", "more ", "of ", "the ", "a ", "an "}) {
            if (s.startsWith(strip)) {
                s = s.substring(strip.length());
            }
        }
        String base = s.replace(' ', '_').toUpperCase(Locale.ROOT);
        String[] tries = {base, base.endsWith("S") ? base.substring(0, base.length() - 1) : base,
                base.endsWith("ES") ? base.substring(0, base.length() - 2) : base};
        for (String t : tries) {
            Material m = Material.matchMaterial(t);
            if (m != null && m.isItem() && !m.isAir()) {
                return m;
            }
        }
        return null;
    }

    /** True if the worker has some way to get this item (mine, smelt or craft it). */
    static boolean canMake(Material m) {
        return Resource.byDrop(m) != null || !craftingFor(m).isEmpty() || !smeltingFor(m).isEmpty();
    }
}
