package dev.personalworker;

import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;

/**
 * Asks protection plugins (WorldGuard, GriefPrevention, towny, ...) for permission by sending
 * the same events a real player action would send, using the worker's owner as the player.
 * The owner must be online for this to work.
 */
final class Protection {
    private final PersonalWorkerPlugin plugin;

    Protection(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    boolean canBreak(Worker w, Block block) {
        Player p = w.owner();
        if (p == null) {
            return false;
        }
        BlockBreakEvent ev = new BlockBreakEvent(block, p);
        ev.setDropItems(false);
        ev.setExpToDrop(0);
        Bukkit.getPluginManager().callEvent(ev);
        return !ev.isCancelled();
    }

    /** Can this player build at this spot? (asked the same way as a block break) */
    boolean canBuildAt(Player p, Block block) {
        BlockBreakEvent ev = new BlockBreakEvent(block, p);
        ev.setDropItems(false);
        ev.setExpToDrop(0);
        Bukkit.getPluginManager().callEvent(ev);
        return !ev.isCancelled();
    }

    boolean canOpen(Player p, Block block) {
        PlayerInteractEvent ev = new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.UP);
        Bukkit.getPluginManager().callEvent(ev);
        return ev.useInteractedBlock() != Event.Result.DENY && !ev.isCancelled();
    }
}
