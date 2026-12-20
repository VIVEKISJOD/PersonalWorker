package dev.personalworker;

import org.bukkit.Location;

/** Notices when a walking worker has not really moved for a while. */
final class StuckDetector {
    private Location last;
    private int still;

    void reset() {
        last = null;
        still = 0;
    }

    /** Returns true once the worker has stayed within half a block for 'limit' ticks. */
    boolean update(Location me, int interval, int limit) {
        if (me == null) {
            return false;
        }
        if (last == null || !LocUtil.sameWorld(last, me) || last.distanceSquared(me) > 0.25) {
            last = me.clone();
            still = 0;
            return false;
        }
        still += interval;
        return still >= limit;
    }
}
