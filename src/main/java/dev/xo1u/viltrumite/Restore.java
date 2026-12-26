package dev.xo1u.viltrumite;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;

/** Every block the plugin breaks (or lands as debris) is put back exactly as it was after 2 minutes. */
public final class Restore implements Listener {
    private static final long DELAY_TICKS = 2400L;
    public static final String DEBRIS_TAG = "xosvm_debris";
    /** true while the plugin itself triggers an explosion, so its destroyed blocks are recorded */
    public static boolean capture = false;

    private record Key(UUID world, int x, int y, int z) {}
    private static final class Entry { Key key; BlockState snap; Material expect; long due; boolean forced; }
    private static final Map<Key, Entry> pending = new HashMap<>();
    private static final ArrayDeque<Entry> queue = new ArrayDeque<>();
    private static long now = 0;

    private static Key key(Block b) { return new Key(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ()); }

    /** Call BEFORE the block is changed. Only the first change of a position is kept (that is the original block). */
    public static void record(Block b) {
        if (b.getType().isAir()) return;
        Key k = key(b);
        if (pending.containsKey(k)) return;
        Entry e = new Entry(); e.key = k; e.snap = b.getState(); e.due = now + DELAY_TICKS;
        pending.put(k, e); queue.add(e);
    }

    /** A plugin debris block is about to land on `b`: remember the old state and remove what lands there later. */
    private static void recordLanding(Block b, Material landing) {
        Key k = key(b);
        Entry e = pending.get(k);
        if (e != null) { e.forced = true; return; }          // original break entry will remove the debris too
        e = new Entry(); e.key = k; e.snap = b.getState(); e.expect = landing; e.due = now + DELAY_TICKS;
        pending.put(k, e); queue.add(e);
    }

    /** Debris spawned by the plugin: lands for show, then disappears with the restore. */
    public static void debris(FallingBlock fb) { fb.setDropItem(false); fb.addScoreboardTag(DEBRIS_TAG); }

    /** Run every second. */
    public static void tick(int ticksElapsed) {
        now += ticksElapsed;
        while (!queue.isEmpty() && queue.peek().due <= now) {
            Entry e = queue.poll();
            if (!restore(e, false)) { e.due = now + 600; queue.add(e); }   // chunk unloaded / not ready: retry in 30s
        }
    }

    /** Server stopping: put everything back right away. */
    public static void restoreAll() {
        for (Entry e : new ArrayList<>(queue)) restore(e, true);
        queue.clear(); pending.clear();
    }

    private static boolean restore(Entry e, boolean force) {
        World w = Bukkit.getWorld(e.key.world);
        if (w == null) { pending.remove(e.key); return true; }
        if (!force && !w.isChunkLoaded(e.key.x >> 4, e.key.z >> 4)) return false;
        Block b = w.getBlockAt(e.key.x, e.key.y, e.key.z);
        Material cur = b.getType();
        boolean ok;
        if (e.expect != null) ok = cur == e.expect;                           // landed debris
        else ok = cur.isAir() || cur == Material.WATER || cur == Material.LAVA || e.forced; // never overwrite something a player built
        if (ok) e.snap.update(true, false);
        pending.remove(e.key);
        return true;
    }

    // ---- listeners
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (!capture) return;
        for (Block b : e.blockList()) record(b);
    }

    /** Debris landing: keep the block that gets replaced / vanishing after 2 minutes. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLand(EntityChangeBlockEvent e) {
        Entity en = e.getEntity();
        if (en instanceof FallingBlock fb && fb.getScoreboardTags().contains(DEBRIS_TAG) && !e.getBlock().getType().isAir() == false)
            recordLanding(e.getBlock(), fb.getBlockData().getMaterial());
    }
}
