package dev.personalworker;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A building design: a 3D grid of blocks. null = leave alone, AIR = clear it, anything else = place it.
 * x = width, y = height (0 is the floor), z = depth (the door is on the z=0 side).
 */
final class Blueprint {
    final String name;
    final int sx;
    final int sy;
    final int sz;
    private final Material[] cells;
    private final BlockData[] data;

    Blueprint(String name, int sx, int sy, int sz) {
        this.name = name;
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.cells = new Material[sx * sy * sz];
        this.data = new BlockData[sx * sy * sz];
    }

    private int idx(int x, int y, int z) {
        return (y * sz + z) * sx + x;
    }

    boolean inside(int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < sx && y < sy && z < sz;
    }

    void set(int x, int y, int z, Material m) {
        if (inside(x, y, z)) {
            cells[idx(x, y, z)] = m;
        }
    }

    /** A block with extra settings, for example a ladder facing east. */
    void setData(int x, int y, int z, BlockData d) {
        if (inside(x, y, z)) {
            cells[idx(x, y, z)] = d.getMaterial();
            data[idx(x, y, z)] = d;
        }
    }

    BlockData getData(int x, int y, int z) {
        return inside(x, y, z) ? data[idx(x, y, z)] : null;
    }

    Material get(int x, int y, int z) {
        return inside(x, y, z) ? cells[idx(x, y, z)] : null;
    }

