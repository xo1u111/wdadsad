package dev.xo1u.viltrumite;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.potion.*;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

/** Core abilities. Constants/logic copied from PlayerEntityCoreMixin + the *Manager classes of viltrumitecore. */
public final class Abilities implements Listener {
    private final Main m;
    public Abilities(Main m) { this.m = m; }

    static final double BASE_DAMAGE = 19;
    static final NamespacedKey K_ATK = new NamespacedKey("xosviltrumite", "base_damage");
    static final NamespacedKey K_SPD = new NamespacedKey("xosviltrumite", "super_speed");
    static final NamespacedKey K_CHG = new NamespacedKey("xosviltrumite", "charging");
    static final String CUSTOM_NS = "xosviltrumite:";

    // launched-entity registry (PunchImpactManager.LAUNCHED_ENTITIES)
    static final class Launch { Vector vel; int ticksLeft; UUID launcher; boolean isPlayer; }
    final Map<UUID, Launch> launched = new HashMap<>();
    // bleeding (ChopImpactManager)
    static final class Bleed { double perTick; int ticksLeft; UUID attacker; }
    final Map<UUID, Bleed> bleeding = new HashMap<>();
    // thunderclaps in flight (ThunderClapManager)
    static final class Clap { World w; Vector origin, dir; UUID owner; int age; }
    final List<Clap> claps = new ArrayList<>();
    // charge-punch pulls: owner -> targets
    final Map<UUID, List<LivingEntity>> pulls = new HashMap<>();
    final Map<UUID, UUID> grabbedBy = new HashMap<>(); // target -> holder
    UUID explosionShield;

    double cfg(String k, double d) { return m.getConfig().getDouble(k, d); }

    // ------------------------------------------------------------------ command entry
    public void run(Player p, PS s, String a) {
        switch (a) {
            case "punch" -> punch(p, s);
            case "chop" -> chop(p, s);
            case "thunderclap" -> thunderclap(p, s);
            case "block" -> block(p, s);
            case "grab" -> grab(p, s);
            case "lock" -> lock(p, s);
            case "barrage" -> barrage(p, s);
            case "charge_punch", "chargepunch", "charge" -> chargePunch(p, s);
            case "dash" -> dash(p, s);
            case "speed" -> speed(p, s);
            case "drill", "drilling" -> { s.drill = !s.drill; msg(p, "Drilling " + (s.drill ? "on" : "off")); }
            case "boost" -> m.flight.boost(p, s);
            case "takeoff" -> m.flight.takeoff(p, s);
            case "land" -> m.flight.stopFlight(p, s);
            case "select", "next" -> m.items.cycle(p, s, 1);
            case "prev" -> m.items.cycle(p, s, -1);
            default -> msg(p, "Unknown ability.");
        }
    }
    /** Short notices are folded into the one combined HUD (Items.hud) so they never fight with the flight / ability readout. */
    static void msg(Player p, String t) { PS s = Main.get().st(p); s.hudMsg = t; s.hudMsgTicks = 50; }

    boolean idleForNew(PS s) { return s.punchTicks <= 0 && s.chopTicks <= 0 && s.thunderclapTicks <= 0 && !s.blocking && !s.barraging && s.barrageTicks == 0 && s.chargeTicks == 0; }

