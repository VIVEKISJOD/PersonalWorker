package dev.personalworker;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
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

    /** "worker, follow me" typed in normal chat is sent to the worker instead of the chat. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        String prefix = plugin.getConfig().getString("chat.prefix", "worker");
        if (prefix == null || prefix.isBlank()) {
            return;
        }
        String text = LegacyComponentSerializer.legacySection().serialize(e.message())
                .replaceAll("\u00a7.", "").trim();
        String low = text.toLowerCase();
        String pf = prefix.toLowerCase();
        if (!(low.startsWith(pf + ",") || low.startsWith(pf + ":") || low.startsWith(pf + " "))) {
            return;
        }
        Player p = e.getPlayer();
        if (!p.hasPermission("personalworker.use")) {
            return;
        }
        e.setCancelled(true);
        String cmd = text.substring(prefix.length()).replaceFirst("^[,:\\s]+", "");
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            Worker w = plugin.manager().get(p.getUniqueId());
            if (w == null) {
                plugin.messages().send(p, "no-worker");
            } else if (cmd.isBlank()) {
                plugin.messages().send(p, "usage-say");
            } else {
                plugin.say(p, w, cmd);
            }
        });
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
