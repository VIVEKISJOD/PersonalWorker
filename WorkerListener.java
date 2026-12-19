package dev.personalworker;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Join/quit, laptop use, and worker death handling. */
final class WorkerListener implements Listener {
    private final PersonalWorkerPlugin plugin;
    private final Set<UUID> giveLaptopOnRespawn = new HashSet<>();

    WorkerListener(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        plugin.manager().onJoin(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.manager().onQuit(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (!plugin.laptop().is(e.getItem())) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer();
        Worker w = plugin.manager().get(p.getUniqueId());
        if (w == null) {
            plugin.messages().send(p, "no-worker");
            return;
        }
        plugin.gui().open(p, w, Gui.Type.MAIN);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (plugin.laptop().is(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
            plugin.messages().send(e.getPlayer(), "laptop-no-drop");
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerDeath(PlayerDeathEvent e) {
        if (plugin.manager().isWorkerEntity(e.getEntity())) {
            return; // handled in onEntityDeath
        }
        if (e.getKeepInventory()) {
            return;
        }
        boolean removed = e.getDrops().removeIf(it -> plugin.laptop().is(it));
        if (removed) {
            giveLaptopOnRespawn.add(e.getEntity().getUniqueId());
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        if (giveLaptopOnRespawn.remove(p.getUniqueId())) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && !plugin.laptop().has(p)) {
                    plugin.laptop().give(p);
                }
            }, 2L);
        }
    }

    /** If a worker dies: nothing drops (its items live in the saved backpack) and it respawns at the dock. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityDeath(EntityDeathEvent e) {
        Worker w = plugin.manager().workerOf(e.getEntity());
        if (w == null) {
            return;
        }
        e.getDrops().clear();
        e.setDroppedExp(0);
        if (e instanceof PlayerDeathEvent pde) {
            pde.deathMessage(null);
        }
        w.died = true;
    }
}
