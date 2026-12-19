package dev.personalworker;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/** Handles clicks inside the laptop menus. */
final class GuiListener implements Listener {
    private final PersonalWorkerPlugin plugin;

    GuiListener(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof Gui.MenuHolder h)) {
            return;
        }
        e.setCancelled(true);
        if (e.getClickedInventory() != top) {
            return;
        }
        if (!(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        Worker w = plugin.manager().get(h.workerOwner);
        if (w == null || !plugin.canControl(p, w)) {
            p.closeInventory();
            return;
        }
        plugin.gui().click(p, w, h, e.getSlot(), e.getClick());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Gui.MenuHolder) {
            e.setCancelled(true);
        }
    }
}
