package dev.personalworker;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Tameable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/** Feeds animals (using real food from the backpack) so they breed the normal Minecraft way. */
final class BreedTask extends Task {
    final EntityType type;
    final int pairs;
    int fed;
    boolean started;
    private Animals current;
    private int waited;
    private final StuckDetector stuck = new StuckDetector();

    BreedTask(EntityType type, int pairs) {
        this.type = type;
        this.pairs = pairs;
    }

    static EntityType parseAnimal(String s) {
        String t = s.toLowerCase(Locale.ROOT).trim();
        if (t.startsWith("cow") || t.startsWith("cattle")) return EntityType.COW;
        if (t.startsWith("sheep")) return EntityType.SHEEP;
        if (t.startsWith("pig")) return EntityType.PIG;
        if (t.startsWith("chicken") || t.startsWith("hen")) return EntityType.CHICKEN;
        return null;
    }

    private List<Material> foods() {
        List<String> names = switch (type) {
            case COW, SHEEP -> List.of("WHEAT");
            case PIG -> List.of("CARROT", "POTATO", "BEETROOT");
            case CHICKEN -> List.of("WHEAT_SEEDS", "BEETROOT_SEEDS", "MELON_SEEDS", "PUMPKIN_SEEDS");
            default -> List.of();
        };
        List<Material> out = new ArrayList<>();
        for (String n : names) {
            Material m = Material.matchMaterial(n);
            if (m != null) {
                out.add(m);
            }
        }
        return out;
    }

    static BreedTask load(ConfigurationSection s) {
        try {
            BreedTask t = new BreedTask(EntityType.valueOf(s.getString("animal", "COW")), Math.max(1, s.getInt("pairs", 1)));
            t.fed = s.getInt("fed", 0);
            t.started = s.getBoolean("started", false);
            t.paused = s.getBoolean("paused", false);
            t.pauseReason = s.getString("pause-reason", "");
            return t;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    @Override
    void save(ConfigurationSection s) {
        s.set("type", "breed");
        s.set("animal", type.name());
        s.set("pairs", pairs);
        s.set("fed", fed);
        s.set("started", started);
        s.set("paused", paused);
        s.set("pause-reason", pauseReason);
    }

    @Override
    String describe() {
        return "Breed " + pairs + " pair(s) of " + type.name().toLowerCase(Locale.ROOT);
    }

    @Override
    String progress() {
        return fed + "/" + (pairs * 2) + " fed";
    }

    @Override
    Material icon() {
        List<Material> f = foods();
        return f.isEmpty() ? Material.WHEAT : f.get(0);
    }

    @Override
    void reset() {
        current = null;
        waited = 0;
        stuck.reset();
    }

    private List<Animals> nearby(Worker w, Location me) {
        FileConfiguration c = w.plugin().getConfig();
        double r = c.getDouble("breeding.radius", 24);
        Location centre = (w.dock != null && LocUtil.sameWorld(w.dock, me)) ? w.dock : me;
        Collection<Entity> list = centre.getWorld().getNearbyEntities(centre, r, r / 2, r,
                e -> e.getType() == type && e instanceof Animals && e.customName() == null && !(e instanceof Tameable));
        List<Animals> out = new ArrayList<>();
        for (Entity e : list) {
            out.add((Animals) e);
        }
        return out;
    }

    @Override
    void tick(Worker w, int interval, double work) {
        Messages msg = w.plugin().messages();
        Location me = w.location();
        if (me == null) {
            return;
        }
        w.wantChunks = true;
        if (!started) {
            started = true;
            w.notifyOwner("task-started", "task", describe());
        }
        List<Material> foods = foods();
        if (foods.isEmpty()) {
            w.blockTask(this, "I can't breed that animal yet.");
            return;
        }
        if (fed >= pairs * 2) {
            w.finishTask(this, "I fed " + fed + " animals. They will breed now.");
            return;
        }
        Material food = null;
        for (Material m : foods) {
            if (w.count(m) > 0) {
                food = m;
                break;
            }
        }
        if (food == null) {
            w.blockTask(this, msg.raw("reason-need-food", "food", Recipes.pretty(foods.get(0)),
                    "amount", pairs * 2 - fed));
            return;
        }
        w.activity("Feeding " + type.name().toLowerCase(Locale.ROOT) + "s");
        if (current == null || current.isDead() || !current.isValid() || current.isLoveMode() || !current.canBreed()) {
            current = null;
            List<Animals> all = nearby(w, me);
            int max = w.plugin().getConfig().getInt("breeding.max-per-type", 16);
            if (all.size() >= max) {
                w.finishTask(this, "There are already " + all.size() + " " + type.name().toLowerCase(Locale.ROOT)
                        + "s around, so I stopped (limit " + max + ").");
                return;
            }
            double best = Double.MAX_VALUE;
            for (Animals a : all) {
                if (!a.isAdult() || !a.canBreed() || a.isLoveMode()) {
                    continue;
                }
                double d = a.getLocation().distanceSquared(me);
                if (d < best) {
                    best = d;
                    current = a;
                }
            }
            if (current == null) {
                if (fed >= 2) {
                    w.finishTask(this, "No more animals are ready. I fed " + fed + ".");
                } else {
                    w.blockTask(this, msg.raw("reason-no-animals", "animal", type.name().toLowerCase(Locale.ROOT)));
                }
                return;
            }
            waited = 0;
            stuck.reset();
        }
        if (!LocUtil.sameWorld(me, current.getLocation()) || me.distanceSquared(current.getLocation()) > 2.6 * 2.6) {
            waited += interval;
            if (!w.isNavigating()) {
                w.followEntity(current);
            }
            if (stuck.update(me, interval, 80) || waited > 600) {
                stuck.reset();
                waited = 0;
                w.teleportTo(current.getLocation());
            }
            return;
        }
        w.stopMoving();
        w.face(current.getLocation().getBlock());
        w.swing();
        if (w.removeItems(food, 1)) {
            current.setLoveModeTicks(600);
            fed++;
            w.addXp(1);
            w.progressed();
        }
        current = null;
    }
}