    // ------------------------------------------------------------------ requests
    void punch(Player p, PS s) {
        if (s.punchTicks <= 0 && s.chopTicks <= 0 && s.thunderclapTicks <= 0 && !s.blocking && !s.barraging && s.barrageTicks == 0
                && s.chargeTicks == 0 && s.punchCooldown <= 0) {
            boolean right = s.tryingToGrab || s.grabbed != null;
            s.leftArm = !right && U.R.nextBoolean();
            s.punchTicks = 20; s.punchCooldown = 40;
            U.swing(p, s.leftArm);
            s.punchStrength = s.flight != PS.FS.NONE ? s.throttle : 0f;
        }
    }
    void chop(Player p, PS s) {
        if (s.chopTicks <= 0 && s.punchTicks <= 0 && s.thunderclapTicks <= 0 && !s.blocking && !s.barraging && s.barrageTicks == 0 && s.chargeTicks == 0) {
            boolean right = s.tryingToGrab || s.grabbed != null;
            s.leftChop = !right && U.R.nextBoolean();
            s.chopType = U.R.nextInt(2);
            s.chopTicks = 20; s.chopHit.clear();
            U.swing(p, s.leftChop);
        }
    }
    void thunderclap(Player p, PS s) {
        if (s.thunderclapTicks <= 0 && s.punchTicks <= 0 && s.chopTicks <= 0 && !s.blocking && !s.barraging && s.barrageTicks == 0 && s.chargeTicks == 0)
            { s.thunderclapTicks = 20; U.swing(p, false); U.swing(p, true); }
    }
    void block(Player p, PS s) {
        if (s.tryingToGrab || s.dashing || s.punchTicks > 0 || s.chopTicks > 0 || s.thunderclapTicks > 0 || s.barraging
                || s.barrageTicks != 0 || s.chargeTicks != 0 || s.blockCooldown > 0 && !s.blocking) return;
        if (!s.blocking) { s.blocking = true; s.internalBlockTicks = 40; }
        else { s.blocking = false; s.blockCooldown = 60; }
    }
    void grab(Player p, PS s) {
        boolean leftP = s.punchTicks > 0 && s.leftArm, leftC = s.chopTicks > 0 && s.leftChop;
        if (s.blocking || leftP || leftC || s.thunderclapTicks > 0 || s.barraging || s.barrageTicks != 0 || s.chargeTicks != 0) return;
        if (grabbedBy.containsKey(p.getUniqueId())) return; // being held
        if (s.grabbed != null) releaseGrab(p, s);
        else if (s.tryingToGrab) s.tryingToGrab = false;
        else s.tryingToGrab = true;
    }
    void speed(Player p, PS s) {
        if (s.flight != PS.FS.NONE) return;
        s.superSpeed = !s.superSpeed;
    }
    void dash(Player p, PS s) {
        if (s.blocking || s.dashing || s.chargeTicks != 0) return;
        if (s.flight != PS.FS.NONE && s.flight != PS.FS.HOVER) return; // original gating: flight state NONE or HOVER
        s.dashing = true; s.dashTicks = 0;
        Fx.burst(s, Fx.DASH, 8); // dash_impact shader stand-in
        U.vfx(m, p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(1.5)), "speed_lines", 1.5f, 4.0f, 6, false);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation().add(0, 1, 0), 20, 0.4, 0.5, 0.4, 0.15);
        U.sound(p.getWorld(), p.getLocation(), CUSTOM_NS + "dash", 1.5f, 1.0f);
    }
    void barrage(Player p, PS s) {
        // toggle (hold-key replacement): first call starts, second releases
        if (s.barraging) { s.barraging = false; s.barrageCooldown = 80; return; }
        if (s.blocking || s.dashing || s.chopTicks > 0 || s.punchTicks > 0 || s.thunderclapTicks > 0 || s.tryingToGrab || s.grabbed != null
                || s.barrageTicks < 0 || s.barrageCooldown > 0 || s.chargeTicks != 0) return;
        s.barraging = true;
    }
    void chargePunch(Player p, PS s) {
        if (s.chargingPunch) { s.chargingPunch = false; return; } // release
        if (s.blocking || s.dashing || s.punchTicks > 0 || s.chopTicks > 0 || s.thunderclapTicks > 0 || s.barraging || s.barrageTicks != 0
                || s.tryingToGrab || s.grabbed != null || s.chargeCooldown > 0 || s.chargeTicks != 0 || grabbedBy.containsKey(p.getUniqueId())) return;
        s.chargingPunch = true;
    }
    /** max distance to acquire a lock-on target (config lockRange, or /powers lockrange <blocks>); a held lock breaks at 1.5x that */
    double lockRange() { return Math.max(1.0, Math.min(512.0, cfg("lockRange", 64.0))); }

    void lock(Player p, PS s) {
        if (s.lockTarget != null) { s.lockTarget = null; return; }
        Location eye = p.getEyeLocation(); Vector dir = eye.getDirection().normalize();
        double range = lockRange(), best = Math.cos(Math.toRadians(cfg("lockCone", 45.0)));
        LivingEntity pick = null;
        for (Entity e : p.getWorld().getNearbyEntities(eye, range, range, range)) {
            if (!(e instanceof LivingEntity le) || le == p || le == s.grabbed || le.isDead() || !le.isValid()) continue;
            if (le instanceof Player pl && pl.getGameMode() == GameMode.SPECTATOR) continue;
            Vector to = aimPoint(le).subtract(eye.toVector()); double len = to.length();
            if (len < 0.01 || len > range) continue;
            // a target the crosshair is directly on always wins; otherwise the one closest to the crosshair inside the cone
            RayTraceResult hit = le.getBoundingBox().rayTrace(eye.toVector(), dir, range);
            double cos = dir.dot(to.clone().multiply(1.0 / len)) + (hit != null ? 1.0 : 0.0);
            if (cos <= best || !(los(p, le) || losPoint(p, le.getEyeLocation().toVector()))) continue;
            best = cos; pick = le;
        }
        if (pick != null) { s.lockTarget = pick; s.lockedSightLost = 0; }
    }
    /** centre of the target's body (bounding box), the point the lock aims at */
    static Vector aimPoint(LivingEntity t) { return t.getBoundingBox().getCenter(); }
    boolean losPoint(Player p, Vector b) {
        Location a = p.getEyeLocation(); Vector d = b.clone().subtract(a.toVector()); double len = d.length();
        if (len < 0.01) return true;
        return p.getWorld().rayTraceBlocks(a, d.normalize(), len, FluidCollisionMode.NEVER, true) == null;
    }
    boolean los(Player p, LivingEntity t) {
        Location a = p.getEyeLocation(); Location b = aimPoint(t).toLocation(t.getWorld());
        Vector d = b.toVector().subtract(a.toVector()); double len = d.length();
        if (len < 0.01) return true;
        RayTraceResult r = p.getWorld().rayTraceBlocks(a, d.normalize(), len, FluidCollisionMode.NEVER, true);
        return r == null;
    }

    public void reset(Player p, PS s) {
        releaseGrab(p, s);
        s.punchTicks = s.chopTicks = s.thunderclapTicks = 0; s.dashing = false; s.blocking = false; s.barraging = false; s.chargingPunch = false;
        s.barrageTicks = 0; s.chargeTicks = 0; s.superSpeed = false; s.tryingToGrab = false; s.lockTarget = null;
        mod(p, Attribute.ATTACK_DAMAGE, K_ATK, 0, false); mod(p, Attribute.MOVEMENT_SPEED, K_SPD, 0, false);
        AttributeInstance st = p.getAttribute(Attribute.STEP_HEIGHT); if (st != null) st.setBaseValue(0.6);
    }

    static void mod(Player p, Attribute at, NamespacedKey key, double val, boolean on) {
        AttributeInstance ai = p.getAttribute(at);
        if (ai == null) return;
        AttributeModifier ex = null;
        for (AttributeModifier am : ai.getModifiers()) if (am.getKey().equals(key)) ex = am;
        if (on) {
            if (ex != null && ex.getAmount() == val) return;
            if (ex != null) ai.removeModifier(ex);
            ai.addModifier(new AttributeModifier(key, val, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.ANY));
        } else if (ex != null) ai.removeModifier(ex);
    }

    // ------------------------------------------------------------------ per player tick
    public void tickPlayer(Player p, PS s) {
        if (s.punchCooldown > 0) s.punchCooldown--;
        mod(p, Attribute.ATTACK_DAMAGE, K_ATK, BASE_DAMAGE, true);
        passives(p, s);
        tickPunch(p, s);
        tickDash(p, s);
        m.flight.tickDrill(p, s);
        tickGrab(p, s);
        tickBlock(p, s);
        tickSuperSpeed(p, s);
        tickChop(p, s);
        tickThunderclap(p, s);
        tickBarrage(p, s);
        tickChargePunch(p, s);
        tickLock(p, s);
        if (s.flight != PS.FS.NONE) s.superSpeed = false;
    }

    void passives(Player p, PS s) {
        // exhaustion x0.005 unless food >= 20 : handled by keeping exhaustion tiny
        float ex = p.getExhaustion();
        if (p.getFoodLevel() < 20 && ex > s.prevExh) { ex = s.prevExh + (ex - s.prevExh) * 0.005f; p.setExhaustion(ex); }
        s.prevExh = ex;
        if (!p.getAllowFlight()) p.setAllowFlight(true);
        if (!m.getConfig().getBoolean("passiveDefense", false)) return; // regen, fire/freeze/drowning and potion immunity are opt-in
        if (s.tick % 40 == 0 && p.getHealth() < p.getAttribute(Attribute.MAX_HEALTH).getValue())
            p.setHealth(Math.min(p.getAttribute(Attribute.MAX_HEALTH).getValue(), p.getHealth() + cfg("healFactor", 1.0)));
        p.setFireTicks(0); p.setFreezeTicks(0); p.setRemainingAir(p.getMaximumAir());
        for (PotionEffect e : p.getActivePotionEffects()) if (HARMFUL.contains(e.getType())) p.removePotionEffect(e.getType());
    }
    static final Set<PotionEffectType> HARMFUL = Set.of(PotionEffectType.SLOWNESS, PotionEffectType.MINING_FATIGUE,
            PotionEffectType.INSTANT_DAMAGE, PotionEffectType.NAUSEA, PotionEffectType.BLINDNESS, PotionEffectType.HUNGER,
            PotionEffectType.WEAKNESS, PotionEffectType.POISON, PotionEffectType.WITHER, PotionEffectType.LEVITATION,
            PotionEffectType.UNLUCK, PotionEffectType.DARKNESS);

    void syncYaw(Player p) { p.setBodyYaw(p.getLocation().getYaw()); }

    // ---- punch
    void tickPunch(Player p, PS s) {
        if (s.punchTicks <= 0) return;
        syncYaw(p);
        if (s.punchStrength > 0 && s.flight != PS.FS.NONE) {
            s.throttle -= s.punchStrength / 3f;
            if (s.throttle <= 0) { s.throttle = 0; m.flight.switchToHover(p, s); }
        }
        if (s.punchTicks == 15) {
            executePunch(p, s); Fx.burst(s, Fx.PUNCH, 6);
            World w = p.getWorld(); Location l = p.getLocation();
            U.vfx(m, p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(2.5)), "impact_burst", 1.0f, 5.0f, 6, false);
            U.sound(w, l, CUSTOM_NS + "punch_impact", 1.5f, 1.0f);
            U.sound(w, l, "minecraft:entity.generic.explode", 0.5f, 1.5f);
            U.sound(w, l, "minecraft:entity.player.attack.sweep", 1.0f, 0.6f);
        }
        s.punchTicks--;
    }

    boolean cone(Vector rel, Vector dir, double rIn, double rOut, double minCos, double axisLen, double axisR2) {
        double d = rel.length(); if (d < 0.001) return false;
        double h = rel.dot(dir); double dist2 = d * d - h * h;
        boolean main = d >= rIn && d <= rOut && h / d >= minCos;
        boolean axis = h > 0 && h <= axisLen && dist2 <= axisR2;
        return main || axis;
    }

    void executePunch(Player p, PS s) {
        World w = p.getWorld();
        Vector eye = p.getEyeLocation().toVector(); Vector dir = p.getEyeLocation().getDirection().normalize();
        float str = s.punchStrength;
        double dmg = BASE_DAMAGE;
        double finalDamage = dmg * 2 + str * dmg * 3;
        double launch = 4.5 + str * 5.5;
        double scale = 1 + str * 1.5;
        Vector apex = eye.clone().subtract(dir.clone().multiply(2));
        double rOut = 9 * scale, rBase = rOut, rIn = 1 * scale;
        double minCos = rOut / Math.sqrt(rOut * rOut + rBase * rBase);
        Location al = apex.toLocation(w);
        Set<UUID> hit = new HashSet<>();
        final LivingEntity grabbedTarget = s.grabbed;
        boolean grabbedWasHit = false;
        for (Entity e : w.getNearbyEntities(al, rBase, rBase, rBase)) {
            if (!(e instanceof LivingEntity t) || e == p) continue;
            Vector rel = U.center(t).subtract(apex);
            if (!cone(rel, dir, rIn, rOut, minCos, 3.5 * scale, 2.25 * scale * scale)) continue;
            hit.add(t.getUniqueId());
            if (t == grabbedTarget) grabbedWasHit = true;
            releaseGrab(p, s);
            U.hurt(t, DamageType.PLAYER_ATTACK, p, finalDamage);
            PS ts = t instanceof Player tp && Access.ok(tp) ? m.st(tp) : null;
            boolean blocking = ts != null && ts.blocking;
            boolean facing = false;
            if (blocking) {
                Vector tl = t.getLocation().getDirection().normalize();
                Vector toAtt = p.getLocation().toVector().subtract(t.getLocation().toVector()).normalize();
                facing = tl.dot(toAtt) > 0;
            }
            if (blocking && facing) {
                t.setVelocity(dir.clone().multiply(1.5).add(new Vector(0, 0.2, 0)));
            } else {
                if (blocking) { ts.blocking = false; }
                Vector v = dir.clone().multiply(launch).add(new Vector(0, 0.5, 0));
                t.setVelocity(v);
                if (ts != null) m.flight.stopFlight((Player) t, ts);
                register(t, v, 30, p);
            }
        }
        if (grabbedTarget != null && !grabbedWasHit) {
            releaseGrab(p, s);
            U.hurt(grabbedTarget, DamageType.PLAYER_ATTACK, p, finalDamage);
            Vector v = dir.clone().multiply(launch).add(new Vector(0, 0.5, 0));
            grabbedTarget.setVelocity(v);
            if (grabbedTarget instanceof Player gp && Access.ok(gp)) m.flight.stopFlight(gp, m.st(gp));
            register(grabbedTarget, v, 30, p);
        }
        breakBlocks(p, w, apex, dir, scale, rIn, rOut, minCos);
    }

    void register(LivingEntity t, Vector v, int ticks, Player launcher) {
        Launch l = new Launch(); l.vel = v.clone(); l.ticksLeft = ticks; l.launcher = launcher.getUniqueId(); l.isPlayer = t instanceof Player;
        launched.put(t.getUniqueId(), l);
    }

    void breakBlocks(Player p, World w, Vector apex, Vector dir, double scale, double rIn, double rOut, double minCos) {
        int sr = (int) Math.ceil(9 * scale);
        double chance = cfg("punchBlockDropChance", 40) / 100.0;
        boolean any = false;
        int ax = (int) Math.floor(apex.getX()), ay = (int) Math.floor(apex.getY()), az = (int) Math.floor(apex.getZ());
        for (int x = ax - sr; x <= ax + sr; x++) for (int y = ay - sr; y <= ay + sr; y++) for (int z = az - sr; z <= az + sr; z++) {
            Vector rel = new Vector(x + 0.5, y + 0.5, z + 0.5).subtract(apex);
            double d2 = rel.lengthSquared(); if (d2 < 0.01) continue;
            if (d2 > rOut * rOut) continue;
            double d = Math.sqrt(d2); if (d < 0.1 || d > rOut) continue;
            double h = rel.dot(dir); double ax2 = d2 - h * h;
            boolean main = d >= rIn && h / d >= minCos;
            boolean tunnel = d < 5 * scale && ax2 <= 2.5 * scale * scale && h > 0;
            if (!(main || tunnel)) continue;
            Block b = w.getBlockAt(x, y, z);
            if (U.air(b) || U.hard(b) < 0) continue;
            U.blockParticle(w, b, 15, 0.25, 0.05);
            U.breakDrop(b, chance); any = true;
        }
        if (any) U.sound(w, apex.toLocation(w), "minecraft:block.stone.break", SoundCategory.BLOCKS, 2.0f, 0.5f);
    }

    // ---- launched entity physics (tickMeteorPhysics)
    public void tickManagers() {
        tickLaunched(); tickBleeding(); tickClaps(); tickHeat();
        // lock/grab bookkeeping cleanup handled per player
    }

    // LivingEntityHeatMixin: held by a player with flightTicks > 200 -> +0.005/tick; otherwise -0.005; damage onFire 1 every 20 ticks while heat > 0
    final Map<UUID, Float> heat = new HashMap<>();
    void tickHeat() {
        Set<UUID> ids = new HashSet<>(heat.keySet()); ids.addAll(grabbedBy.keySet());
        for (UUID id : ids) {
            Entity en = Bukkit.getEntity(id);
            if (!(en instanceof LivingEntity t)) { heat.remove(id); continue; }
            float h = heat.getOrDefault(id, 0f);
            boolean heating = false;
            if (m.getConfig().getBoolean("heatEnabled", true) && t.getScoreboardTags().contains("ViltrumiteGrabbed")) {
                UUID holder = grabbedBy.get(id); Player hp = holder == null ? null : Bukkit.getPlayer(holder);
                if (hp != null && Access.ok(hp)) heating = m.st(hp).flightTicks > 200;
            }
            if (heating || h > 0f) {
                float nh = Math.max(0f, Math.min(1f, heating ? h + 0.005f : h - 0.005f));
                if (nh != h) { if (nh <= 0f) heat.remove(id); else heat.put(id, nh); }
                if (nh > 0f && !t.isDead() && t.getTicksLived() % 20 == 0) U.hurt(t, DamageType.ON_FIRE, null, 1.0);
            }
        }
    }

    void tickLaunched() {
        double vap = cfg("punchBlockDropChance", 40) / 100.0;
        for (Iterator<Map.Entry<UUID, Launch>> it = launched.entrySet().iterator(); it.hasNext();) {
            var en = it.next(); Launch d = en.getValue();
            Entity e = Bukkit.getEntity(en.getKey());
            if (e == null || !(e instanceof LivingEntity le) || e.isDead()) { it.remove(); continue; }
            double speed = d.vel.length();
            if (d.isPlayer) { d.ticksLeft--; if (d.ticksLeft <= 0) { it.remove(); continue; } }
            if (!e.getChunk().isLoaded() || speed < 0.5) { it.remove(); continue; }
            World w = e.getWorld();
            BoundingBox tb = e.getBoundingBox().expandDirectional(d.vel).expand(0.2);
            int broken = 0; boolean unbreakable = false;
            for (int x = (int) Math.floor(tb.getMinX()); x <= (int) Math.floor(tb.getMaxX()); x++)
                for (int y = (int) Math.floor(tb.getMinY()); y <= (int) Math.floor(tb.getMaxY()); y++)
                    for (int z = (int) Math.floor(tb.getMinZ()); z <= (int) Math.floor(tb.getMaxZ()); z++) {
                        Block b = w.getBlockAt(x, y, z);
                        if (U.air(b) || U.fluid(b)) continue;
                        float h = U.hard(b);
                        if (h >= 0 && h <= 50) {
                            U.breakBlock(b, !(U.R.nextDouble() < vap));
                            broken++;
                        } else if (h < 0) unbreakable = true;
                    }
            double area = e.getWidth() * e.getHeight();
            double base = speed * Math.max(4.0, Math.min(area * 3.0, 32.0));
            double down = d.vel.getY() < -0.5 ? Math.abs(d.vel.getY()) / speed : 0;
            double dyn = base * (1.0 - down * 0.6);
            if (unbreakable || broken > dyn) {
                float power = (float) Math.max(3.0, speed);
                Player owner = Bukkit.getPlayer(d.launcher);
                explosionShield = d.launcher;
                Player ownerP = Bukkit.getPlayer(d.launcher);
                Vector ownerVel = ownerP != null ? ownerP.getVelocity() : null;
                Restore.capture = true;
                try { w.createExplosion(e.getLocation(), power, false, true, e); } finally { explosionShield = null; Restore.capture = false; }
                if (ownerP != null) ownerP.setVelocity(ownerVel); // owner is immune to explosions (isImmuneToExplosion): no knockback either
                U.hurt(le, DamageType.FLY_INTO_WALL, null, speed * 10.0);
                it.remove();
            } else if (broken > 0) {
                double brake = d.vel.getY() < -0.5 ? 0.7 : 0.85;
                d.vel = d.vel.clone().multiply(brake); e.setVelocity(d.vel);
            } else {
                d.vel = new Vector(d.vel.getX() * 0.98, d.vel.getY() * 0.98 - 0.08, d.vel.getZ() * 0.98); e.setVelocity(d.vel);
            }
        }
    }

    // ---- dash
    void tickDash(Player p, PS s) {
        if (!s.dashing) return;
        s.dashTicks++;
        World w = p.getWorld();
        if (s.dashTicks <= 5) {
            Vector look = p.getEyeLocation().getDirection();
            double force = 4.0;
            if (s.flight == PS.FS.CRUISE) s.throttle = (float) Math.min(1.0, s.throttle + force * 0.1);
            else { if (s.flight == PS.FS.NONE) force /= 2; p.setVelocity(look.clone().multiply(force)); }
            BoundingBox box = p.getBoundingBox().expandDirectional(look.clone().multiply(1.5)).expand(0.2);
            for (Entity e : w.getNearbyEntities(box)) {
                if (!(e instanceof LivingEntity t) || e == p || t == s.grabbed) continue;
                if (U.hurtOk(t, DamageType.PLAYER_ATTACK, p, BASE_DAMAGE * 0.5))
                    t.setVelocity(t.getVelocity().add(new Vector(look.getX() * 1.8, 0.5, look.getZ() * 1.8)));
            }
            double chance = cfg("dashBlockDropChance", 40) / 100.0;
            for (int x = (int) Math.floor(box.getMinX()); x <= (int) Math.floor(box.getMaxX()); x++)
                for (int y = (int) Math.floor(box.getMinY()); y <= (int) Math.floor(box.getMaxY()); y++)
                    for (int z = (int) Math.floor(box.getMinZ()); z <= (int) Math.floor(box.getMaxZ()); z++) {
                        Block b = w.getBlockAt(x, y, z);
                        if (U.air(b) || U.hard(b) < 0) continue;
                        U.breakBlock(b, U.R.nextDouble() < chance);
                    }
        }
        if (s.dashTicks >= 10) { s.dashing = false; s.dashTicks = 0; }
    }

    // ---- block
    void tickBlock(Player p, PS s) {
        if (s.blockCooldown > 0) s.blockCooldown--;
        if (!s.blocking) return;
        if (s.blockCooldown > 0 || s.internalBlockTicks <= 0) { s.blocking = false; s.blockCooldown = 60; }
        else s.internalBlockTicks--;
        if (s.blocking && s.flight != PS.FS.NONE) {
            s.throttle -= 0.15f;
            if (s.throttle <= 0) { s.throttle = 0; m.flight.switchToHover(p, s); }
        }
    }

    // ---- super speed
    void tickSuperSpeed(Player p, PS s) {
        boolean on = s.superSpeed;
        mod(p, Attribute.MOVEMENT_SPEED, K_SPD, 1.05, on);
        AttributeInstance st = p.getAttribute(Attribute.STEP_HEIGHT);
        if (st != null) st.setBaseValue(on ? 1.5 : 0.6);
        if (!on) return;
        p.setFallDistance(0);
        Vector v = p.getVelocity();
        if (v.getX() * v.getX() + v.getZ() * v.getZ() > 0.01 && !((Entity) p).isOnGround() && v.getY() <= 0 && !p.isFlying()) {
            Location l = p.getLocation();
            boolean near = false;
            for (int dy = 1; dy <= 3; dy++) {
                Block b = l.getBlock().getRelative(0, -dy, 0);
                if (!U.air(b) && !U.fluid(b)) { near = true; break; }
            }
            if (near && v.getY() > -0.8) p.setVelocity(v.add(new Vector(0, -0.2, 0)));
        }
        if (p.isSprinting()) {
            Vector lk = p.getEyeLocation().getDirection();
            Vector fwd = new Vector(lk.getX(), 0, lk.getZ()).normalize();
            BoundingBox box = p.getBoundingBox().expandDirectional(fwd.clone().multiply(1.5)).expand(0.5);
            for (Entity e : p.getWorld().getNearbyEntities(box)) {
                if (!(e instanceof LivingEntity t) || e == p || t.isDead() || t == s.grabbed) continue;
                if (U.hurtOk(t, DamageType.PLAYER_ATTACK, p, 5)) {
                    t.setVelocity(t.getVelocity().add(new Vector(fwd.getX() * 1.5, 0.5, fwd.getZ() * 1.5)));
                    U.sound(p.getWorld(), p.getLocation(), "minecraft:entity.player.attack.knockback", 1.0f, 1.2f);
                }
            }
        }
    }

    // ---- chop
    void tickChop(Player p, PS s) {
        if (s.chopTicks <= 0) { return; }
        syncYaw(p);
        if (s.flight != PS.FS.NONE) {
            s.throttle -= 0.4f;
            if (s.throttle <= 0) { s.throttle = 0; m.flight.switchToHover(p, s); }
        }
        if (s.chopTicks <= 15 && s.chopTicks >= 10) chopSweep(p, s);
        if (s.chopTicks == 15) U.sound(p.getWorld(), p.getLocation(), "minecraft:entity.player.attack.sweep", 1.5f, 0.5f);
        s.chopTicks--;
        if (s.chopTicks <= 0) s.chopHit.clear();
    }

    void chopSweep(Player p, PS s) {
        double dmg = BASE_DAMAGE * 1.75, kb = 0.65, R = 3.75;
        Vector ac = p.getLocation().toVector().add(new Vector(0, p.getHeight() * 0.75, 0));
        Vector look = p.getEyeLocation().getDirection().normalize();
        boolean hitSomeone = false;
        for (Entity e : p.getWorld().getNearbyEntities(p.getBoundingBox().expand(R))) {
            if (!(e instanceof LivingEntity t) || e == p || s.chopHit.contains(t.getUniqueId())) continue;
            Vector tc = t.getLocation().toVector().add(new Vector(0, t.getHeight() / 2.0, 0));
            Vector to = tc.clone().subtract(ac);
            if (to.length() > R) continue;
            double hd = Math.sqrt(to.getX() * to.getX() + to.getZ() * to.getZ());
            double ey = ac.getY() + look.getY() * hd;
            BoundingBox bb = t.getBoundingBox();
            if (bb.getMinY() > ey + 1.5 || bb.getMaxY() < ey - 1.5) continue;
            if (s.chopType == 0 && look.dot(to.clone().normalize()) < -0.15) continue;
            s.chopHit.add(t.getUniqueId());
            if (s.grabbed == t) releaseGrab(p, s);
            U.hurt(t, DamageType.PLAYER_ATTACK, p, dmg);
            Vector push = new Vector(to.getX(), 0, to.getZ()).normalize().multiply(kb).add(new Vector(0, 0.2, 0));
            t.setVelocity(push);
            Bleed b = new Bleed(); b.perTick = dmg / (80 / 20.0); b.ticksLeft = 80; b.attacker = p.getUniqueId();
            bleeding.put(t.getUniqueId(), b);
            hitSomeone = true;
        }
        if (hitSomeone) U.sound(p.getWorld(), p.getLocation(), "minecraft:entity.player.attack.crit", 1.2f, 0.8f);
    }

    void tickBleeding() {
        if (bleeding.isEmpty()) return;
        for (Iterator<Map.Entry<UUID, Bleed>> it = bleeding.entrySet().iterator(); it.hasNext();) {
            var en = it.next(); Bleed d = en.getValue();
            Entity e = Bukkit.getEntity(en.getKey());
            if (!(e instanceof LivingEntity t) || t.isDead()) { it.remove(); continue; }
            d.ticksLeft--;
            if (d.ticksLeft % 20 == 0) {
                U.hurt(t, DamageType.MAGIC, null, d.perTick);
                U.sound(t.getWorld(), t.getLocation(), "minecraft:entity.slime.squish", SoundCategory.PLAYERS, 0.7f, 0.5f);
                U.sound(t.getWorld(), t.getLocation(), "minecraft:entity.player.hurt_sweet_berry_bush", SoundCategory.PLAYERS, 0.8f, 0.6f);
                bloodBurst(t.getWorld(), t.getLocation().add(0, t.getHeight() * 0.6, 0));
            }
            if (d.ticksLeft <= 0) it.remove();
        }
    }
    static void bloodBurst(World w, Location l) {
        try { w.spawnParticle(Particle.BLOCK, l, 15, 0.2, 0.2, 0.2, 0.05, Material.REDSTONE_BLOCK.createBlockData()); } catch (Throwable ignored) {}
    }

    // ---- thunderclap
    void tickThunderclap(Player p, PS s) {
        if (s.thunderclapTicks <= 0) return;
        if (s.thunderclapTicks == 11) {
            Clap c = new Clap(); c.w = p.getWorld(); c.owner = p.getUniqueId(); c.age = 0;
            c.origin = p.getLocation().toVector().add(new Vector(0, 0.5, 0));
            float yaw = p.getLocation().getYaw() * (float) (Math.PI / 180.0);
            c.dir = new Vector(-Math.sin(yaw), 0, Math.cos(yaw));
            claps.add(c);
            U.sound(p.getWorld(), p.getLocation(), "minecraft:entity.generic.explode", SoundCategory.PLAYERS, 2.0f, 0.5f);
            U.sound(p.getWorld(), p.getLocation(), "minecraft:entity.lightning_bolt.thunder", SoundCategory.PLAYERS, 2.0f, 1.5f);
        }
        s.thunderclapTicks--;
    }

    void tickClaps() {
        for (Iterator<Clap> it = claps.iterator(); it.hasNext();) {
            Clap c = it.next();
            c.age++;
            Player owner = Bukkit.getPlayer(c.owner);
            double minD = (c.age - 1) * 3.0, maxD = c.age * 3.0, radius = 3 + 7 * (c.age / 10.0);
            Vector mid = c.origin.clone().add(c.dir.clone().multiply((minD + maxD) / 2));
            World w = c.w;
            for (Entity e : w.getNearbyEntities(mid.toLocation(w), maxD + radius, radius + 2, maxD + radius)) {
                if (!(e instanceof LivingEntity t) || e.getUniqueId().equals(c.owner)) continue;
                Vector rel = t.getLocation().toVector().subtract(c.origin);
                double axial = rel.dot(c.dir);
                double fromAxis2 = rel.lengthSquared() - axial * axial;
                if (axial < minD || axial > maxD || fromAxis2 > radius * radius) continue;
                U.hurt(t, DamageType.PLAYER_ATTACK, owner, BASE_DAMAGE);
                t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 2));
                t.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 60, 1));
                Vector push = rel.clone().setY(0); if (push.lengthSquared() > 1e-6) push.normalize();
                t.setVelocity(new Vector(push.getX() * 2.5, 1.2, push.getZ() * 2.5));
            }
            // blocks in the slice
            int r = (int) Math.ceil(radius);
            Vector sc = c.origin.clone().add(c.dir.clone().multiply((minD + maxD) / 2));
            int cx = sc.getBlockX(), cy = sc.getBlockY(), cz = sc.getBlockZ(); int span = (int) Math.ceil(maxD - minD) + r;
            for (int x = cx - span; x <= cx + span; x++) for (int y = cy - r; y <= cy + r; y++) for (int z = cz - span; z <= cz + span; z++) {
                Vector rel = new Vector(x + 0.5, y + 0.5, z + 0.5).subtract(c.origin);
                double axial = rel.dot(c.dir); double fa2 = rel.lengthSquared() - axial * axial;
                if (axial < minD || axial > maxD || fa2 > radius * radius) continue;
                Block b = w.getBlockAt(x, y, z);
                if (U.air(b) || U.fluid(b) || U.hard(b) < 0) continue;
                Block up = b.getRelative(0, 1, 0);
                boolean exposed = U.air(up) || up.isReplaceable();
                if (exposed && U.R.nextDouble() < 0.25) {
                    org.bukkit.block.data.BlockData bd = b.getBlockData();
                    U.setAir(b);
                    FallingBlock fb = w.spawnFallingBlock(b.getLocation().add(0.5, 0, 0.5), bd);
                    Restore.debris(fb);
                    Vector out = new Vector(x + 0.5 - c.origin.getX(), 0, z + 0.5 - c.origin.getZ());
                    if (out.lengthSquared() > 1e-6) out.normalize();
                    fb.setVelocity(new Vector(out.getX() * 0.8, 0.7 + U.R.nextDouble() * 0.5, out.getZ() * 0.8));
                } else {
                    U.breakBlock(b, false);
                }
                w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, b.getLocation().add(0.5, 0.5, 0.5), 3, 0.5, 0.5, 0.5, 0.05);
            }
            if (c.age % 3 == 0) U.sound(w, sc.toLocation(w), "minecraft:entity.generic.explode", SoundCategory.PLAYERS, 2.0f, 0.6f);
            if (c.age >= 10) it.remove();
        }
    }

    // ---- barrage
    void tickBarrage(Player p, PS s) {
        if (s.barrageCooldown > 0) s.barrageCooldown--;
        if (s.barraging && s.barrageTicks >= 80) { s.barraging = false; s.barrageCooldown = 80; }
        if (s.barraging) {
            if (s.chopTicks <= 0 && s.punchTicks <= 0 && s.thunderclapTicks <= 0 && !s.blocking && !s.dashing) {
                s.barrageTicks++; barrageProcess(p, s, s.barrageTicks);
            } else s.barrageTicks = -9;
        } else if (s.barrageTicks > 0) {
            if (s.barrageTicks >= 10 && (s.barrageTicks - 5) % 3 == 2) s.barrageTicks = -9;
            else { s.barrageTicks++; barrageProcess(p, s, s.barrageTicks); }
        }
        if (s.barrageTicks < 0) s.barrageTicks++;
    }

    void barrageProcess(Player p, PS s, int ticks) {
        syncYaw(p);
        if (s.flight != PS.FS.NONE && s.throttle > 0) s.throttle = Math.max(0f, s.throttle - 0.2f);
        if (ticks < 5) return;
        int pt = ticks - 5;
        if (pt % 3 != 2) return;
        World w = p.getWorld();
        Vector reach = p.getEyeLocation().toVector().add(p.getEyeLocation().getDirection().multiply(2.5));
        BoundingBox box = new BoundingBox(reach.getX() - 1.5, reach.getY() - 1.5, reach.getZ() - 1.5, reach.getX() + 1.5, reach.getY() + 1.5, reach.getZ() + 1.5);
        for (Entity e : w.getNearbyEntities(box)) {
            if (!(e instanceof LivingEntity t) || e == p || t.isDead() || t == s.grabbed) continue;
            if (!U.hurtOk(t, DamageType.PLAYER_ATTACK, p, BASE_DAMAGE)) continue;
            t.setNoDamageTicks(0);
            U.swing(p, (s.barrageTicks & 1) == 0);
            w.spawnParticle(Particle.CRIT, t.getBoundingBox().getCenter().toLocation(w), 8, 0.2, 0.2, 0.2, 0.3);
            Vector push = t.getLocation().toVector().subtract(p.getLocation().toVector());
            if (push.lengthSquared() > 1e-8) push.normalize();
            t.setVelocity(t.getVelocity().add(new Vector(push.getX() * 0.2, push.getY() * 0.1, push.getZ() * 0.2)));
        }
        U.sound(w, p.getLocation(), "minecraft:entity.player.attack.sweep", 1.0f, 1.5f + U.R.nextFloat() * 0.2f);
        U.sound(w, p.getLocation(), "minecraft:entity.generic.explode", 0.2f, 2.0f);
    }

    // ---- charge punch
    static float progress(int ticks) { return Math.max(0f, Math.min(1f, (ticks - 10) / 64f)); }

    void tickChargePunch(Player p, PS s) {
        if (s.chargeCooldown > 0) s.chargeCooldown--;
        int ticks = s.chargeTicks; boolean holding = s.chargingPunch;
        if (ticks == 0 && !holding) return;
        syncYaw(p);
        if (holding && ticks >= 0) {
            ticks = Math.min(ticks + 1, 74); s.chargeTicks = ticks;
            float pr = progress(ticks); s.chargePower = pr;
            if (s.flight != PS.FS.NONE && s.throttle > 0) s.throttle = Math.max(0f, s.throttle - 0.25f);
            if (ticks >= 10) tickPull(p, pr, true);
            // original has no movement block in server code (client mixins); freeze the player while charging
            mod(p, Attribute.MOVEMENT_SPEED, K_CHG, -0.1, true);
        } else if (ticks > 0) {
            if (ticks < 10) s.chargeTicks = ticks + 1;
            else {
                s.chargePower = progress(ticks); s.chargeTicks = -16; s.chargeCooldown = 160;
                U.sound(p.getWorld(), p.getLocation(), "minecraft:entity.player.attack.sweep", 1.5f, 0.5f);
            }
        } else {
            float power = s.chargePower;
            if (ticks < -15) tickPull(p, power, false);
            if (ticks == -15) {
                executeSuperPunch(p, s, power); pulls.remove(p.getUniqueId());
                World w = p.getWorld(); Location l = p.getLocation();
                U.vfx(m, p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(3.5)), "impact_burst", 2.0f, 12.0f, 8, false);
                U.vfx(m, p.getEyeLocation().add(p.getEyeLocation().getDirection().multiply(3.5)), "shock_ring", 2.0f, 16.0f, 10, false);
                Fx.burst(s, Fx.PUNCH, 12); Fx.shake(s, 10); // PunchIntensity / ChargeShake
                U.sound(w, l, CUSTOM_NS + "punch_impact", 3.0f, 0.7f);
                U.sound(w, l, "minecraft:entity.generic.explode", 2.5f, 0.6f);
                U.sound(w, l, "minecraft:entity.lightning_bolt.thunder", 1.5f, 1.6f);
            }
            s.chargeTicks = ticks + 1;
            if (s.chargeTicks == 0) mod(p, Attribute.MOVEMENT_SPEED, K_CHG, 0, false);
        }
    }

    static final double GOLDEN = Math.PI * (3.0 - Math.sqrt(5.0));

    Location anchorFeet(Player p, Vector fwd) {
        Location l = p.getLocation();
        double head = l.getY() + p.getHeight();
        Vector anchor = new Vector(l.getX(), head + 0.25, l.getZ()).add(fwd.clone().multiply(2.25));
        Location eye = p.getEyeLocation();
        Vector probe = anchor.clone().add(new Vector(0, 0.9, 0));
        Vector d = probe.clone().subtract(eye.toVector()); double len = d.length();
        if (len > 0.01) {
            RayTraceResult r = p.getWorld().rayTraceBlocks(eye, d.clone().normalize(), len, FluidCollisionMode.NEVER, true);
            if (r != null) {
                Vector hp = r.getHitPosition().clone().subtract(d.clone().normalize().multiply(0.6)).subtract(new Vector(0, 0.9, 0));
                anchor = hp;
            }
        }
        return anchor.toLocation(p.getWorld());
    }

    boolean validPull(Player p, LivingEntity e) {
        if (e == p || e.isDead() || e instanceof ArmorStand) return false;
        if (e instanceof Player pl && (pl.getGameMode() == GameMode.CREATIVE || pl.getGameMode() == GameMode.SPECTATOR)) return false;
        return !e.getScoreboardTags().contains("ViltrumiteGrabbed");
    }

    void tickPull(Player p, float progress, boolean scan) {
        List<LivingEntity> targets = pulls.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>());
        PS s = m.st(p);
        if (scan && s.tick % 4 == 0) {
            double radius = 8 + (16 - 8) * progress;
            targets.removeIf(e -> e.isDead() || !e.isValid());
            for (Entity e : p.getWorld().getNearbyEntities(p.getLocation(), radius, radius, radius)) {
                if (!(e instanceof LivingEntity le) || !validPull(p, le) || targets.contains(le)) continue;
                boolean other = false;
                for (var en : pulls.entrySet()) if (!en.getKey().equals(p.getUniqueId()) && en.getValue().contains(le)) other = true;
                if (!other) targets.add(le);
            }
        }
        Vector fwd = U.horizForward(p);
        Vector right = new Vector(-fwd.getZ(), 0, fwd.getX()); // right-hand vector of forward
        Location anchor = anchorFeet(p, fwd);
        int idx = 0;
        for (LivingEntity t : targets) {
            if (t.isDead()) continue;
            double spacing = Math.max(1.0, t.getWidth() + 0.35);
            double r = spacing * Math.sqrt(idx) * 0.62, ang = idx * GOLDEN, hs = (idx % 3) * 0.4;
            Vector off = new Vector(Math.cos(ang) * r, hs, Math.sin(ang) * r);
            Vector feet = anchor.toVector().add(right.clone().multiply(off.getX())).add(new Vector(0, off.getY(), 0)).add(fwd.clone().multiply(off.getZ()));
            Vector diff = feet.clone().subtract(t.getLocation().toVector());
            double dist = diff.length();
            if (dist > 1.5) {
                double speed = 0.6 + (1.4 - 0.6) * progress;
                t.setVelocity(diff.clone().multiply(Math.min(speed, dist * 0.5) / dist));
            } else {
                Vector tr = new Vector(U.R.nextDouble() - 0.5, U.R.nextDouble() - 0.5, U.R.nextDouble() - 0.5).multiply(2 * 0.12);
                t.setVelocity(diff.clone().add(tr).multiply(0.4));
            }
            t.setFallDistance(0);
            if (t instanceof Player tp && Access.ok(tp)) m.flight.stopFlight(tp, m.st(tp));
            idx++;
        }
    }

    void executeSuperPunch(Player p, PS s, float power) {
        World w = p.getWorld();
        Vector fwd = U.horizForward(p);
        Vector strike = anchorFeet(p, fwd).toVector().add(new Vector(0, 0.9, 0));
        Vector dir = new Vector(0, 1, 0);
        Vector apex = strike.clone().subtract(new Vector(0, 2, 0));
        double finalDamage = BASE_DAMAGE * (3 + power * 5), launch = 6 + power * 8, scale = 1.2 + power * 1.3;
        double rOut = 9 * scale, rIn = 1 * scale, minCos = Math.cos(Math.toRadians(45));
        Set<LivingEntity> victims = new LinkedHashSet<>();
        List<LivingEntity> pulled = pulls.get(p.getUniqueId()); if (pulled != null) victims.addAll(pulled);
        for (Entity e : w.getNearbyEntities(apex.toLocation(w), rOut, rOut, rOut)) {
            if (!(e instanceof LivingEntity le) || e == p || le.isDead()) continue;
            Vector rel = U.center(le).subtract(apex);
            double d = rel.length(); if (d < 0.001) continue;
            double h = rel.dot(dir), da2 = rel.lengthSquared() - h * h;
            boolean main = d >= rIn && d <= rOut && h / d >= minCos;
            boolean guar = h > 0 && h <= 4.5 * scale && da2 <= 3.0 * scale * scale;
            if (main || guar) victims.add(le);
        }
        for (LivingEntity t : victims) {
            if (t.isDead()) continue;
            U.hurt(t, DamageType.PLAYER_ATTACK, p, finalDamage);
            PS ts = t instanceof Player tp && Access.ok(tp) ? m.st(tp) : null;
            boolean blocking = ts != null && ts.blocking, ok = false;
            if (blocking) {
                Vector tl = t.getLocation().getDirection().normalize();
                Vector toA = p.getLocation().toVector().subtract(t.getLocation().toVector()).normalize();
                ok = tl.dot(toA) > 0;
            }
            if (ok) { t.setVelocity(new Vector(fwd.getX() * 0.3, 1.5, fwd.getZ() * 0.3)); ts.blocking = false; }
            else {
                if (blocking) ts.blocking = false;
                Vector v = new Vector(fwd.getX() * 0.3, launch, fwd.getZ() * 0.3);
                t.setVelocity(v);
                if (ts != null) m.flight.stopFlight((Player) t, ts);
                register(t, v, 40, p);
            }
        }
        int sr = (int) Math.ceil(rOut);
        double chance = cfg("punchBlockDropChance", 40) / 100.0;
        int broken = 0;
        int ax = (int) Math.floor(apex.getX()), ay = (int) Math.floor(apex.getY()), az = (int) Math.floor(apex.getZ());
        outer:
        for (int x = ax - sr; x <= ax + sr; x++) for (int y = ay - sr; y <= ay + sr; y++) for (int z = az - sr; z <= az + sr; z++) {
            if (broken >= 6000) break outer;
            Vector rel = new Vector(x + 0.5, y + 0.5, z + 0.5).subtract(apex);
            double d2 = rel.lengthSquared(); if (d2 < 0.01 || d2 > rOut * rOut) continue;
            double d = Math.sqrt(d2), h = rel.dot(dir), da2 = d2 - h * h;
            boolean main = d >= rIn && h / d >= minCos;
            boolean tunnel = h > 0 && d < 6 * scale && da2 <= 3.0 * scale * scale;
            if (!(main || tunnel)) continue;
            Block b = w.getBlockAt(x, y, z);
            if (U.air(b) || U.hard(b) < 0) continue;
            if ((broken & 3) == 0) U.blockParticle(w, b, 6, 0.25, 0.05);
            U.breakDrop(b, chance); broken++;
        }
        if (broken > 0) U.sound(w, apex.toLocation(w), "minecraft:block.stone.break", SoundCategory.BLOCKS, 3.0f, 0.4f);
    }

    // ---- grab
    void tickGrab(Player p, PS s) {
        World w = p.getWorld();
        if (s.tryingToGrab && s.grabbed == null) {
            Location eye = p.getEyeLocation();
            Location gc = eye.clone().add(eye.getDirection().multiply(1.5));
            for (Entity e : w.getNearbyEntities(gc, 1.5, 1.5, 1.5)) {
                if (!(e instanceof LivingEntity t) || e == p || t.isDead()) continue;
                if (grabbedBy.containsKey(t.getUniqueId())) continue;
                if (t instanceof Player tp && Access.ok(tp)) {
                    PS ts = m.st(tp);
                    if (ts.grabbed != null) continue;
                    if (ts.tryingToGrab) ts.tryingToGrab = false;
                }
                s.grabbed = t; s.tryingToGrab = false; s.heat = 0;
                grabbedBy.put(t.getUniqueId(), p.getUniqueId());
                U.sound(w, p.getLocation(), "minecraft:entity.iron_golem.attack", 1.0f, 0.5f);
                if (!(t instanceof Player)) t.setAI(false);
                t.addScoreboardTag("ViltrumiteGrabbed");
                if (t instanceof Player tp && Access.ok(tp)) m.flight.stopFlight(tp, m.st(tp));
                break;
            }
        }
        LivingEntity g = s.grabbed;
        if (g == null) return;
        if (g.isDead() || !g.isValid()) { releaseGrab(p, s); return; }
        Location eye = p.getEyeLocation();
        Location pos = eye.clone().add(eye.getDirection().multiply(1.5));
        pos.setY(pos.getY() - g.getHeight() * 0.85);
        pos.setYaw(p.getLocation().getYaw() + 180f); pos.setPitch(0f);
        if (g.isInsideVehicle()) g.leaveVehicle();
        g.teleport(pos);
        g.setVelocity(p.getVelocity()); g.setFallDistance(0);
        g.setRotation(pos.getYaw(), 0f);
        if (slamCheck(p, s, g)) return;
        // blocks in the held body break (with drops) unless standing on the ground looking forward
        double footY = p.getLocation().getY();
        boolean skipLow = ((Entity) p).isOnGround() && eye.getDirection().getY() > -0.4;
        BoundingBox bb = g.getBoundingBox().expand(0.1);
        int count = 0;
        for (int x = (int) Math.floor(bb.getMinX()); x <= (int) Math.floor(bb.getMaxX()); x++)
            for (int y = (int) Math.floor(bb.getMinY()); y <= (int) Math.floor(bb.getMaxY()); y++)
                for (int z = (int) Math.floor(bb.getMinZ()); z <= (int) Math.floor(bb.getMaxZ()); z++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (U.air(b)) continue;
                    float h = U.hard(b);
                    if (!(h > 0 && h <= 50)) continue;
                    if (skipLow && y <= footY + 0.2) continue;
                    Restore.record(b); b.breakNaturally(); count++;
                }
        if (count > 0) U.hurt(g, DamageType.FLY_INTO_WALL, null, count);
    }

    /** NEW (not in the original mod): flick the view from straight up to straight down while holding someone -> slam them into the floor. */
    boolean slamCheck(Player p, PS s, LivingEntity g) {
        if (!m.getConfig().getBoolean("grabSlam", true)) return false;
        if (s.slamCd > 0) s.slamCd--;
        float pitch = p.getLocation().getPitch();
        double upDeg = cfg("slamUpPitch", -50.0), downDeg = cfg("slamDownPitch", 50.0);
        int window = (int) cfg("slamWindowTicks", 10);
        if (pitch <= upDeg) { s.slamArmed = 0; return false; }
        if (s.slamArmed < 0) return false;
        if (++s.slamArmed > window) { s.slamArmed = -1; return false; }
        if (pitch < downDeg || s.slamCd > 0) return false;
        s.slamArmed = -1; s.slamCd = 20;
        World w = p.getWorld();
        RayTraceResult r = w.rayTraceBlocks(g.getLocation().add(0, 0.5, 0), new Vector(0, -1, 0), 128.0, FluidCollisionMode.NEVER, true);
        Location at = r != null && r.getHitPosition() != null ? r.getHitPosition().toLocation(w) : g.getLocation();
        releaseGrab(p, s);
        g.teleport(at.clone().add(0, 0.05, 0));
        g.setVelocity(new Vector(0, 0, 0)); g.setFallDistance(0);
        U.hurt(g, DamageType.PLAYER_ATTACK, p, cfg("slamDamage", 15.0));
        U.sound(w, at, CUSTOM_NS + "punch_impact", 3.0f, 0.6f);
        U.sound(w, at, "minecraft:entity.generic.explode", SoundCategory.PLAYERS, 1.0f, 1.2f);
        w.spawnParticle(Particle.EXPLOSION, at, 2, 0.4, 0.1, 0.4, 0);
        w.spawnParticle(Particle.CLOUD, at, 30, 1.0, 0.1, 1.0, 0.15);
        U.vfx(m, at.clone().add(0, 0.1, 0), "shock_ring", 1.0f, 8.0f, 10, true);
        Fx.burst(s, Fx.PUNCH, 8); Fx.shake(s, 8);
        if (g instanceof Player gp && Access.ok(gp)) { PS gs = m.st(gp); Fx.shake(gs, 12); m.flight.stopFlight(gp, gs); }
        // crater: the floor under the slam breaks (restored later like everything else)
        int R = 2; Block c = at.clone().add(0, -0.2, 0).getBlock();
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            if (x * x + z * z > R * R + 1) continue;
            Block b = c.getRelative(x, 0, z);
            if (U.air(b)) continue;
            float h = U.hard(b); if (!(h >= 0 && h <= 50)) continue;
            U.breakDrop(b, cfg("punchBlockDropChance", 40) / 100.0);
        }
        return true;
    }

    public void releaseGrab(Player p, PS s) {
        LivingEntity g = s.grabbed;
        if (g != null) {
            g.setVelocity(p.getVelocity());
            g.setRotation(g.getLocation().getYaw(), g.getLocation().getPitch());
            g.removeScoreboardTag("ViltrumiteGrabbed");
            if (!(g instanceof Player)) g.setAI(true);
            grabbedBy.remove(g.getUniqueId());
        }
        s.grabbed = null; s.tryingToGrab = false;
    }

    // ---- lock (server-side look tracking; original is client-only)
    void tickLock(Player p, PS s) {
        LivingEntity t = s.lockTarget;
        if (t == null) return;
        if (t.isDead() || !t.isValid() || t.getWorld() != p.getWorld() || p.getLocation().distance(t.getLocation()) > lockRange() * 1.5 || t == s.grabbed) { s.lockTarget = null; return; }
        if (!los(p, t)) { if (++s.lockedSightLost >= 20) { s.lockTarget = null; return; } } else s.lockedSightLost = 0;
        Vector tp = aimPoint(t);
        Vector eye = p.getEyeLocation().toVector();
        double dx = tp.getX() - eye.getX(), dy = tp.getY() - eye.getY(), dz = tp.getZ() - eye.getZ();
        double xz = Math.sqrt(dx * dx + dz * dz);
        float ty = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f, tpitch = (float) (-Math.toDegrees(Math.atan2(dy, xz)));
        float cy = p.getLocation().getYaw(), cp = p.getLocation().getPitch();
        float yd = ty - cy; while (yd > 180) yd -= 360; while (yd < -180) yd += 360;
        float f = (float) Math.max(0.05, Math.min(1.0, cfg("lockSnap", 0.85)));
        if (Math.abs(yd) < 0.3f && Math.abs(tpitch - cp) < 0.3f) f = 1.0f;
        p.setRotation(cy + yd * f, cp + (tpitch - cp) * f);
    }

    // ------------------------------------------------------------------ passives / events
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !Access.ok(p)) return;
        PS s = m.st(p); if (!s.viltrumite) return;
        EntityDamageEvent.DamageCause c = e.getCause();
        if (explosionShield != null && explosionShield.equals(p.getUniqueId())
                && (c == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION || c == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION)) { e.setCancelled(true); return; }
        if (c == EntityDamageEvent.DamageCause.VOID || c == EntityDamageEvent.DamageCause.KILL) return;
        double amount = e.getDamage();
        // passive damage reduction / ignoring small hits is OFF unless passiveDefense is enabled in config.yml (no invulnerability by default)
        boolean passive = m.getConfig().getBoolean("passiveDefense", false);
        double reduced = passive ? amount * (1.0 - cfg("damageReductionPercent", 97) * 0.01) : amount;
        if (passive && reduced < cfg("damageIgnoreThreshold", 0.5)) { e.setCancelled(true); return; }
        if (s.blocking && amount > 0) {
            Location sp = e.getDamageSource().getSourceLocation();
            if (sp != null) {
                Vector look = p.getLocation().getDirection().normalize();
                Vector to = sp.toVector().subtract(p.getLocation().toVector());
                if (to.lengthSquared() > 1e-8 && look.dot(to.normalize()) > 0) {
                    reduced *= 0.3;
                    U.ring(m, p.getLocation().add(0, 1.0, 0).add(to.clone().normalize().multiply(0.8)));
                    U.sound(p.getWorld(), p.getLocation(), CUSTOM_NS + "block", 1.5f, 1.4f);
                    U.sound(p.getWorld(), p.getLocation(), CUSTOM_NS + "block", 1.5f, 1.3f);
                }
            }
        }
        e.setDamage(reduced);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDamageBreak(EntityDamageByEntityEvent e) {
        Entity att = e.getDamager();
        if (att instanceof Player ap && Access.ok(ap)) {
            PS as = m.st(ap);
            if (as.viltrumite && as.grabbed != null && as.grabbed.equals(e.getEntity())) releaseGrab(ap, as);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEffect(EntityPotionEffectEvent e) {
        if (!(e.getEntity() instanceof Player p) || !Access.ok(p) || !m.st(p).viltrumite) return;
        if (!m.getConfig().getBoolean("passiveDefense", false)) return;
        PotionEffect n = e.getNewEffect();
        if (n != null && HARMFUL.contains(n.getType())) e.setCancelled(true);
    }

    @EventHandler public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (Access.ok(p)) { PS s = m.st(p); reset(p, s); m.flight.stopFlight(p, s); }
        PS ds = m.states.get(p.getUniqueId());
        if (ds != null) releaseGrab(p, ds);
        releaseHeldBy(p);
    }
    /** EntityCollision/GrabbedEntityPhysics: a held entity is never pushed and addVelocity is ignored. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHeldKnockback(io.papermc.paper.event.entity.EntityPushedByEntityAttackEvent e) {
        if (grabbedBy.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHeldVelocity(org.bukkit.event.player.PlayerVelocityEvent e) {
        if (grabbedBy.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }
    /** LivingEntityGrabFailsafeMixin: tagged but not held -> remove the tag and re-enable AI. */
    @EventHandler public void onEntitiesLoad(org.bukkit.event.world.EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if (en instanceof LivingEntity le && le.getScoreboardTags().contains("ViltrumiteGrabbed") && !grabbedBy.containsKey(le.getUniqueId())) {
                le.removeScoreboardTag("ViltrumiteGrabbed"); if (!(le instanceof Player)) le.setAI(true);
            }
        }
    }
    public boolean held(Entity e) { return grabbedBy.containsKey(e.getUniqueId()); }
    /** a held player cannot teleport away (pearls, commands, other plugins); only the holder's own pull (cause PLUGIN) moves them */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHeldTeleport(org.bukkit.event.player.PlayerTeleportEvent e) {
        if (held(e.getPlayer()) && e.getCause() != org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHeldMount(org.spigotmc.event.entity.EntityMountEvent e) { if (held(e.getEntity())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHeldPortal(org.bukkit.event.entity.EntityPortalEvent e) { if (held(e.getEntity())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onHeldPlayerPortal(org.bukkit.event.player.PlayerPortalEvent e) { if (held(e.getPlayer())) e.setCancelled(true); }
    void releaseHeldBy(Player p) {
        grabbedBy.values().removeIf(v -> v.equals(p.getUniqueId()));
    }
}
