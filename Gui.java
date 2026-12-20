package dev.personalworker;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** The menus opened by the Worker Control Laptop. */
final class Gui {
    enum Type { MAIN, TASKS, ADD }

    /** Identifies one of our menus so clicks can be handled safely. */
    static final class MenuHolder implements InventoryHolder {
        final Type type;
        final UUID workerOwner;
        Inventory inventory;

        MenuHolder(Type type, UUID workerOwner) {
            this.type = type;
            this.workerOwner = workerOwner;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final int SLOT_STATUS = 10;
    private static final int SLOT_FOLLOW = 11;
    private static final int SLOT_STAY = 12;
    private static final int SLOT_HOME = 13;
    private static final int SLOT_COME = 14;
    private static final int SLOT_BACKPACK = 15;
    private static final int SLOT_TASKS = 16;
    private static final int SLOT_ADD = 19;
    private static final int SLOT_DOCK = 20;
    private static final int SLOT_CHEST = 21;
    private static final int SLOT_CLEAR_CHEST = 22;
    private static final int SLOT_COMBAT = 17;
    private static final int SLOT_CLEAR = 23;
    private static final int SLOT_PANEL = 24;
    private static final int SLOT_CLOSE = 26;
    private static final int SLOT_BACK = 22;

    private final PersonalWorkerPlugin plugin;

    Gui(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    void open(Player viewer, Worker w, Type type) {
        MenuHolder h = new MenuHolder(type, w.owner);
        String titleKey = switch (type) {
            case MAIN -> "gui-main-title";
            case TASKS -> "gui-tasks-title";
            case ADD -> "gui-add-title";
        };
        Inventory inv = Bukkit.createInventory(h, 27, plugin.messages().component(titleKey, "owner", w.ownerName));
        h.inventory = inv;
        render(h, w);
        viewer.openInventory(inv);
    }

    private void render(MenuHolder h, Worker w) {
        Inventory inv = h.inventory;
        inv.clear();
        switch (h.type) {
            case MAIN -> renderMain(inv, w);
            case TASKS -> renderTasks(inv, w);
            case ADD -> renderAdd(inv);
        }
    }

    private void renderMain(Inventory inv, Worker w) {
        inv.setItem(SLOT_STATUS, icon(Material.PAPER, "&b&lWorker dashboard", w.statusLines()));
        inv.setItem(SLOT_FOLLOW, icon(Material.LEAD, "&aFollow me", List.of("&7I walk behind you.")));
        inv.setItem(SLOT_STAY, icon(Material.BARRIER, "&cStay here", List.of("&7I stop and wait.")));
        inv.setItem(SLOT_HOME, icon(Material.OAK_DOOR, "&eReturn to dock", List.of("&7I walk back to my dock.")));
        inv.setItem(SLOT_COME, icon(Material.ENDER_PEARL, "&dCome to me", List.of("&7I walk to where you stand now.")));
        inv.setItem(SLOT_BACKPACK, icon(Material.CHEST, "&6Backpack", List.of("&727 slots, saved forever.", "&7Put pickaxes and axes in here.")));
        inv.setItem(SLOT_TASKS, icon(Material.WRITABLE_BOOK, "&bTask queue", List.of("&7" + w.tasks.size() + " task(s)", "&7Pause, resume, cancel, reorder.")));
        inv.setItem(SLOT_ADD, icon(Material.IRON_PICKAXE, "&aAdd a collecting task",
                List.of("&7Wood, stone, ores and more.", "&7Left-click: add to queue", "&7Right-click: urgent")));
        inv.setItem(SLOT_DOCK, icon(Material.RED_BED, "&eSet dock here", List.of("&7Uses the spot where you stand.")));
        inv.setItem(SLOT_CHEST, icon(Material.BARREL, "&eSet dock chest", List.of("&7Look at a chest or barrel first,", "&7then click here.")));
        inv.setItem(SLOT_CLEAR_CHEST, icon(Material.HOPPER, "&7Clear dock chest", List.of("&7Items stay in my backpack.")));
        inv.setItem(SLOT_COMBAT, icon(Material.IRON_SWORD, "&cCombat: " + w.combat.name().toLowerCase(),
                List.of("&7Click to change:", "&7passive > bodyguard > guard", "&7Guard = stands at the spot where", "&7you click 'Guard here' (/worker guard).")));
        inv.setItem(SLOT_CLEAR, icon(Material.TNT, "&cClear ALL tasks", List.of("&7Stops and removes every task.")));
        inv.setItem(SLOT_PANEL, icon(Material.COMPASS, "&bInfo panel: " + (w.panel ? "on" : "off"),
                List.of("&7Shows what I'm doing on the side", "&7of your screen. Click to toggle.")));
        inv.setItem(SLOT_CLOSE, icon(Material.ARROW, "&7Close", List.of()));
    }

    private void renderTasks(Inventory inv, Worker w) {
        int slot = 0;
        for (Task t : w.tasks) {
            if (slot >= 18) {
                break;
            }
            List<String> lore = new ArrayList<>();
            lore.add("&7Status: &f" + w.taskStatus(t));
            lore.add("&7Progress: &f" + t.progress());
            lore.add("");
            lore.add("&eLeft-click: &7pause / resume");
            lore.add("&eRight-click: &7cancel");
            lore.add("&eShift + left-click: &7do this first");
            inv.setItem(slot, icon(t.icon(), "&f" + (slot + 1) + ". " + t.describe(), lore));
            slot++;
        }
        if (w.tasks.isEmpty()) {
            inv.setItem(4, icon(Material.PAPER, "&7The queue is empty", List.of("&7Add tasks from the main menu.")));
        }
        inv.setItem(21, icon(Material.TNT, "&cClear ALL tasks", List.of("&7Stops and removes every task.")));
        inv.setItem(SLOT_BACK, icon(Material.ARROW, "&7Back", List.of()));
    }

    private void renderAdd(Inventory inv) {
        int amount = plugin.getConfig().getInt("gui.default-amount", 64);
        int slot = 0;
        for (Resource r : Resource.values()) {
            inv.setItem(slot++, icon(r.iconMaterial(), "&f" + r.display,
                    List.of("&7Collect &f" + amount + "&7 (changeable in config)",
                            "&eLeft-click: &7add to queue",
                            "&eRight-click: &7urgent (do it first)",
                            "&8Exact amounts: /worker collect " + r.key + " <amount>")));
        }
        inv.setItem(12, icon(Material.WHEAT, "&fFarm all crops",
                List.of("&7Harvest ripe crops, replant,", "&7cut sugar cane, melons, pumpkins.", "&eClick: add to queue")));
        inv.setItem(SLOT_BACK, icon(Material.ARROW, "&7Back", List.of()));
    }

    /** Handles a click inside one of our menus. */
    void click(Player p, Worker w, MenuHolder h, int slot, ClickType click) {
        switch (h.type) {
            case MAIN -> clickMain(p, w, h, slot);
            case TASKS -> clickTasks(p, w, h, slot, click);
            case ADD -> clickAdd(p, w, h, slot, click);
        }
    }

    private void clickMain(Player p, Worker w, MenuHolder h, int slot) {
        switch (slot) {
            case SLOT_STATUS -> render(h, w);
            case SLOT_FOLLOW -> {
                Actions.follow(p, w);
                render(h, w);
            }
            case SLOT_STAY -> {
                Actions.stay(p, w);
                render(h, w);
            }
            case SLOT_HOME -> {
                Actions.home(p, w);
                render(h, w);
            }
            case SLOT_COME -> {
                Actions.come(p, w);
                render(h, w);
            }
            case SLOT_BACKPACK -> p.openInventory(w.backpack());
            case SLOT_TASKS -> open(p, w, Type.TASKS);
            case SLOT_ADD -> open(p, w, Type.ADD);
            case SLOT_DOCK -> {
                Actions.setDock(p, w);
                render(h, w);
            }
            case SLOT_CHEST -> {
                p.closeInventory();
                Actions.setStorage(p, w);
            }
            case SLOT_CLEAR_CHEST -> {
                Actions.clearStorage(p, w);
                render(h, w);
            }
            case SLOT_COMBAT -> {
                CombatMode next = switch (w.combat) {
                    case PASSIVE -> CombatMode.BODYGUARD;
                    case BODYGUARD -> CombatMode.GUARD;
                    case GUARD -> CombatMode.PASSIVE;
                };
                Actions.setCombat(p, w, next);
                render(h, w);
            }
            case SLOT_CLEAR -> {
                Actions.clearTasks(p, w);
                render(h, w);
            }
            case SLOT_PANEL -> {
                Actions.togglePanel(p, w, null);
                render(h, w);
            }
            case SLOT_CLOSE -> p.closeInventory();
            default -> {
            }
        }
    }

    private void clickTasks(Player p, Worker w, MenuHolder h, int slot, ClickType click) {
        if (slot == SLOT_BACK) {
            open(p, w, Type.MAIN);
            return;
        }
        if (slot == 21) {
            Actions.clearTasks(p, w);
            render(h, w);
            return;
        }
        int pos = slot + 1;
        Task t = w.taskAt(pos);
        if (t == null || slot >= 18) {
            return;
        }
        Messages msg = plugin.messages();
        if (click == ClickType.SHIFT_LEFT) {
            w.moveToTop(pos);
            msg.send(p, "task-moved", "pos", pos);
        } else if (click.isRightClick()) {
            w.cancelTask(pos);
            msg.send(p, "task-cancelled", "pos", pos);
        } else if (click.isLeftClick()) {
            boolean nowPaused = !t.paused;
            w.setPaused(pos, nowPaused);
            msg.send(p, nowPaused ? "task-paused" : "task-resumed", "pos", pos);
        }
        render(h, w);
    }

    private void clickAdd(Player p, Worker w, MenuHolder h, int slot, ClickType click) {
        if (slot == SLOT_BACK) {
            open(p, w, Type.MAIN);
            return;
        }
        Resource[] all = Resource.values();
        if (slot == 12) {
            Actions.addFarm(p, w, "all");
            return;
        }
        if (slot < 0 || slot >= all.length) {
            return;
        }
        int amount = plugin.getConfig().getInt("gui.default-amount", 64);
        Actions.addCollect(p, w, all[slot], amount, click.isRightClick());
    }

    // ------------------------------------------------------------------ item helper

    private ItemStack icon(Material m, String name, List<String> lore) {
        ItemStack item = new ItemStack(m);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(plain(name));
        List<Component> lines = new ArrayList<>();
        for (String l : lore) {
            lines.add(plain(l));
        }
        meta.lore(lines);
        item.setItemMeta(meta);
        return item;
    }

    private Component plain(String legacy) {
        return plugin.messages().legacy(legacy).decoration(TextDecoration.ITALIC, false);
    }
}
