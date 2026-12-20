package dev.personalworker;

import net.citizensnpcs.api.npc.NPC;
import net.citizensnpcs.api.trait.trait.Equipment;
import net.citizensnpcs.trait.SkinTrait;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.Furnace;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * One player's worker. All saved data lives here (not in the NPC), so the NPC can die,
 * despawn or be recreated without losing the inventory, tasks or XP.
 */
final class Worker {
    enum Mode { IDLE, FOLLOW, HOME, GOTO }

    /** Marks the backpack inventory so other code can recognise it. */
    static final class BackpackHolder implements InventoryHolder {
        Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final PersonalWorkerPlugin plugin;
    final UUID owner;
    String ownerName;

    private final BackpackHolder holder = new BackpackHolder();
    private final Inventory backpack;

    // saved data
    Location dock;
    Location storage;
    Location lastLocation;
    Location gotoLocation;
    Mode mode = Mode.IDLE;
    String skin = "";
    int xp;
    final List<Task> tasks = new ArrayList<>();

    // runtime state
    private NPC npc;
    boolean wantSpawned;
    boolean died;
    private boolean respawnPending;
    private long respawnAtMs;
    private int spawnFailures;
    private Task lastActive;
    private boolean perfNotified;
    private boolean walkIssued;
    private int walkFails;
    private Material shownHand;
    private boolean chunksNotified;
    // Phase 3 state
    String activity = "Idle";
    boolean wantChunks;
    boolean panel = true;
    CombatMode combat = CombatMode.PASSIVE;
    LivingEntity combatTarget;
    int combatScan;
    int attackCooldown;
    int pickupDelay;
    long nextPatrolMs;
    Build.Pending pending;
    Location guardPost;
    private long lastProgressMs = System.currentTimeMillis();
    private int stallResets;

    Worker(PersonalWorkerPlugin plugin, UUID owner, String ownerName) {
        this.plugin = plugin;
        this.owner = owner;
        this.ownerName = ownerName;
        this.backpack = Bukkit.createInventory(holder, 27,
                plugin.messages().component("backpack-title", "owner", ownerName));
        holder.inventory = backpack;
    }

    PersonalWorkerPlugin plugin() {
        return plugin;
    }

    Inventory backpack() {
        return backpack;
    }

    Player owner() {
        return Bukkit.getPlayer(owner);
    }

    void markDirty() {
        // Everything is saved on a timer, so nothing to do here yet.
    }

    Location storage() {
        return storage;
    }

    // ------------------------------------------------------------------ NPC handling

    boolean isSpawned() {
        return npc != null && npc.isSpawned();
    }

    Entity entity() {
        return isSpawned() ? npc.getEntity() : null;
    }

    Location location() {
        Entity e = entity();
        return e == null ? null : e.getLocation();
    }

    boolean ownsEntity(Entity e) {
        Entity mine = entity();
        return mine != null && e != null && mine.getUniqueId().equals(e.getUniqueId());
    }

    private void createNpc() {
        String format = plugin.getConfig().getString("worker.name-format", "&b{owner}'s Worker")
                .replace("{owner}", ownerName);
        String name = LegacyComponentSerializer.legacySection()
                .serialize(plugin.messages().legacy(format));
        npc = plugin.manager().registry().createNPC(EntityType.PLAYER, name);
        npc.setProtected(plugin.getConfig().getBoolean("worker.invulnerable", true));
        applySkin();
    }

    private void applySkin() {
        if (npc == null) {
            return;
        }
        String s = (skin == null || skin.isBlank())
                ? plugin.getConfig().getString("worker.default-skin", "")
                : skin;
        if (s != null && !s.isBlank()) {
            npc.getOrAddTrait(SkinTrait.class).setSkinName(s);
        }
    }

    void setSkin(String name) {
        skin = name;
        if (npc == null) {
            return;
        }
        applySkin();
        if (npc.isSpawned()) {
            Location l = location();
            npc.despawn();
            npc.spawn(l);
            afterSpawn();
        }
    }

