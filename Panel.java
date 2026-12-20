package dev.personalworker;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A small info panel on the side of the screen showing what the worker is doing.
 * Minecraft only allows servers to show this "sidebar" on the RIGHT side, in the middle of the screen.
 */
final class Panel {
    private static final int LINES = 8;

    private static final class View {
        final Scoreboard board;
        final Objective obj;
        final Team[] teams = new Team[LINES];
        final String[] entries = new String[LINES];
        Scoreboard previous;

        View(Scoreboard board, Objective obj) {
            this.board = board;
            this.obj = obj;
        }
    }

    private final PersonalWorkerPlugin plugin;
    private final Map<UUID, View> views = new HashMap<>();
    private BukkitTask task;

    Panel(PersonalWorkerPlugin plugin) {
        this.plugin = plugin;
    }

    void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::update, 40L, 20L);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (UUID id : new java.util.ArrayList<>(views.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) {
                hide(p);
            }
        }
        views.clear();
    }

    private void update() {
        boolean enabled = plugin.getConfig().getBoolean("panel.enabled", true);
        for (Worker w : plugin.manager().all()) {
            Player p = w.owner();
            if (p == null) {
                continue;
            }
            if (!enabled || !w.panel || !w.wantSpawned) {
                hide(p);
                continue;
            }
            show(p, w);
        }
    }

    private View create(Player p) {
        Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
        Objective obj = board.registerNewObjective("worker", Criteria.DUMMY, Component.text("Worker"));
        obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        View v = new View(board, obj);
        for (int i = 0; i < LINES; i++) {
            String entry = "\u00a7" + Integer.toHexString(i) + "\u00a7r";
            Team t = board.registerNewTeam("l" + i);
            t.addEntry(entry);
            v.teams[i] = t;
            v.entries[i] = entry;
        }
        v.previous = p.getScoreboard();
        return v;
    }

    private void show(Player p, Worker w) {
        View v = views.computeIfAbsent(p.getUniqueId(), k -> create(p));
        v.obj.displayName(plugin.messages().legacy("&b&l" + w.ownerName + "'s Worker &7Lv" + w.level()));
        List<String> lines = w.panelLines();
        for (int i = 0; i < LINES; i++) {
            if (i < lines.size()) {
                v.teams[i].prefix(plugin.messages().legacy(lines.get(i)));
                v.obj.getScore(v.entries[i]).setScore(LINES - i);
            } else {
                v.board.resetScores(v.entries[i]);
            }
        }
        if (p.getScoreboard() != v.board) {
            p.setScoreboard(v.board);
        }
    }

    void hide(Player p) {
        View v = views.remove(p.getUniqueId());
        if (v != null && p.getScoreboard() == v.board) {
            Scoreboard prev = v.previous;
            p.setScoreboard(prev != null ? prev : Bukkit.getScoreboardManager().getMainScoreboard());
        }
    }
}
