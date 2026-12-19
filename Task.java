package dev.personalworker;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/** One entry in the worker's task queue. */
abstract class Task {
    boolean paused;
    String pauseReason = "";

    abstract String describe();

    abstract String progress();

    abstract Material icon();

    /**
     * Runs a bit of the task.
     *
     * @param interval real server ticks since the last call
     * @param work     "effective" ticks of work, already adjusted for level and server lag
     */
    abstract void tick(Worker w, int interval, double work);

    /** Forget temporary state (target blocks, paths). Saved progress stays. */
    abstract void reset();

    abstract void save(ConfigurationSection s);

    static Task load(ConfigurationSection s) {
        String type = s.getString("type", "");
        if (type.equals("collect")) {
            return CollectTask.load(s);
        }
        return null;
    }
}
