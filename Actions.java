package dev.personalworker;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;

/** Things a player can ask the worker to do. The commands, the GUI and the chat parser all call these. */
final class Actions {
    private Actions() {
    }

    static void follow(Player p, Worker w) {
        w.setMode(Worker.Mode.FOLLOW);
        w.plugin().messages().send(p, "follow-on");
    }

    static void stay(Player p, Worker w) {
        w.setMode(Worker.Mode.IDLE);
        w.plugin().messages().send(p, "stay-on");
    }

    static void home(Player p, Worker w) {
        if (w.dock == null) {
            w.plugin().messages().send(p, "dock-missing");
            return;
        }
        w.setMode(Worker.Mode.HOME);
        w.plugin().messages().send(p, "going-home");
    }

    static void come(Player p, Worker w) {
        w.gotoLocation = p.getLocation().clone();
        w.setMode(Worker.Mode.GOTO);
        w.plugin().messages().send(p, "coming");
    }

    static void setDock(Player p, Worker w) {
        w.dock = p.getLocation().clone();
        w.plugin().messages().send(p, "dock-set", "pos", LocUtil.fmt(w.dock));
    }

    static void setStorage(Player p, Worker w) {
        Messages msg = w.plugin().messages();
        Block b = p.getTargetBlockExact(6);
        if (b == null || !(b.getState() instanceof Container)) {
            msg.send(p, "storage-look");
            return;
        }
        double max = w.plugin().getConfig().getDouble("dock.max-storage-distance", 48);
        if (w.dock != null && LocUtil.sameWorld(w.dock, b.getLocation())
                && w.dock.distanceSquared(b.getLocation()) > max * max) {
            msg.send(p, "storage-far", "max", (int) max);
            return;
        }
        if (!w.plugin().protection().canOpen(p, b)) {
            msg.send(p, "storage-denied");
            return;
        }
        w.storage = b.getLocation();
        msg.send(p, "storage-set", "type", b.getType().name().toLowerCase().replace('_', ' '),
                "pos", LocUtil.fmt(w.storage));
    }

    static void clearStorage(Player p, Worker w) {
        w.storage = null;
        w.plugin().messages().send(p, "storage-cleared");
    }

    static boolean addCollect(Player p, Worker w, Resource r, int amount, boolean urgent) {
        PersonalWorkerPlugin plugin = w.plugin();
        Messages msg = plugin.messages();
        int max = plugin.getConfig().getInt("limits.max-collect-amount", 2304);
        if (amount < 1 || amount > max) {
            msg.send(p, "bad-amount", "max", max);
            return false;
        }
        CollectTask t = new CollectTask(r, amount);
        if (!w.addTask(t, urgent)) {
            msg.send(p, "task-queue-full", "max", plugin.getConfig().getInt("limits.max-tasks", 10));
            return false;
        }
        msg.send(p, urgent ? "task-added-urgent" : "task-added", "task", t.describe(),
                "pos", w.tasks.indexOf(t) + 1);
        return true;
    }

    static boolean addMake(Player p, Worker w, Material item, int amount, boolean urgent) {
        PersonalWorkerPlugin plugin = w.plugin();
        Messages msg = plugin.messages();
        int max = plugin.getConfig().getInt("limits.max-collect-amount", 2304);
        if (amount < 1 || amount > max) {
            msg.send(p, "bad-amount", "max", max);
            return false;
        }
        if (!Recipes.canMake(item)) {
            msg.send(p, "cant-make", "item", Recipes.pretty(item));
            return false;
        }
        MakeTask t = new MakeTask(item, amount);
        if (!w.addTask(t, urgent)) {
            msg.send(p, "task-queue-full", "max", plugin.getConfig().getInt("limits.max-tasks", 10));
            return false;
        }
        msg.send(p, urgent ? "task-added-urgent" : "task-added", "task", t.describe(),
                "pos", w.tasks.indexOf(t) + 1);
        return true;
    }

    static void clearTasks(Player p, Worker w) {
        int n = w.tasks.size();
        w.cancelAll();
        w.plugin().messages().send(p, "tasks-cleared", "count", n);
    }

    static void setCombat(Player p, Worker w, CombatMode mode) {
        w.combat = mode;
        w.combatTarget = null;
        w.plugin().messages().send(p, "combat-set", "mode", mode.name().toLowerCase());
    }

    /** The worker stands guard at the player's position and fights hostile mobs within a few blocks. */
    static void guard(Player p, Worker w) {
        w.guardPost = p.getLocation().clone();
        w.combat = CombatMode.GUARD;
        w.combatTarget = null;
        w.gotoLocation = p.getLocation().clone();
        w.setMode(Worker.Mode.GOTO);
        w.plugin().messages().send(p, "guard-set", "radius",
                (int) w.plugin().getConfig().getDouble("combat.guard-radius", 5), "pos", LocUtil.fmt(w.guardPost));
    }

    static boolean addFarm(Player p, Worker w, String crop) {
        FarmTask t = new FarmTask(crop);
        if (!w.addTask(t, false)) {
            w.plugin().messages().send(p, "task-queue-full", "max", w.plugin().getConfig().getInt("limits.max-tasks", 10));
            return false;
        }
        w.plugin().messages().send(p, "task-added", "task", t.describe(), "pos", w.tasks.indexOf(t) + 1);
        return true;
    }

    static boolean addBreed(Player p, Worker w, org.bukkit.entity.EntityType type, int pairs) {
        BreedTask t = new BreedTask(type, pairs);
        if (!w.addTask(t, false)) {
            w.plugin().messages().send(p, "task-queue-full", "max", w.plugin().getConfig().getInt("limits.max-tasks", 10));
            return false;
        }
        w.plugin().messages().send(p, "task-added", "task", t.describe(), "pos", w.tasks.indexOf(t) + 1);
        return true;
    }

    /** Queues an iron pickaxe, axe, shovel and sword. The worker finds and makes everything itself. */
    static void gear(Player p, Worker w) {
        for (String n : new String[]{"IRON_PICKAXE", "IRON_AXE", "IRON_SHOVEL", "IRON_SWORD"}) {
            Material m = Material.matchMaterial(n);
            if (m != null && w.count(m) == 0) {
                addMake(p, w, m, 1, false);
            }
        }
    }

    static void togglePanel(Player p, Worker w, Boolean on) {
        w.panel = on != null ? on : !w.panel;
        if (!w.panel) {
            w.plugin().panel().hide(p);
        }
        w.plugin().messages().send(p, w.panel ? "panel-on" : "panel-off");
    }

    static void status(Player p, Worker w) {
        Messages msg = w.plugin().messages();
        msg.sendPlain(p, "status-header", "owner", w.ownerName);
        for (String line : w.statusLines()) {
            msg.sendText(p, " " + line);
        }
    }

    static void listTasks(Player p, Worker w) {
        Messages msg = w.plugin().messages();
        if (w.tasks.isEmpty()) {
            msg.send(p, "tasks-empty");
            return;
        }
        msg.sendPlain(p, "tasks-header");
        int i = 1;
        for (Task t : w.tasks) {
            msg.sendPlain(p, "task-line", "pos", i++, "task", t.describe(),
                    "progress", t.progress(), "status", w.taskStatus(t));
        }
    }
}
