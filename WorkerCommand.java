package dev.personalworker;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Handles /worker. */
final class WorkerCommand implements TabExecutor {
    private static final List<String> SUBS = List.of(
            "help", "create", "laptop", "status", "follow", "stay", "home", "come", "dock", "storage",
            "collect", "make", "farm", "breed", "guard", "combat", "build", "gear", "clear", "panel", "designs", "urgent", "tasks", "pause", "resume", "cancel", "top", "say", "skin", "backpack",
            "reload", "admin");

    private final PersonalWorkerPlugin plugin;

    WorkerCommand(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        Messages msg = plugin.messages();
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);

        if (sub.equals("reload")) {
            if (!sender.hasPermission("personalworker.admin")) {
                msg.send(sender, "no-permission");
                return true;
            }
            plugin.reload();
            msg.send(sender, "reload-done");
            return true;
        }
        if (sub.equals("admin")) {
            admin(sender, args);
            return true;
        }
        if (!(sender instanceof Player p)) {
            msg.send(sender, "players-only");
            return true;
        }
        if (!p.hasPermission("personalworker.use")) {
            msg.send(p, "no-permission");
            return true;
        }
        if (sub.equals("help")) {
            help(p);
            return true;
        }
        if (sub.equals("create")) {
            create(p);
            return true;
        }

        Worker w = plugin.manager().get(p.getUniqueId());
        if (w == null) {
            if (sub.isEmpty()) {
                help(p);
            } else {
                msg.send(p, "no-worker");
            }
            return true;
        }
        String[] rest = args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : new String[0];

