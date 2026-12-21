package dev.personalworker;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

/** Helpers for finding safe places for the worker to stand. */
final class Nav {
    private static final BlockFace[] SIX = {
            BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };

    private Nav() {
    }

    /** True if a 2-high worker could stand with its feet in this block. */
    static boolean standable(Block feet) {
        Block head = feet.getRelative(BlockFace.UP);
        Block floor = feet.getRelative(BlockFace.DOWN);
        if (!safeAir(feet) || !safeAir(head)) {
            return false;
        }
        Material fm = floor.getType();
        if (!fm.isSolid()) {
            return false;
        }
        String n = fm.name();
        return !(n.equals("MAGMA_BLOCK") || n.equals("CACTUS") || n.contains("CAMPFIRE")
                || n.equals("POINTED_DRIPSTONE"));
    }

    private static boolean safeAir(Block b) {
        if (!b.isPassable() || b.isLiquid()) {
            return false;
        }
        String n = b.getType().name();
        return !(n.contains("FIRE") || n.equals("CACTUS") || n.equals("SWEET_BERRY_BUSH")
                || n.equals("COBWEB") || n.equals("POWDER_SNOW") || n.equals("WITHER_ROSE")
                || n.equals("TRIPWIRE"));
    }

    /** Finds the standable spot within 'radius' blocks of 'around' that is closest to 'from'. */
    static Location findStand(Block around, Location from, int radius) {
        World world = around.getWorld();
        boolean sameWorld = from != null && world.equals(from.getWorld());
        Location best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int x = around.getX() + dx;
                    int y = around.getY() + dy;
                    int z = around.getZ() + dz;
                    if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 2) {
                        continue;
                    }
                    if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                        continue;
                    }
                    Block feet = world.getBlockAt(x, y, z);
                    if (!standable(feet)) {
                        continue;
                    }
                    double d = 0;
                    if (sameWorld) {
                        double ddx = x + 0.5 - from.getX();
                        double ddy = y - from.getY();
                        double ddz = z + 0.5 - from.getZ();
                        d = ddx * ddx + ddy * ddy + ddz * ddz;
                    }
                    if (d < bestDist) {
                        bestDist = d;
                        best = new Location(world, x + 0.5, y, z + 0.5);
                    }
                }
            }
        }
        return best;
    }

    /** Like findStand, but never the column of the block itself (so the worker doesn't stand where it must build). */
    static Location findStandAvoiding(Block around, Location from, int radius) {
        World world = around.getWorld();
        boolean sameWorld = from != null && world.equals(from.getWorld());
        Location best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                for (int dy = -radius; dy <= radius; dy++) {
                    int x = around.getX() + dx;
                    int y = around.getY() + dy;
                    int z = around.getZ() + dz;
                    if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 2) {
                        continue;
                    }
                    if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                        continue;
                    }
                    if (!standable(world.getBlockAt(x, y, z))) {
                        continue;
                    }
                    double d = 0;
                    if (sameWorld) {
                        double ddx = x + 0.5 - from.getX();
                        double ddy = y - from.getY();
                        double ddz = z + 0.5 - from.getZ();
                        d = ddx * ddx + ddy * ddy + ddz * ddz;
                    }
                    if (d < bestDist) {
                        bestDist = d;
                        best = new Location(world, x + 0.5, y, z + 0.5);
                    }
                }
            }
        }
        return best;
    }

    /** True if the block centre is within 'reach' blocks of the worker's eyes. */
    static boolean inReach(Location me, Block b, double reach) {
        if (me == null || !b.getWorld().equals(me.getWorld())) {
            return false;
        }
        double dx = b.getX() + 0.5 - me.getX();
        double dy = b.getY() + 0.5 - (me.getY() + 1.62);
        double dz = b.getZ() + 0.5 - me.getZ();
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    /** True if the block touches both water and lava (the block a cobblestone generator makes). */
    static boolean touchesBoth(Block b) {
        boolean water = false;
        boolean lava = false;
        for (BlockFace f : SIX) {
            Material t = b.getRelative(f).getType();
            if (t == Material.WATER) {
                water = true;
            } else if (t == Material.LAVA) {
                lava = true;
            }
        }
        return water && lava;
    }

    /** A standable spot within 'radius' of the block from which the block is also within 'reach'. */
    static Location findStandReach(Block target, Location from, int radius, double reach) {
        World world = target.getWorld();
        boolean sameWorld = from != null && world.equals(from.getWorld());
        Location best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int x = target.getX() + dx;
                    int y = target.getY() + dy;
                    int z = target.getZ() + dz;
                    if (y <= world.getMinHeight() || y >= world.getMaxHeight() - 2) {
                        continue;
                    }
                    if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                        continue;
                    }
                    double ex = target.getX() + 0.5 - (x + 0.5);
                    double ey = target.getY() + 0.5 - (y + 1.62);
                    double ez = target.getZ() + 0.5 - (z + 0.5);
                    if (ex * ex + ey * ey + ez * ez > reach * reach) {
                        continue;
                    }
                    if (!standable(world.getBlockAt(x, y, z))) {
                        continue;
                    }
                    double d = 0;
                    if (sameWorld) {
                        double ddx = x + 0.5 - from.getX();
                        double ddy = y - from.getY();
                        double ddz = z + 0.5 - from.getZ();
                        d = ddx * ddx + ddy * ddy + ddz * ddz;
                    }
                    if (d < bestDist) {
                        bestDist = d;
                        best = new Location(world, x + 0.5, y, z + 0.5);
                    }
                }
            }
        }
        return best;
    }

    static boolean touchesLiquid(Block b) {
        for (BlockFace f : SIX) {
            if (b.getRelative(f).isLiquid()) {
                return true;
            }
        }
        return false;
    }
}
