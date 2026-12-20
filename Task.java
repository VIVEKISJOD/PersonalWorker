package dev.personalworker;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

/** One entry in the worker's task queue. */
abstract class Task {
    boolean paused;
    String pauseReason = "";
    /** Set when this task is a step inside a bigger task (for example gathering for a craft). */
    Task parent;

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

    /** Called on a parent task when one of its sub-tasks is finished. */
    void childFinished(Task child) {
    }

    Task root() {
        Task t = this;
        while (t.parent != null) {
            t = t.parent;
        }
        return t;
    }

    static Task load(ConfigurationSection s) {
        String type = s.getString("type", "");
        if (type.equals("collect")) {
            return CollectTask.load(s);
        }
        if (type.equals("make")) {
            return MakeTask.load(s);
        }
        if (type.equals("farm")) {
            return FarmTask.load(s);
        }
        if (type.equals("breed")) {
            return BreedTask.load(s);
        }
        if (type.equals("build")) {
            return BuildTask.load(s);
        }
        return null;
    }
}
