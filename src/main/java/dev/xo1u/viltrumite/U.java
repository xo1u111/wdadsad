package dev.xo1u.viltrumite;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.util.Vector;

/** Small helpers. Sounds use vanilla string ids resolved from the Yarn names. */
public final class U {
    private U() {}
    public static final java.util.Random R = new java.util.Random();

    public static DamageSource src(DamageType t, Entity cause) {
        DamageSource.Builder b = DamageSource.builder(t);
        if (cause != null) b.withCausingEntity(cause).withDirectEntity(cause);
        return b.build();
    }
    public static void hurt(LivingEntity target, DamageType t, Entity cause, double amount) {
        target.damage(amount, src(t, cause));
    }
    public static void sound(World w, Location l, String id, SoundCategory c, float vol, float pitch) {
        w.playSound(l, id, c, vol, pitch);
    }
    public static void sound(World w, Location l, String id, float vol, float pitch) {
        w.playSound(l, id, SoundCategory.PLAYERS, vol, pitch);
    }
    public static Vector center(Entity e) { return e.getBoundingBox().getCenter(); }
    public static Vector horizForward(Player p) {
        float y = p.getLocation().getYaw() * (float) (Math.PI / 180.0);
        return new Vector(-Math.sin(y), 0, Math.cos(y));
    }
    public static boolean air(Block b) { return b.getType().isAir(); }
    public static boolean fluid(Block b) { return b.isLiquid(); }
    public static float hard(Block b) { return b.getType().getHardness(); }
    public static void setAir(Block b) { Restore.record(b); b.setType(Material.AIR, false); }
    /** break with optional drop chance (percent/100), like Block.dropStacks + setBlockState(AIR). */
    public static void breakDrop(Block b, double chance) {
        if (R.nextDouble() < chance) { Restore.record(b); b.breakNaturally(); } else setAir(b);
    }
    /** world.breakBlock(pos, drop): break effect (2001) + optional drops. */
    public static void breakBlock(Block b, boolean drop) {
        if (drop) { Restore.record(b); b.breakNaturally(); return; }
        b.getWorld().playEffect(b.getLocation(), Effect.STEP_SOUND, b.getBlockData());
        setAir(b);
    }
    /** damage() that reports whether any health/absorption was removed (Yarn: boolean damage()). */
    /** Expanding ring sprite (stand-in for the client-only block ring VFX), shown to everyone nearby. */
    public static void ring(org.bukkit.plugin.Plugin pl, Location at) {
        org.bukkit.inventory.ItemStack it = new org.bukkit.inventory.ItemStack(Material.BLAZE_POWDER);
        org.bukkit.inventory.meta.ItemMeta im = it.getItemMeta();
        im.setItemModel(new NamespacedKey("xosviltrumite", "block_ring")); it.setItemMeta(im);
        ItemDisplay d = at.getWorld().spawn(at, ItemDisplay.class, e -> {
            e.setItemStack(it); e.setBillboard(Display.Billboard.CENTER);
            e.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.AxisAngle4f(), new org.joml.Vector3f(0.4f), new org.joml.AxisAngle4f()));
            e.setInterpolationDuration(8); e.setInterpolationDelay(0); e.setPersistent(false);
        });
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            d.setInterpolationDelay(0);
            d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.AxisAngle4f(), new org.joml.Vector3f(2.4f), new org.joml.AxisAngle4f()));
        }, 1L);
        Bukkit.getScheduler().runTaskLater(pl, d::remove, 10L);
    }
    public static void swing(Player p, boolean left) { if (left) p.swingOffHand(); else p.swingMainHand(); }
    /** Full-screen white flash through a title using the pack's huge overlay glyph (client shader stand-in). */
    public static void flash(Player p, int fadeOutTicks) {
        net.kyori.adventure.text.Component c = net.kyori.adventure.text.Component.text("\uE000")
            .font(net.kyori.adventure.key.Key.key("xosviltrumite", "overlay"));
        p.showTitle(net.kyori.adventure.title.Title.title(c, net.kyori.adventure.text.Component.empty(),
            net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(50), java.time.Duration.ofMillis(fadeOutTicks * 50L))));
    }
    /** Custom pack sprite (xosviltrumite:<name>) as an expanding display entity: the server-side stand-in for client particles/VFX. */
    public static void vfx(org.bukkit.plugin.Plugin pl, Location at, String name, float s0, float s1, int ticks, boolean flat) {
        org.bukkit.inventory.ItemStack it = new org.bukkit.inventory.ItemStack(Material.BLAZE_POWDER);
        org.bukkit.inventory.meta.ItemMeta im = it.getItemMeta();
        im.setItemModel(new NamespacedKey("xosviltrumite", name)); it.setItemMeta(im);
        org.joml.AxisAngle4f rot = flat ? new org.joml.AxisAngle4f((float) Math.toRadians(-90), 1, 0, 0) : new org.joml.AxisAngle4f();
        ItemDisplay d = at.getWorld().spawn(at, ItemDisplay.class, e -> {
            e.setItemStack(it); e.setBillboard(flat ? Display.Billboard.FIXED : Display.Billboard.CENTER);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), rot, new org.joml.Vector3f(s0), new org.joml.AxisAngle4f()));
            e.setInterpolationDuration(ticks); e.setInterpolationDelay(0); e.setPersistent(false); e.setViewRange(2.0f);
        });
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            d.setInterpolationDelay(0);
            d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), rot, new org.joml.Vector3f(s1), new org.joml.AxisAngle4f()));
        }, 1L);
        Bukkit.getScheduler().runTaskLater(pl, d::remove, ticks + 2L);
    }
    public static boolean hurtOk(LivingEntity t, DamageType type, Entity cause, double amt) {
        double before = t.getHealth() + t.getAbsorptionAmount();
        t.damage(amt, src(type, cause));
        return t.isDead() || t.getHealth() + t.getAbsorptionAmount() < before;
    }
    public static void blockParticle(World w, Block b, int count, double spread, double speed) {
        try {
            w.spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), count, spread, spread, spread, speed, b.getBlockData());
        } catch (Throwable ignored) {}
    }
    public static void particle(World w, Particle p, Location l, int n, double dx, double dy, double dz, double sp) {
        w.spawnParticle(p, l, n, dx, dy, dz, sp);
    }
    public static LivingEntity asLiving(Entity e) { return e instanceof LivingEntity l ? l : null; }
    public static boolean explodeAs(World w, Location l, float power, boolean fire, boolean blocks, Entity src) {
        Restore.capture = true;
        try { return w.createExplosion(l, power, fire, blocks, src); } finally { Restore.capture = false; }
    }
}