    boolean spawn(Location where) {
        if (where == null || where.getWorld() == null) {
            return false;
        }
        where.getChunk(); // makes sure the chunk is loaded
        if (npc == null) {
            createNpc();
        }
        if (npc.isSpawned()) {
            return true;
        }
        boolean ok = npc.spawn(where);
        if (ok) {
            afterSpawn();
            died = false;
        }
        return ok;
    }

    private void afterSpawn() {
        float speed = (float) plugin.getConfig().getDouble("worker.walk-speed", 1.6);
        npc.getNavigator().getDefaultParameters().speedModifier(speed);
        npc.getNavigator().getDefaultParameters().range((float) plugin.getConfig().getDouble("worker.path-range", 80));
        shownHand = null;
        walkIssued = false;
        walkFails = 0;
    }

    void despawn() {
        plugin.keeper().release(this);
        if (npc != null && npc.isSpawned()) {
            lastLocation = location();
            npc.despawn();
        }
    }

    /** Removes the NPC for good. */
    void destroy() {
        plugin.keeper().release(this);
        if (npc != null) {
            npc.destroy();
            npc = null;
        }
    }

    void teleportTo(Location l) {
        if (isSpawned() && l != null) {
            npc.teleport(l, PlayerTeleportEvent.TeleportCause.PLUGIN);
        }
    }

    void navigateTo(Location l) {
        if (isSpawned() && l != null) {
            npc.getNavigator().setTarget(l);
        }
    }

    boolean isNavigating() {
        return isSpawned() && npc.getNavigator().isNavigating();
    }

    void stopMoving() {
        if (isSpawned()) {
            npc.getNavigator().cancelNavigation();
        }
        walkIssued = false;
    }

    void face(Block b) {
        if (isSpawned()) {
            npc.faceLocation(b.getLocation().add(0.5, 0.5, 0.5));
        }
    }

    void swing() {
        Entity e = entity();
        if (e instanceof LivingEntity le) {
            le.swingMainHand();
        }
    }

    /** Shows the tool in the worker's hand (visual only; the real item stays in the backpack). */
    void showTool(int slot) {
        if (!isSpawned()) {
            return;
        }
        Material m = Material.AIR;
        if (slot >= 0) {
            ItemStack it = backpack.getItem(slot);
            if (it != null) {
                m = it.getType();
            }
        }
        showHand(m);
    }

    void showHand(Material m) {
        if (!isSpawned() || m == shownHand) {
            return;
        }
        shownHand = m;
        Equipment eq = npc.getOrAddTrait(Equipment.class);
        eq.set(Equipment.EquipmentSlot.HAND, new ItemStack(m));
    }

    /** Tasks call this whenever they really get something done (the stall watchdog resets). */
    void progressed() {
        lastProgressMs = System.currentTimeMillis();
        stallResets = 0;
    }

    /** Drops cheap mining leftovers on the ground to make room in the backpack. */
    void dumpJunk(Resource keep) {
        Location where = location();
        if (where == null) {
            return;
        }
        for (int i = 0; i < backpack.getSize(); i++) {
            ItemStack it = backpack.getItem(i);
            if (it == null) {
                continue;
            }
            String n = it.getType().name();
            boolean junk = n.equals("COBBLESTONE") || n.equals("DIRT") || n.equals("GRAVEL") || n.equals("ANDESITE")
                    || n.equals("DIORITE") || n.equals("GRANITE") || n.equals("COBBLED_DEEPSLATE") || n.equals("TUFF")
                    || n.equals("DEEPSLATE") || n.equals("FLINT") || n.equals("SAND") || n.equals("ROTTEN_FLESH")
                    || n.equals("BONE") || n.equals("STRING") || n.equals("SPIDER_EYE") || n.equals("GUNPOWDER");
            if (junk && (keep == null || !keep.isDrop(it.getType()))) {
                where.getWorld().dropItemNaturally(where, it);
                backpack.setItem(i, null);
            }
        }
    }

    void activity(String text) {
        activity = text;
    }

    void followEntity(Entity e) {
        if (isSpawned() && e != null) {
            npc.getNavigator().setTarget(e, false);
        }
    }