        switch (sub) {
            case "" -> plugin.gui().open(p, w, Gui.Type.MAIN);
            case "laptop" -> {
                plugin.laptop().give(p);
                msg.send(p, "laptop-given");
            }
            case "status" -> Actions.status(p, w);
            case "follow" -> Actions.follow(p, w);
            case "stay" -> Actions.stay(p, w);
            case "home" -> Actions.home(p, w);
            case "come" -> Actions.come(p, w);
            case "dock" -> {
                if (rest.length > 0 && rest[0].equalsIgnoreCase("set")) {
                    Actions.setDock(p, w);
                } else {
                    msg.send(p, "usage-dock");
                }
            }
            case "storage" -> {
                if (rest.length > 0 && rest[0].equalsIgnoreCase("set")) {
                    Actions.setStorage(p, w);
                } else if (rest.length > 0 && rest[0].equalsIgnoreCase("clear")) {
                    Actions.clearStorage(p, w);
                } else {
                    msg.send(p, "usage-storage");
                }
            }
            case "collect" -> collect(p, w, rest, false);
            case "make", "craft", "smelt" -> make(p, w, rest, false);
            case "gear" -> Actions.gear(p, w);
            case "clear" -> Actions.clearTasks(p, w);
            case "guard" -> Actions.guard(p, w);
            case "panel" -> {
                Boolean on = rest.length == 0 ? null : rest[0].equalsIgnoreCase("on") ? Boolean.TRUE
                        : rest[0].equalsIgnoreCase("off") ? Boolean.FALSE : null;
                Actions.togglePanel(p, w, on);
            }
            case "combat" -> {
                CombatMode cm = rest.length == 0 ? null : CombatMode.parse(rest[0]);
                if (cm == null) {
                    msg.send(p, "usage-combat");
                } else {
                    Actions.setCombat(p, w, cm);
                }
            }
            case "farm" -> {
                String crop = FarmTask.parseCrop(String.join(" ", rest));
                if (crop == null) {
                    msg.send(p, "unknown-crop", "list", FarmTask.cropList());
                } else {
                    Actions.addFarm(p, w, crop);
                }
            }
            case "breed" -> {
                if (rest.length == 0 || BreedTask.parseAnimal(rest[0]) == null) {
                    msg.send(p, "usage-breed");
                } else {
                    int pairs = 1;
                    if (rest.length > 1 && rest[1].matches("\\d+")) {
                        pairs = Math.max(1, Math.min(8, Integer.parseInt(rest[1])));
                    }
                    Actions.addBreed(p, w, BreedTask.parseAnimal(rest[0]), pairs);
                }
            }
            case "designs" -> msg.send(p, "build-designs", "list", String.join(", ", Build.allDesigns(plugin)));
            case "build" -> build(p, w, rest);
            case "urgent" -> {
                if (rest.length > 0 && rest[0].equalsIgnoreCase("collect")) {
                    collect(p, w, Arrays.copyOfRange(rest, 1, rest.length), true);
                } else if (rest.length > 0 && rest[0].equalsIgnoreCase("make")) {
                    make(p, w, Arrays.copyOfRange(rest, 1, rest.length), true);
                } else {
                    msg.send(p, "usage-collect");
                }
            }
            case "tasks" -> Actions.listTasks(p, w);
            case "pause" -> taskControl(p, w, rest, "pause");
            case "resume" -> taskControl(p, w, rest, "resume");
            case "cancel" -> taskControl(p, w, rest, "cancel");
            case "top" -> taskControl(p, w, rest, "top");
            case "say" -> {
                if (rest.length == 0) {
                    msg.send(p, "usage-say");
                } else {
                    plugin.say(p, w, String.join(" ", rest));
                }
            }
            case "skin" -> {
                if (rest.length != 1) {
                    msg.send(p, "skin-usage");
                } else {
                    w.setSkin(rest[0]);
                    msg.send(p, "skin-set", "name", rest[0]);
                }
            }
            case "backpack" -> p.openInventory(w.backpack());
            default -> msg.send(p, "unknown-command");
        }
        return true;
    }

    private void help(Player p) {
        for (String line : plugin.messages().list("help")) {
            plugin.messages().sendText(p, line);
        }
    }

    private void create(Player p) {
        Messages msg = plugin.messages();
        if (plugin.manager().get(p.getUniqueId()) != null) {
            msg.send(p, "has-worker");
            return;
        }
        if (plugin.manager().count() >= plugin.getConfig().getInt("limits.max-workers", 200)) {
            msg.send(p, "worker-limit");
            return;
        }
        plugin.manager().create(p);
        if (!plugin.laptop().has(p)) {
            plugin.laptop().give(p);
        }
        msg.send(p, "created");
    }

    private void collect(Player p, Worker w, String[] args, boolean urgent) {
        Messages msg = plugin.messages();
        if (args.length == 0) {
            msg.send(p, "usage-collect");
            return;
        }
        int amount = plugin.getConfig().getInt("gui.default-amount", 64);
        List<String> words = new ArrayList<>();
        for (String a : args) {
            if (a.matches("\\d+")) {
                try {
                    amount = Integer.parseInt(a);
                } catch (NumberFormatException ex) {
                    amount = -1;
                }
            } else {
                words.add(a);
            }
        }
        String input = String.join(" ", words);
        Resource r = Resource.parse(input);
        if (r == null) {
            Material item = Recipes.parseItem(input);
            if (item != null) {
                Actions.addMake(p, w, item, amount, urgent);
                return;
            }
            msg.send(p, "unknown-resource", "input", input, "list", String.join(", ", Resource.keys()));
            return;
        }
        Actions.addCollect(p, w, r, amount, urgent);
    }

    private void build(Player p, Worker w, String[] args) {
        Messages msg = plugin.messages();
        if (args.length == 0) {
            msg.send(p, "usage-build", "list", String.join(", ", Build.allDesigns(plugin)));
            return;
        }
        String first = args[0].toLowerCase(Locale.ROOT);
        switch (first) {
            case "confirm", "yes", "start" -> {
                Build.confirm(p, w);
                return;
            }
            case "cancel", "no" -> {
                Build.cancelPending(p, w);
                return;
            }
            case "preview" -> {
                if (w.pending == null) {
                    msg.send(p, "build-nothing");
                } else {
                    Build.preview(p, w.pending, null);
                }
                return;
            }
            default -> {
            }
        }
        int tier = 1;
        String wood = "";
        for (int i = 1; i < args.length; i++) {
            int t = Build.parseTier(args[i]);
            if (t > 0) {
                tier = t;
            } else {
                wood = args[i];
            }
        }
        Build.prepare(p, w, first, tier, wood);
    }

    private void make(Player p, Worker w, String[] args, boolean urgent) {
        Messages msg = plugin.messages();
        if (args.length == 0) {
            msg.send(p, "usage-make");
            return;
        }
        int amount = 1;
        List<String> words = new ArrayList<>();
        for (String a : args) {
            if (a.matches("\\d+")) {
                try {
                    amount = Integer.parseInt(a);
                } catch (NumberFormatException ex) {
                    amount = -1;
                }
            } else {
                words.add(a);
            }
        }
        String input = String.join(" ", words);
        Material item = Recipes.parseItem(input);
        if (item == null) {
            msg.send(p, "unknown-item", "input", input);
            return;
        }
        Actions.addMake(p, w, item, amount, urgent);
    }

    private void taskControl(Player p, Worker w, String[] rest, String action) {
        Messages msg = plugin.messages();
        boolean all = rest.length == 0 || rest[0].equalsIgnoreCase("all");
        if (all && (action.equals("top"))) {
            msg.send(p, "bad-number");
            return;
        }
        if (all) {
            switch (action) {
                case "cancel" -> {
                    w.cancelAll();
                    msg.send(p, "tasks-cancelled");
                }
                case "pause" -> {
                    for (int i = 1; i <= w.tasks.size(); i++) {
                        w.setPaused(i, true);
                    }
                    msg.send(p, "tasks-paused");
                }
                default -> {
                    for (int i = 1; i <= w.tasks.size(); i++) {
                        w.setPaused(i, false);
                    }
                    msg.send(p, "tasks-resumed");
                }
            }
            return;
        }
        int pos;
        try {
            pos = Integer.parseInt(rest[0]);
        } catch (NumberFormatException ex) {
            msg.send(p, "bad-number");
            return;
        }
        boolean ok;
        switch (action) {
            case "pause" -> ok = w.setPaused(pos, true);
            case "resume" -> ok = w.setPaused(pos, false);
            case "cancel" -> ok = w.cancelTask(pos);
            default -> ok = w.moveToTop(pos);
        }
        if (!ok) {
            msg.send(p, "task-not-found", "pos", pos);
            return;
        }
        String key = switch (action) {
            case "pause" -> "task-paused";
            case "resume" -> "task-resumed";
            case "cancel" -> "task-cancelled";
            default -> "task-moved";
        };
        msg.send(p, key, "pos", pos);
    }

    // ------------------------------------------------------------------ admin

    private void admin(CommandSender sender, String[] args) {
        Messages msg = plugin.messages();
        if (!sender.hasPermission("personalworker.admin")) {
            msg.send(sender, "no-permission");
            return;
        }
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (sub.equals("list")) {
            msg.send(sender, "admin-list-header", "count", plugin.manager().count());
            for (Worker w : plugin.manager().all()) {
                msg.send(sender, "admin-list-line", "owner", w.ownerName, "level", w.level(),
                        "tasks", w.tasks.size(), "state", w.isSpawned() ? "active" : "resting");
            }
            return;
        }
        if (args.length < 3) {
            msg.send(sender, "admin-usage");
            return;
        }
        Worker w = plugin.manager().byOwnerName(args[2]);
        if (w == null) {
            msg.send(sender, "admin-no-worker", "name", args[2]);
            return;
        }
        switch (sub) {
            case "info" -> {
                msg.sendPlain(sender, "status-header", "owner", w.ownerName);
                for (String line : w.statusLines()) {
                    msg.sendText(sender, " " + line);
                }
            }
            case "inventory" -> {
                if (sender instanceof Player p) {
                    p.openInventory(w.backpack());
                } else {
                    msg.send(sender, "players-only");
                }
            }
            case "remove" -> {
                plugin.manager().remove(w);
                msg.send(sender, "admin-removed", "name", w.ownerName);
            }
            default -> msg.send(sender, "admin-usage");
        }
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : SUBS) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
            return out;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        String last = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> options = new ArrayList<>();
        switch (sub) {
            case "collect" -> options.addAll(Resource.keys());
            case "make", "craft", "smelt" -> options.addAll(List.of("iron_ingot", "stick", "torch", "chest",
                    "stone_pickaxe", "iron_pickaxe", "furnace", "gold_ingot", "copper_ingot", "charcoal"));
            case "urgent" -> {
                if (args.length == 2) {
                    options.add("collect");
                } else {
                    options.addAll(Resource.keys());
                }
            }
            case "dock" -> options.add("set");
            case "combat" -> options.addAll(List.of("passive", "bodyguard", "guard"));
            case "farm" -> options.addAll(List.of("all", "wheat", "carrot", "potato", "beetroot", "sugarcane", "cactus",
                    "bamboo", "melon", "pumpkin"));
            case "breed" -> options.addAll(List.of("cow", "sheep", "pig", "chicken"));
            case "panel" -> options.addAll(List.of("on", "off"));
            case "build" -> {
                options.addAll(Build.allDesigns(plugin));
                options.addAll(List.of("confirm", "cancel", "preview", "small", "medium", "large", "mega"));
            }
            case "storage" -> options.addAll(List.of("set", "clear"));
            case "pause", "resume", "cancel" -> options.add("all");
            case "admin" -> {
                if (args.length == 2) {
                    options.addAll(List.of("list", "info", "inventory", "remove"));
                } else if (args.length == 3) {
                    for (Player pl : Bukkit.getOnlinePlayers()) {
                        options.add(pl.getName());
                    }
                }
            }
            default -> {
            }
        }
        for (String o : options) {
            if (o.toLowerCase(Locale.ROOT).startsWith(last)) {
                out.add(o);
            }
        }
        return out;
    }
}
