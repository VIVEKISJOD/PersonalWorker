package dev.personalworker;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.concurrent.ThreadLocalRandom;

/** Protects the owner or a guard post from hostile mobs. Never attacks players. */
final class Combat {
    private final PersonalWorkerPlugin plugin;

    Combat(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    static int weaponDamage(Material m) {
        String n = m.name();
        if (n.endsWith("_SWORD")) {
            if (n.startsWith("NETHERITE")) return 8;
            if (n.startsWith("DIAMOND")) return 7;
            if (n.startsWith("IRON")) return 6;
            if (n.startsWith("COPPER") || n.startsWith("STONE")) return 5;
            return 4;
        }
        if (n.endsWith("_AXE")) {
            if (n.startsWith("NETHERITE")) return 7;
            if (n.startsWith("DIAMOND") || n.startsWith("IRON")) return 6;
            return 4;
        }
        return 0;
    }

    private static boolean hostile(Entity e) {
        if (!(e instanceof LivingEntity le) || le.isDead() || e instanceof Player) {
            return false;
        }
        EntityType t = e.getType();
        if (t == EntityType.ENDERMAN || t == EntityType.ZOMBIFIED_PIGLIN) {
            return false;
        }
        return e instanceof Monster || e instanceof Slime || e instanceof Phantom;
    }

    /** Returns true while the worker is busy fighting (so tasks wait). */
    boolean tick(Worker w, int interval) {
        CombatMode mode = w.combat;
        Entity self = w.entity();
        if (mode == CombatMode.PASSIVE || self == null) {
            return false;
        }
        FileConfiguration c = plugin.getConfig();
        w.combatScan += interval;
        w.attackCooldown = Math.max(0, w.attackCooldown - interval);

        // pick up drops after a kill
        if (w.pickupDelay > 0) {
            w.pickupDelay -= interval;
            if (w.pickupDelay <= 0) {
                pickup(w, self.getLocation());
            }
        }

        LivingEntity t = w.combatTarget;
        if (t != null && (t.isDead() || !t.isValid() || !t.getWorld().equals(self.getWorld())
                || tooFar(w, t, c))) {
            w.combatTarget = null;
            t = null;
        }
        if (t == null && w.combatScan >= 10) {
            w.combatScan = 0;
            t = findTarget(w, mode, self, c);
            w.combatTarget = t;
        }
        if (t == null) {
            return idle(w, mode, interval, c);
        }

        w.activity("Fighting a " + t.getType().name().toLowerCase().replace('_', ' '));
        Location me = self.getLocation();
        if (me.distanceSquared(t.getLocation()) > 2.7 * 2.7) {
            if (!w.isNavigating()) {
                w.followEntity(t);
            }
            return true;
        }
        w.stopMoving();
        int slot = w.bestWeaponSlot();
        if (slot >= 0) {
            w.showHand(w.backpack().getItem(slot).getType());
        }
        if (w.attackCooldown <= 0) {
            double dmg = c.getDouble("combat.base-damage", 2.0);
            if (slot >= 0) {
                dmg += weaponDamage(w.backpack().getItem(slot).getType());
            }
            w.face(t.getLocation().getBlock());
            w.swing();
            t.damage(dmg, self);
            w.attackCooldown = c.getInt("combat.attack-cooldown-ticks", 12);
            w.progressed();
            if (t.isDead()) {
                w.addXp(c.getInt("combat.xp-per-kill", 3));
                w.combatTarget = null;
                w.pickupDelay = 12;
            }
        }
        return true;
    }

    private boolean tooFar(Worker w, LivingEntity t, FileConfiguration c) {
        Location centre = centre(w, w.combat, c);
        double leash = radius(w.combat, c) + 4;
        return centre == null || !LocUtil.sameWorld(centre, t.getLocation())
                || centre.distanceSquared(t.getLocation()) > leash * leash;
    }

    private Location centre(Worker w, CombatMode mode, FileConfiguration c) {
        Entity self = w.entity();
        if (mode == CombatMode.BODYGUARD) {
            Player p = w.owner();
            return p != null ? p.getLocation() : null;
        }
        if (w.activeTask() != null && self != null) {
            return self.getLocation(); // busy with a task: defend where it is working
        }
        if (w.guardPost != null) {
            return w.guardPost;
        }
        return w.dock != null ? w.dock : (self != null ? self.getLocation() : null);
    }

    private double radius(CombatMode mode, FileConfiguration c) {
        return mode == CombatMode.BODYGUARD ? c.getDouble("combat.bodyguard-radius", 10)
                : c.getDouble("combat.guard-radius", 5);
    }

    private LivingEntity findTarget(Worker w, CombatMode mode, Entity self, FileConfiguration c) {
        Location centre = centre(w, mode, c);
        if (centre == null || centre.getWorld() == null) {
            return null;
        }
        double r = radius(mode, c);
        Collection<Entity> list = centre.getWorld().getNearbyEntities(centre, r, r, r, Combat::hostile);
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : list) {
            double d = e.getLocation().distanceSquared(self.getLocation());
            if (d < bestD) {
                bestD = d;
                best = (LivingEntity) e;
            }
        }
        return best;
    }

    /** No enemy: a guard returns to its post and walks around it. */
    private boolean idle(Worker w, CombatMode mode, int interval, FileConfiguration c) {
        if (mode != CombatMode.GUARD || w.activeTask() != null || w.mode != Worker.Mode.IDLE) {
            return false;
        }
        Location post = w.guardPost != null ? w.guardPost : w.dock;
        Location me = w.location();
        if (post == null || me == null) {
            return false;
        }
        w.activity("Guarding my post");
        if (!LocUtil.sameWorld(me, post)) {
            w.teleportTo(post);
            return false;
        }
        double r = c.getDouble("combat.guard-radius", 5);
        if (me.distanceSquared(post) > r * r) {
            if (!w.isNavigating()) {
                w.navigateTo(post);
            }
            return false;
        }
        long now = System.currentTimeMillis();
        if (now > w.nextPatrolMs && !w.isNavigating()) {
            w.nextPatrolMs = now + 6000 + ThreadLocalRandom.current().nextInt(6000);
            World world = post.getWorld();
            double a = ThreadLocalRandom.current().nextDouble() * Math.PI * 2;
            double d = ThreadLocalRandom.current().nextDouble() * Math.max(1, r - 1);
            int x = (int) Math.floor(post.getX() + Math.cos(a) * d);
            int z = (int) Math.floor(post.getZ() + Math.sin(a) * d);
            int y = post.getBlockY();
            for (int dy = 2; dy >= -2; dy--) {
                if (Nav.standable(world.getBlockAt(x, y + dy, z))) {
                    w.navigateTo(new Location(world, x + 0.5, y + dy, z + 0.5));
                    break;
                }
            }
        }
        return false;
    }

    private void pickup(Worker w, Location where) {
        for (Entity e : where.getWorld().getNearbyEntities(where, 4, 3, 4, x -> x instanceof Item)) {
            Item item = (Item) e;
            ItemStack stack = item.getItemStack();
            if (w.canFit(stack)) {
                w.backpack().addItem(stack);
                item.remove();
            }
        }
    }
}

enum CombatMode {
    PASSIVE, BODYGUARD, GUARD;

    static CombatMode parse(String s) {
        String t = s.toLowerCase().trim();
        if (t.startsWith("bodyguard") || t.startsWith("body") || t.equals("protect")) return BODYGUARD;
        if (t.startsWith("guard") || t.startsWith("base")) return GUARD;
        if (t.startsWith("passive") || t.equals("off") || t.equals("none")) return PASSIVE;
        return null;
    }
}