    /** Slot of the best sword (or axe) in the backpack, or -1. */
    int bestWeaponSlot() {
        int best = -1;
        int bestDmg = 0;
        for (int i = 0; i < backpack.getSize(); i++) {
            ItemStack it = backpack.getItem(i);
            if (it == null) {
                continue;
            }
            int d = Combat.weaponDamage(it.getType());
            if (d > bestDmg) {
                bestDmg = d;
                best = i;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ messages

    void notifyOwner(String key, Object... pairs) {
        Player p = owner();
        if (p != null) {
            plugin.messages().send(p, key, pairs);
        }
    }

    void chat(String text) {
        Player p = owner();
        if (p != null) {
            plugin.messages().send(p, "worker-says", "text", text);
        }
    }

    // ------------------------------------------------------------------ the main tick

    void tick(int interval) {
        if (!wantSpawned) {
            return;
        }
        if (!isSpawned()) {
            handleMissing();
            return;
        }
        respawnPending = false;
        spawnFailures = 0;
        lastLocation = location();

        Task active = activeTask();
        long nowMs = System.currentTimeMillis();
        if (active != lastActive) {
            lastProgressMs = nowMs;
        }
        if (active != null && plugin.performance().factor() > 0) {
            long stall = plugin.getConfig().getLong("worker.stall-seconds", 45) * 1000L;
            if (nowMs - lastProgressMs > stall) {
                lastProgressMs = nowMs;
                stallResets++;
                active.reset();
                stopMoving();
                if (stallResets >= 3) {
                    stallResets = 0;
                    Player po = owner();
                    if (po != null) {
                        teleportTo(po.getLocation());
                    }
                }
                notifyOwner("stall-retry");
            }
        }
        boolean needChunks = active != null && (ownerFar() || wantChunks);
        wantChunks = false;
        if (!plugin.keeper().update(this, lastLocation, needChunks)) {
            if (!chunksNotified) {
                chunksNotified = true;
                notifyOwner("chunks-busy");
            }
            stopMoving();
            return;
        }
        chunksNotified = false;

        if (active != lastActive) {
            if (lastActive != null) {
                lastActive.reset();
            }
            stopMoving();
            lastActive = active;
        }
        if (active == null) {
            activity = switch (mode) {
                case FOLLOW -> "Following " + ownerName;
                case HOME -> "Walking to my dock";
                case GOTO -> "Walking to you";
                case IDLE -> "Waiting";
            };
        }
        if (combat != CombatMode.PASSIVE && plugin.combat().tick(this, interval)) {
            return;
        }
        if (active != null) {
            double f = plugin.performance().factor();
            if (f <= 0) {
                if (!perfNotified) {
                    perfNotified = true;
                    notifyOwner("perf-paused");
                }
                return;
            }
            perfNotified = false;
            double work = interval * f * (1.0 + speedBonus());
            active.tick(this, interval, work);
            return;
        }
        showTool(-1);
        runMode();
    }

    private void handleMissing() {
        long now = System.currentTimeMillis();
        if (!respawnPending) {
            respawnPending = true;
            respawnAtMs = now + plugin.getConfig().getLong("worker.respawn-delay-seconds", 5) * 1000L;
            if (died) {
                notifyOwner("worker-died");
            }
            return;
        }
        if (now < respawnAtMs) {
            return;
        }
        Player p = owner();
        boolean wasDead = died;
        Location where = (wasDead && dock != null) ? dock : (lastLocation != null ? lastLocation : dock);
        // Never load far-away chunks just to respawn: if that spot is far from the owner, respawn next to the owner.
        if (p != null && (where == null || (activeTask() == null && (!LocUtil.sameWorld(where, p.getLocation())
                || where.distanceSquared(p.getLocation()) > 96.0 * 96.0)))) {
            where = p.getLocation();
        }
        if (spawn(where)) {
            respawnPending = false;
            spawnFailures = 0;
            if (wasDead) {
                notifyOwner("worker-respawned");
            }
        } else {
            spawnFailures++;
            respawnAtMs = now + 10_000L;
            if (spawnFailures == 3) {
                notifyOwner("worker-spawn-failed");
            }
        }
    }

    private void runMode() {
        Location me = location();
        if (me == null) {
            return;
        }
        FileConfiguration c = plugin.getConfig();
        switch (mode) {
            case FOLLOW -> {
                Player p = owner();
                if (p == null) {
                    return;
                }
                Location ol = p.getLocation();
                double tp = c.getDouble("worker.follow-teleport-distance", 40.0);
                double fd = c.getDouble("worker.follow-distance", 4.0);
                if (!LocUtil.sameWorld(me, ol) || me.distanceSquared(ol) > tp * tp) {
                    teleportTo(ol);
                    return;
                }
                double d2 = me.distanceSquared(ol);
                if (d2 > fd * fd) {
                    if (!isNavigating()) {
                        npc.getNavigator().setTarget(p, false);
                    }
                } else if (isNavigating()) {
                    stopMoving();
                }
            }
            case HOME -> {
                if (dock == null || walkTo(dock, 2.0, true)) {
                    setMode(Mode.IDLE);
                }
            }
            case GOTO -> {
                if (gotoLocation == null || walkTo(gotoLocation, 2.0, false)) {
                    setMode(Mode.IDLE);
                }
            }
            case IDLE -> {
                // stand still
            }
        }
    }

    /** Walks towards a spot. Returns true when it has arrived (or gave up). */
    private boolean walkTo(Location target, double arrive, boolean teleportIfStuck) {
        Location me = location();
        if (me == null) {
            return false;
        }
        if (!LocUtil.sameWorld(me, target)) {
            teleportTo(target);
            return true;
        }
        if (me.distanceSquared(target) <= arrive * arrive) {
            stopMoving();
            walkFails = 0;
            return true;
        }
        if (!isNavigating()) {
            if (walkIssued) {
                walkFails++;
                walkIssued = false;
            }
            if (walkFails >= 3) {
                walkFails = 0;
                if (teleportIfStuck) {
                    teleportTo(target);
                } else {
                    notifyOwner("cant-reach");
                }
                return true;
            }
            npc.getNavigator().setTarget(target);
            walkIssued = true;
        }
        return false;
    }

    void setMode(Mode m) {
        mode = m;
        stopMoving();
        walkFails = 0;
        walkIssued = false;
        markDirty();
    }

    // ------------------------------------------------------------------ task queue

    Task activeTask() {
        for (Task t : tasks) {
            if (!t.paused) {
                return t;
            }
        }
        return null;
    }

    boolean addTask(Task t, boolean urgent) {
        int max = plugin.getConfig().getInt("limits.max-tasks", 10);
        if (tasks.size() >= max) {
            return false;
        }
        if (urgent) {
            tasks.add(0, t);
        } else {
            tasks.add(t);
        }
        markDirty();
        return true;
    }

    Task taskAt(int oneBased) {
        if (oneBased < 1 || oneBased > tasks.size()) {
            return null;
        }
        return tasks.get(oneBased - 1);
    }

    void blockTask(Task t, String reason) {
        Task root = t.root();
        root.paused = true;
        root.pauseReason = reason;
        stopMoving();
        markDirty();
        notifyOwner("task-blocked", "task", root.describe(), "reason", reason);
    }

    void finishTask(Task t, String extra) {
        if (t.parent != null) {
            t.parent.childFinished(t);
            return;
        }
        tasks.remove(t);
        t.reset();
        stopMoving();
        notifyOwner("task-done", "task", t.describe(), "extra", extra);
        addXp(5);
        markDirty();
    }

    boolean setPaused(int oneBased, boolean pause) {
        Task t = taskAt(oneBased);
        if (t == null) {
            return false;
        }
        t.paused = pause;
        if (pause) {
            t.pauseReason = "paused by owner";
            stopMoving();
        } else {
            t.pauseReason = "";
            t.reset();
        }
        markDirty();
        return true;
    }

    boolean cancelTask(int oneBased) {
        Task t = taskAt(oneBased);
        if (t == null) {
            return false;
        }
        tasks.remove(t);
        t.reset();
        stopMoving();
        markDirty();
        return true;
    }

    void cancelAll() {
        for (Task t : tasks) {
            t.reset();
        }
        tasks.clear();
        stopMoving();
        markDirty();
    }

    boolean moveToTop(int oneBased) {
        Task t = taskAt(oneBased);
        if (t == null) {
            return false;
        }
        tasks.remove(t);
        tasks.add(0, t);
        markDirty();
        return true;
    }

    String taskStatus(Task t) {
        if (t.paused) {
            return "paused" + (t.pauseReason.isEmpty() ? "" : " (" + t.pauseReason + ")");
        }
        return t == activeTask() ? "working" : "waiting";
    }

    // ------------------------------------------------------------------ backpack and tools

    boolean hasRoomFor(Resource r) {
        if (backpack.firstEmpty() != -1) {
            return true;
        }
        for (ItemStack it : backpack.getContents()) {
            if (it != null && r.isDrop(it.getType()) && it.getAmount() < it.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    boolean canFit(ItemStack drop) {
        if (backpack.firstEmpty() != -1) {
            return true;
        }
        for (ItemStack it : backpack.getContents()) {
            if (it != null && it.isSimilar(drop) && it.getAmount() + drop.getAmount() <= it.getMaxStackSize()) {
                return true;
            }
        }
        return false;
    }

    int usedSlots() {
        int n = 0;
        for (ItemStack it : backpack.getContents()) {
            if (it != null && !it.getType().isAir()) {
                n++;
            }
        }
        return n;
    }

    private static int tierRank(String name) {
        if (name.startsWith("NETHERITE_")) return 7;
        if (name.startsWith("DIAMOND_")) return 6;
        if (name.startsWith("IRON_")) return 5;
        if (name.startsWith("COPPER_")) return 4;
        if (name.startsWith("STONE_")) return 3;
        if (name.startsWith("GOLDEN_")) return 2;
        return 1;
    }

    private static int remaining(ItemStack it) {
        ItemMeta meta = it.getItemMeta();
        if (meta instanceof Damageable d && !meta.isUnbreakable()) {
            return it.getType().getMaxDurability() - d.getDamage();
        }
        return Integer.MAX_VALUE;
    }

    /** Slot of the best usable tool of this type, or -1. Nearly broken tools are ignored. */
    int bestToolSlot(ToolType type) {
        int minLeft = plugin.getConfig().getInt("mining.min-tool-durability-left", 5);
        int best = -1;
        int bestRank = -1;
        for (int i = 0; i < backpack.getSize(); i++) {
            ItemStack it = backpack.getItem(i);
            if (it == null) {
                continue;
            }
            String n = it.getType().name();
            if (!n.endsWith(type.suffix) || remaining(it) <= minLeft) {
                continue;
            }
            int r = tierRank(n);
            if (r > bestRank) {
                bestRank = r;
                best = i;
            }
        }
        return best;
    }

    double toolSpeedFactor(int slot) {
        if (slot < 0) {
            return 1.6;
        }
        ItemStack it = backpack.getItem(slot);
        if (it == null) {
            return 1.6;
        }
        return 1.0 / (1.0 + 0.15 * tierRank(it.getType().name()));
    }

    void damageTool(int slot) {
        if (slot < 0) {
            return;
        }
        ItemStack it = backpack.getItem(slot);
        if (it == null) {
            return;
        }
        ItemMeta meta = it.getItemMeta();
        if (meta instanceof Damageable d && !meta.isUnbreakable()) {
            d.setDamage(d.getDamage() + 1);
            it.setItemMeta(d);
            if (d.getDamage() >= it.getType().getMaxDurability()) {
                backpack.setItem(slot, null);
                shownHand = null;
                notifyOwner("tool-broke");
            } else {
                backpack.setItem(slot, it);
            }
        }
    }

    private static boolean isKeepItem(Material m) {
        String n = m.name();
        return n.endsWith("_PICKAXE") || n.endsWith("_AXE") || n.endsWith("_SHOVEL") || n.endsWith("_HOE")
                || n.endsWith("_SWORD") || n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE")
                || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS") || n.equals("SHEARS") || n.equals("SHIELD")
                || n.equals("BOW") || n.equals("CROSSBOW") || n.equals("TRIDENT") || n.equals("FISHING_ROD")
                || n.equals("FLINT_AND_STEEL") || m.isEdible();
    }

    // ------------------------------------------------------------------ dock storage

    private Container storageContainer() {
        if (storage == null || storage.getWorld() == null) {
            return null;
        }
        World w = storage.getWorld();
        if (!w.isChunkLoaded(storage.getBlockX() >> 4, storage.getBlockZ() >> 4)) {
            return null;
        }
        BlockState st = storage.getBlock().getState();
        return st instanceof Container c ? c : null;
    }

    boolean nearStorage(double distance) {
        Location me = location();
        if (me == null || storage == null || !LocUtil.sameWorld(me, storage)) {
            return false;
        }
        double dx = storage.getBlockX() + 0.5 - me.getX();
        double dy = storage.getBlockY() + 0.5 - me.getY();
        double dz = storage.getBlockZ() + 0.5 - me.getZ();
        return dx * dx + dy * dy + dz * dz <= distance * distance;
    }

    /** Items of this resource already waiting in the dock chest. */
    int storageCount(Resource r) {
        Container c = storageContainer();
        return c == null ? 0 : r.count(c.getInventory());
    }

    /** Moves everything except tools and food into the dock chest. Returns items moved, or -1 if the chest can't be used. */
    int depositToStorage() {
        return depositToStorage(false, java.util.Set.of());
    }

    /**
     * @param includeFood also deposit food (farm products)
     * @param reserve     item types of which the worker keeps 32 for itself (for example seeds to replant)
     */
    int depositToStorage(boolean includeFood, java.util.Set<Material> reserve) {
        Container c = storageContainer();
        if (c == null) {
            return -1;
        }
        Inventory chest = c.getInventory();
        int moved = 0;
        Map<Material, Integer> kept = new java.util.HashMap<>();
        for (int i = 0; i < backpack.getSize(); i++) {
            ItemStack it = backpack.getItem(i);
            if (it == null || it.getType().isAir()) {
                continue;
            }
            Material mat = it.getType();
            boolean keep = isKeepItem(mat) && !(includeFood && mat.isEdible() && !mat.name().endsWith("_SWORD"));
            if (keep) {
                continue;
            }
            int keepAmount = 0;
            if (reserve.contains(mat)) {
                int already = kept.getOrDefault(mat, 0);
                keepAmount = Math.min(32 - already, it.getAmount());
                kept.merge(mat, keepAmount, Integer::sum);
            }
            if (keepAmount >= it.getAmount()) {
                continue;
            }
            int before = it.getAmount() - keepAmount;
            ItemStack moving = it.clone();
            moving.setAmount(before);
            Map<Integer, ItemStack> left = chest.addItem(moving);
            if (left.isEmpty()) {
                if (keepAmount > 0) {
                    ItemStack stay = it.clone();
                    stay.setAmount(keepAmount);
                    backpack.setItem(i, stay);
                } else {
                    backpack.setItem(i, null);
                }
                moved += before;
            } else {
                ItemStack rest = left.values().iterator().next();
                ItemStack stay = it.clone();
                stay.setAmount(keepAmount + rest.getAmount());
                backpack.setItem(i, stay);
                moved += before - rest.getAmount();
            }
        }
        return moved;
    }

    // ------------------------------------------------------------------ items, stations, tools (Phase 2)

    int count(Material m) {
        int n = 0;
        for (ItemStack it : backpack.getContents()) {
            if (it != null && it.getType() == m) {
                n += it.getAmount();
            }
        }
        return n;
    }

    int storageCountOf(Material m) {
        Container c = storageContainer();
        if (c == null) {
            return 0;
        }
        int n = 0;
        for (ItemStack it : c.getInventory().getContents()) {
            if (it != null && it.getType() == m) {
                n += it.getAmount();
            }
        }
        return n;
    }

    /** Removes exactly n of an item from the backpack. Returns false (and removes nothing) if there is not enough. */
    boolean removeItems(Material m, int n) {
        if (n <= 0) {
            return true;
        }
        if (count(m) < n) {
            return false;
        }
        int left = n;
        for (int i = 0; i < backpack.getSize() && left > 0; i++) {
            ItemStack it = backpack.getItem(i);
            if (it == null || it.getType() != m) {
                continue;
            }
            int take = Math.min(left, it.getAmount());
            if (take == it.getAmount()) {
                backpack.setItem(i, null);
            } else {
                it.setAmount(it.getAmount() - take);
                backpack.setItem(i, it);
            }
            left -= take;
        }
        return true;
    }

    /** The best fuel in the backpack (not the one given), or null. */
    Material pickFuel(Material exclude) {
        Material best = null;
        int bestBurn = 0;
        for (ItemStack it : backpack.getContents()) {
            if (it == null || it.getType() == exclude) {
                continue;
            }
            int burn = Recipes.fuelTicks(it.getType());
            if (burn > bestBurn) {
                bestBurn = burn;
                best = it.getType();
            }
        }
        return best;
    }

    boolean nearBlock(Block b, double distance) {
        Location me = location();
        if (me == null || b == null || !b.getWorld().equals(me.getWorld())) {
            return false;
        }
        double dx = b.getX() + 0.5 - me.getX();
        double dy = b.getY() + 0.5 - me.getY();
        double dz = b.getZ() + 0.5 - me.getZ();
        return dx * dx + dy * dy + dz * dz <= distance * distance;
    }

    private static boolean emptyStack(ItemStack it) {
        return it == null || it.getType().isAir() || it.getAmount() <= 0;
    }

    /**
     * Finds a crafting table / furnace near the dock (or near the worker if there is no dock).
     *
     * @param emptyFurnaceOnly only furnaces with nothing inside (never touches someone else's items)
     * @param checkProtection  also ask protection plugins whether the owner may open it
     */
    Block findStation(Predicate<Material> kind, boolean emptyFurnaceOnly, boolean checkProtection) {
        Location me = location();
        Block found = findStationAround(me, me, kind, emptyFurnaceOnly, checkProtection);
        if (found == null && dock != null && me != null && LocUtil.sameWorld(dock, me)) {
            found = findStationAround(dock, me, kind, emptyFurnaceOnly, checkProtection);
        }
        return found;
    }

    private Block findStationAround(Location centre, Location me, Predicate<Material> kind,
                                    boolean emptyFurnaceOnly, boolean checkProtection) {
        if (centre == null || centre.getWorld() == null) {
            return null;
        }
        int r = plugin.getConfig().getInt("crafting.station-radius", 16);
        int vr = 8;
        World world = centre.getWorld();
        Player p = owner();
        Block best = null;
        double bestD = Double.MAX_VALUE;
        int cx = centre.getBlockX();
        int cy = centre.getBlockY();
        int cz = centre.getBlockZ();
        int minY = Math.max(world.getMinHeight(), cy - vr);
        int maxY = Math.min(world.getMaxHeight() - 1, cy + vr);
        for (int x = cx - r; x <= cx + r; x++) {
            for (int z = cz - r; z <= cz + r; z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    continue;
                }
                for (int y = minY; y <= maxY; y++) {
                    if (!kind.test(world.getType(x, y, z))) {
                        continue;
                    }
                    Block b = world.getBlockAt(x, y, z);
                    if (emptyFurnaceOnly) {
                        if (!(b.getState() instanceof Furnace f)) {
                            continue;
                        }
                        FurnaceInventory fi = f.getInventory();
                        if (!emptyStack(fi.getSmelting()) || !emptyStack(fi.getFuel()) || !emptyStack(fi.getResult())) {
                            continue;
                        }
                    }
                    if (checkProtection && (p == null || !plugin.protection().canOpen(p, b))) {
                        continue;
                    }
                    Location from = me != null ? me : centre;
                    double dx = x + 0.5 - from.getX();
                    double dy = y - from.getY();
                    double dz = z + 0.5 - from.getZ();
                    double d = dx * dx + dy * dy + dz * dz;
                    if (d < bestD) {
                        bestD = d;
                        best = b;
                    }
                }
            }
        }
        return best;
    }

    static int harvestLevel(String toolName) {
        if (toolName.startsWith("NETHERITE_") || toolName.startsWith("DIAMOND_")) return 3;
        if (toolName.startsWith("IRON_")) return 2;
        if (toolName.startsWith("STONE_") || toolName.startsWith("COPPER_")) return 1;
        return 0;
    }

    /** Highest mining level of a usable tool of this type in the backpack, or -1 if there is none. */
    int bestHarvest(ToolType type) {
        int minLeft = plugin.getConfig().getInt("mining.min-tool-durability-left", 5);
        int best = -1;
        for (ItemStack it : backpack.getContents()) {
            if (it == null) {
                continue;
            }
            String n = it.getType().name();
            if (n.endsWith(type.suffix) && remaining(it) > minLeft) {
                best = Math.max(best, harvestLevel(n));
            }
        }
        return best;
    }

    private boolean ownerFar() {
        Player p = owner();
        Location me = lastLocation;
        if (p == null || me == null) {
            return true;
        }
        double near = plugin.getConfig().getDouble("chunks.near-owner-distance", 64);
        Location ol = p.getLocation();
        return !LocUtil.sameWorld(me, ol) || me.distanceSquared(ol) > near * near;
    }

    /** Lines for the side panel (kept short so they fit on screen). */
    List<String> panelLines() {
        List<String> out = new ArrayList<>();
        Task t = activeTask();
        String task = t == null ? "none" : t.describe();
        if (task.length() > 26) {
            task = task.substring(0, 25) + "~";
        }
        String act = activity.length() > 26 ? activity.substring(0, 25) + "~" : activity;
        out.add("&7Doing: &f" + act);
        out.add("&7Task: &f" + task);
        out.add("&7Progress: &f" + (t == null ? "-" : t.progress()));
        out.add("&7Queue: &f" + tasks.size() + " &7Pack: &f" + usedSlots() + "/27");
        out.add("&7Mode: &f" + mode.name().toLowerCase() + "&7/&f" + combat.name().toLowerCase());
        Location l = location();
        out.add("&7At: &f" + (l == null ? "-" : LocUtil.fmt(l)));
        return out;
    }

    // ------------------------------------------------------------------ XP and levels

    int level() {
        int base = Math.max(1, plugin.getConfig().getInt("xp.base-level-xp", 100));
        int lvl = 1;
        while (lvl < 100 && xp >= base * (lvl + 1) * lvl / 2) {
            lvl++;
        }
        return lvl;
    }

    void addXp(int n) {
        if (n <= 0) {
            return;
        }
        int before = level();
        xp += n;
        int after = level();
        if (after > before) {
            notifyOwner("level-up", "level", after);
        }
    }

    double speedBonus() {
        FileConfiguration c = plugin.getConfig();
        double per = c.getDouble("xp.speed-bonus-per-level", 0.03);
        double max = c.getDouble("xp.max-speed-bonus", 0.5);
        return Math.min(max, (level() - 1) * per);
    }

    // ------------------------------------------------------------------ status text

    List<String> statusLines() {
        List<String> out = new ArrayList<>();
        String state;
        if (!wantSpawned) {
            state = "resting (owner offline)";
        } else if (!isSpawned()) {
            state = "respawning";
        } else if (activeTask() != null) {
            state = "working";
        } else {
            state = "idle";
        }
        out.add("&7State: &f" + state);
        out.add("&7Doing: &f" + activity);
        out.add("&7Mode: &f" + mode.name().toLowerCase() + " &8/ &fcombat " + combat.name().toLowerCase());
        out.add("&7Level: &f" + level() + " &8(" + xp + " xp)");
        out.add("&7Location: &f" + LocUtil.fmt(location()));
        out.add("&7Dock: &f" + LocUtil.fmt(dock));
        out.add("&7Dock chest: &f" + LocUtil.fmt(storage));
        Task t = activeTask();
        out.add("&7Task: &f" + (t == null ? "none" : t.describe() + " (" + t.progress() + ")"));
        out.add("&7Queued tasks: &f" + tasks.size());
        out.add("&7Backpack: &f" + usedSlots() + "/27 slots");
        out.add("&7Server load: &f" + plugin.performance().label());
        return out;
    }

    /** Drops everything on the ground and removes the NPC (used when an admin removes a worker). */
    void dropEverything() {
        Location where = location();
        if (where == null) {
            where = lastLocation != null ? lastLocation : dock;
        }
        if (where != null && where.getWorld() != null) {
            for (ItemStack it : backpack.getContents()) {
                if (it != null && !it.getType().isAir()) {
                    where.getWorld().dropItemNaturally(where, it);
                }
            }
        }
        backpack.clear();
    }
}
