package dev.personalworker;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/** What the worker knows how to collect in Phase 1. */
enum Resource {
    WOOD("wood", "wood", "OAK_LOG", ToolType.AXE, false,
            m -> Tag.LOGS.isTagged(m), m -> Tag.LOGS.isTagged(m),
            "log", "logs", "tree", "trees", "wood logs", "oak", "oak logs"),
    STONE("stone", "stone (cobblestone)", "COBBLESTONE", ToolType.PICKAXE, true,
            mats("STONE"), mats("COBBLESTONE"),
            "cobblestone", "cobble", "rock"),
    COAL("coal", "coal", "COAL", ToolType.PICKAXE, true,
            mats("COAL_ORE", "DEEPSLATE_COAL_ORE"), mats("COAL"),
            "coal ore"),
    IRON("iron", "raw iron", "RAW_IRON", ToolType.PICKAXE, true,
            mats("IRON_ORE", "DEEPSLATE_IRON_ORE"), mats("RAW_IRON"),
            "iron ore", "raw iron"),
    COPPER("copper", "raw copper", "RAW_COPPER", ToolType.PICKAXE, true,
            mats("COPPER_ORE", "DEEPSLATE_COPPER_ORE"), mats("RAW_COPPER"),
            "copper ore", "raw copper"),
    GOLD("gold", "raw gold", "RAW_GOLD", ToolType.PICKAXE, true,
            mats("GOLD_ORE", "DEEPSLATE_GOLD_ORE"), mats("RAW_GOLD"),
            "gold ore", "raw gold"),
    REDSTONE("redstone", "redstone dust", "REDSTONE", ToolType.PICKAXE, true,
            mats("REDSTONE_ORE", "DEEPSLATE_REDSTONE_ORE"), mats("REDSTONE"),
            "redstone dust", "redstone ore"),
    LAPIS("lapis", "lapis lazuli", "LAPIS_LAZULI", ToolType.PICKAXE, true,
            mats("LAPIS_ORE", "DEEPSLATE_LAPIS_ORE"), mats("LAPIS_LAZULI"),
            "lapis lazuli", "lapis ore"),
    DIAMOND("diamond", "diamonds", "DIAMOND", ToolType.PICKAXE, true,
            mats("DIAMOND_ORE", "DEEPSLATE_DIAMOND_ORE"), mats("DIAMOND"),
            "diamond ore"),
    EMERALD("emerald", "emeralds", "EMERALD", ToolType.PICKAXE, true,
            mats("EMERALD_ORE", "DEEPSLATE_EMERALD_ORE"), mats("EMERALD"),
            "emerald ore"),
    SAND("sand", "sand", "SAND", ToolType.SHOVEL, false,
            mats("SAND"), mats("SAND"),
            "sands"),
    DIRT("dirt", "dirt", "DIRT", ToolType.SHOVEL, false,
            mats("DIRT", "GRASS_BLOCK"), mats("DIRT"),
            "soil", "grass"),
    CANE("sugarcane", "sugar cane", "SUGAR_CANE", ToolType.SHOVEL, false,
            mats("SUGAR_CANE"), mats("SUGAR_CANE"),
            "sugar cane", "sugarcane", "reeds", "cane"),
    COBBLEGEN("cobblegen", "cobblestone from a generator", "COBBLESTONE", ToolType.PICKAXE, true,
            mats("COBBLESTONE"), mats("COBBLESTONE"),
            "cobble generator", "generator", "stone farm", "cobblestone farm", "cobblegen");

    final String key;
    final String display;
    private final String icon;
    final ToolType tool;
    final boolean toolRequired;
    private final Predicate<Material> blocks;
    private final Predicate<Material> drops;
    private final List<String> aliases;

    Resource(String key, String display, String icon, ToolType tool, boolean toolRequired,
             Predicate<Material> blocks, Predicate<Material> drops, String... aliases) {
        this.key = key;
        this.display = display;
        this.icon = icon;
        this.tool = tool;
        this.toolRequired = toolRequired;
        this.blocks = blocks;
        this.drops = drops;
        this.aliases = Arrays.asList(aliases);
    }

    private static Predicate<Material> mats(String... names) {
        Set<Material> set = EnumSet.noneOf(Material.class);
        for (String n : names) {
            Material m = Material.matchMaterial(n);
            if (m != null) {
                set.add(m);
            }
        }
        return set::contains;
    }

    /** Height at which this ore is common (-999 = not an underground ore, so look on the surface). */
    int digY() {
        return switch (this) {
            case COAL, COPPER -> 45;
            case IRON -> 15;
            case LAPIS -> 0;
            case GOLD -> -16;
            case REDSTONE, DIAMOND -> -58;
            default -> -999;
        };
    }

    /** Block-level test: a generator only counts the cobblestone that touches both water and lava. */
    boolean isBlockAt(org.bukkit.block.Block b) {
        if (!blocks.test(b.getType())) {
            return false;
        }
        return this != COBBLEGEN || Nav.touchesBoth(b);
    }

    boolean isBlock(Material m) {
        return blocks.test(m);
    }

    boolean isDrop(Material m) {
        return drops.test(m);
    }

    int count(Inventory inv) {
        int n = 0;
        for (ItemStack it : inv.getContents()) {
            if (it != null && drops.test(it.getType())) {
                n += it.getAmount();
            }
        }
        return n;
    }

    Material iconMaterial() {
        Material m = Material.matchMaterial(icon);
        return m == null ? Material.PAPER : m;
    }

    private boolean matches(String s) {
        return key.equals(s) || aliases.contains(s);
    }

    /** Turns text like "iron ores" or "Diamonds" into a Resource, or null. */
    static Resource parse(String input) {
        if (input == null) {
            return null;
        }
        String s = input.toLowerCase(Locale.ROOT).replace('_', ' ').trim().replaceAll("\\s+", " ");
        boolean again = true;
        while (again) {
            again = false;
            for (String strip : new String[]{"some ", "more ", "of ", "the ", "all "}) {
                if (s.startsWith(strip)) {
                    s = s.substring(strip.length());
                    again = true;
                }
            }
        }
        for (Resource r : values()) {
            if (r.matches(s)) {
                return r;
            }
        }
        if (s.endsWith("s")) {
            String t = s.substring(0, s.length() - 1);
            for (Resource r : values()) {
                if (r.matches(t)) {
                    return r;
                }
            }
        }
        if (s.contains("log") || s.contains("wood")) {
            return WOOD;
        }
        return null;
    }

    /** The resource whose mined drops include this item, or null. */
    static Resource byDrop(Material m) {
        for (Resource r : values()) {
            if (r.drops.test(m)) {
                return r;
            }
        }
        return null;
    }

    static List<String> keys() {
        List<String> out = new ArrayList<>();
        for (Resource r : values()) {
            out.add(r.key);
        }
        return out;
    }
}

/** Which tool is best for a resource. */
enum ToolType {
    PICKAXE("pickaxe", "_PICKAXE"),
    AXE("axe", "_AXE"),
    SHOVEL("shovel", "_SHOVEL");

    final String label;
    final String suffix;

    ToolType(String label, String suffix) {
        this.label = label;
        this.suffix = suffix;
    }
}