    void fill(int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
            for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
                    set(x, y, z, m);
                }
            }
        }
    }

    /** A box with only its outer faces filled. */
    void shell(int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        for (int y = y1; y <= y2; y++) {
            for (int z = z1; z <= z2; z++) {
                for (int x = x1; x <= x2; x++) {
                    if (x == x1 || x == x2 || z == z1 || z == z2 || y == y1 || y == y2) {
                        set(x, y, z, m);
                    }
                }
            }
        }
    }

    /** A rectangular wall ring at one height. */
    void ring(int y, int x1, int z1, int x2, int z2, Material m) {
        for (int x = x1; x <= x2; x++) {
            set(x, y, z1, m);
            set(x, y, z2, m);
        }
        for (int z = z1; z <= z2; z++) {
            set(x1, y, z, m);
            set(x2, y, z, m);
        }
    }

    int count() {
        int n = 0;
        for (Material m : cells) {
            if (m != null) {
                n++;
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ built-in designs

    static final List<String> DESIGNS = List.of("cottage", "tower", "mansion", "castle");

    private static Material mat(String name, Material fallback) {
        Material m = Material.matchMaterial(name);
        return m == null ? fallback : m;
    }

    /** Makes one of the built-in designs. 'tier' 1-4 makes it bigger. Returns null for an unknown design. */
    static Blueprint generate(String design, int tier, String woodType) {
        String wood = woodType == null || woodType.isBlank() ? "OAK" : woodType.toUpperCase(Locale.ROOT);
        Material planks = mat(wood + "_PLANKS", Material.OAK_PLANKS);
        Material log = mat(wood + "_LOG", Material.OAK_LOG);
        Material stone = Material.COBBLESTONE;
        Material glass = Material.GLASS;
        Material air = Material.AIR;
        int t = Math.max(1, Math.min(4, tier));
        switch (design.toLowerCase(Locale.ROOT)) {
            case "cottage" -> {
                int n = 5 + 2 * t;
                Blueprint b = new Blueprint("cottage", n, 5 + (n + 1) / 2, n);
                b.fill(0, 0, 0, n - 1, 0, n - 1, planks);
                for (int y = 1; y <= 4; y++) {
                    b.ring(y, 0, 0, n - 1, n - 1, stone);
                    b.set(0, y, 0, log);
                    b.set(n - 1, y, 0, log);
                    b.set(0, y, n - 1, log);
                    b.set(n - 1, y, n - 1, log);
                }
                b.fill(1, 1, 1, n - 2, 4, n - 2, air);
                b.set(n / 2, 1, 0, air);
                b.set(n / 2, 2, 0, air);
                b.set(n / 2, 2, n - 1, glass);
                b.set(0, 2, n / 2, glass);
                b.set(n - 1, 2, n / 2, glass);
                b.set(1, 2, 0, glass);
                b.set(n - 2, 2, 0, glass);
                for (int k = 0; k <= n / 2; k++) {
                    b.fill(k, 5 + k, k, n - 1 - k, 5 + k, n - 1 - k, planks);
                }
                return b;
            }
            case "tower" -> {
                int n = 5 + 2 * t;
                int h = 12 + 6 * t;
                Blueprint b = new Blueprint("tower", n, h + 3, n);
                b.fill(0, 0, 0, n - 1, 0, n - 1, planks);
                for (int y = 1; y <= h; y++) {
                    b.ring(y, 0, 0, n - 1, n - 1, stone);
                    b.set(0, y, 0, log);
                    b.set(n - 1, y, 0, log);
                    b.set(0, y, n - 1, log);
                    b.set(n - 1, y, n - 1, log);
                }
                b.fill(1, 1, 1, n - 2, h, n - 2, air);
                b.set(n / 2, 1, 0, air);
                b.set(n / 2, 2, 0, air);
                for (int y = 5; y < h - 2; y += 5) {
                    b.set(n / 2, y, n - 1, glass);
                    b.set(0, y, n / 2, glass);
                    b.set(n - 1, y, n / 2, glass);
                }
                b.fill(0, h + 1, 0, n - 1, h + 1, n - 1, planks);
                for (int x = 0; x < n; x++) {
                    for (int z = 0; z < n; z++) {
                        boolean rim = x == 0 || z == 0 || x == n - 1 || z == n - 1;
                        if (rim && (x + z) % 2 == 0) {
                            b.set(x, h + 2, z, stone);
                        }
                    }
                }
                return b;
            }
            case "mansion" -> {
                int w = 9 + 4 * t;
                int d = 7 + 2 * t;
                Blueprint b = new Blueprint("mansion", w, 11 + (d + 1) / 2, d);
                b.fill(0, 0, 0, w - 1, 0, d - 1, planks);
                for (int y = 1; y <= 9; y++) {
                    if (y == 5) {
                        continue;
                    }
                    b.ring(y, 0, 0, w - 1, d - 1, stone);
                    b.set(0, y, 0, log);
                    b.set(w - 1, y, 0, log);
                    b.set(0, y, d - 1, log);
                    b.set(w - 1, y, d - 1, log);
                }
                b.ring(5, 0, 0, w - 1, d - 1, log);
                b.fill(1, 1, 1, w - 2, 4, d - 2, air);
                b.fill(1, 5, 1, w - 2, 5, d - 2, planks);
                b.fill(1, 6, 1, w - 2, 9, d - 2, air);
                for (int x = 2; x < w - 2; x += 3) {
                    for (int y : new int[]{2, 7}) {
                        b.set(x, y, d - 1, glass);
                        if (x != w / 2 || y != 2) {
                            b.set(x, y, 0, glass);
                        }
                    }
                }
                for (int z = 2; z < d - 2; z += 3) {
                    for (int y : new int[]{2, 7}) {
                        b.set(0, y, z, glass);
                        b.set(w - 1, y, z, glass);
                    }
                }
                b.set(w / 2, 1, 0, air);
                b.set(w / 2, 2, 0, air);
                for (int k = 0; k <= (d + 1) / 2; k++) {
                    b.fill(0, 10 + k, k, w - 1, 10 + k, d - 1 - k, planks);
                }
                return b;
            }
            case "castle" -> {
                int n = 21 + 10 * t;
                int wallH = 7;
                Blueprint b = new Blueprint("castle", n, 18, n);
                b.fill(1, 1, 1, n - 2, 12, n - 2, air);
                for (int y = 1; y <= wallH; y++) {
                    b.ring(y, 0, 0, n - 1, n - 1, stone);
                    b.ring(y, 1, 1, n - 2, n - 2, stone);
                }
                for (int x = 0; x < n; x++) {
                    for (int z : new int[]{0, n - 1}) {
                        if (x % 2 == 0) {
                            b.set(x, wallH + 1, z, stone);
                        }
                    }
                }
                for (int z = 0; z < n; z++) {
                    for (int x : new int[]{0, n - 1}) {
                        if (z % 2 == 0) {
                            b.set(x, wallH + 1, z, stone);
                        }
                    }
                }
                int[][] corners = {{0, 0}, {n - 7, 0}, {0, n - 7}, {n - 7, n - 7}};
                for (int[] c : corners) {
                    for (int y = 1; y <= 12; y++) {
                        b.ring(y, c[0], c[1], c[0] + 6, c[1] + 6, stone);
                    }
                    b.fill(c[0] + 1, 1, c[1] + 1, c[0] + 5, 12, c[1] + 5, air);
                    b.fill(c[0], 13, c[1], c[0] + 6, 13, c[1] + 6, planks);
                    for (int i = 0; i <= 6; i += 2) {
                        b.set(c[0] + i, 14, c[1], stone);
                        b.set(c[0] + i, 14, c[1] + 6, stone);
                        b.set(c[0], 14, c[1] + i, stone);
                        b.set(c[0] + 6, 14, c[1] + i, stone);
                    }
                }
                int gx = n / 2;
                for (int y = 1; y <= 4; y++) {
                    for (int x = gx - 1; x <= gx + 1; x++) {
                        b.set(x, y, 0, air);
                        b.set(x, y, 1, air);
                    }
                }
                int k0 = (n - 11) / 2;
                int kz = k0 + 3;
                b.fill(k0, 0, kz, k0 + 10, 0, kz + 10, planks);
                for (int y = 1; y <= 14; y++) {
                    b.ring(y, k0, kz, k0 + 10, kz + 10, stone);
                }
                b.fill(k0 + 1, 1, kz + 1, k0 + 9, 14, kz + 9, air);
                b.set(k0 + 5, 1, kz, air);
                b.set(k0 + 5, 2, kz, air);
                b.fill(k0, 15, kz, k0 + 10, 15, kz + 10, planks);
                for (int i = 0; i <= 10; i += 2) {
                    b.set(k0 + i, 16, kz, stone);
                    b.set(k0 + i, 16, kz + 10, stone);
                    b.set(k0, 16, kz + i, stone);
                    b.set(k0 + 10, 16, kz + i, stone);
                }
                return b;
            }
            default -> {
                return null;
            }
        }
    }

    // ------------------------------------------------------------------ blueprints written by players

    /**
     * Reads plugins/PersonalWorker/blueprints/NAME.yml. Format:
     * palette: {W: OAK_PLANKS, S: COBBLESTONE}   layers: list of levels from the floor up,
     * each level is a list of rows (z) made of characters (x). '.' = leave alone, '_' = clear.
     */
    static Blueprint load(File file) {
        try {
            YamlConfiguration yc = YamlConfiguration.loadConfiguration(file);
            ConfigurationSection pal = yc.getConfigurationSection("palette");
            List<?> layers = yc.getList("layers");
            if (pal == null || layers == null || layers.isEmpty()) {
                return null;
            }
            java.util.Map<Character, Object> resolved = new java.util.HashMap<>();
            for (String key : pal.getKeys(false)) {
                String value = pal.getString(key);
                if (key.length() != 1 || value == null) {
                    continue;
                }
                Material pm = Material.matchMaterial(value);
                if (pm != null && !value.contains("[")) {
                    resolved.put(key.charAt(0), pm);
                    continue;
                }
                try {
                    String v = value.contains(":") ? value : "minecraft:" + value.toLowerCase(Locale.ROOT);
                    resolved.put(key.charAt(0), Bukkit.createBlockData(v));
                } catch (IllegalArgumentException ex) {
                    // unknown block: ignored, the cell stays empty
                }
            }
            int sy = layers.size();
            int sz = 0;
            int sx = 0;
            List<List<String>> rows = new ArrayList<>();
            for (Object layer : layers) {
                List<String> r = new ArrayList<>();
                if (layer instanceof List<?> l) {
                    for (Object o : l) {
                        r.add(String.valueOf(o));
                    }
                }
                rows.add(r);
                sz = Math.max(sz, r.size());
                for (String row : r) {
                    sx = Math.max(sx, row.length());
                }
            }
            if (sx == 0 || sz == 0) {
                return null;
            }
            String name = file.getName().replaceFirst("\\.yml$", "");
            Blueprint b = new Blueprint(name, sx, sy, sz);
            for (int y = 0; y < sy; y++) {
                List<String> r = rows.get(y);
                for (int z = 0; z < r.size(); z++) {
                    String row = r.get(z);
                    for (int x = 0; x < row.length(); x++) {
                        char ch = row.charAt(x);
                        if (ch == '.' || ch == ' ') {
                            continue;
                        }
                        if (ch == '_') {
                            b.set(x, y, z, Material.AIR);
                            continue;
                        }
                        Object o = resolved.get(ch);
                        if (o instanceof Material m && m.isBlock()) {
                            b.set(x, y, z, m);
                        } else if (o instanceof BlockData bd) {
                            b.setData(x, y, z, bd);
                        }
                    }
                }
            }
            return b;
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
