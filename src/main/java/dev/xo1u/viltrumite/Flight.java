package dev.xo1u.viltrumite;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.util.BlockVector;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

/** Flight: port of viltrumiteflight PlayerEntityMixin + FlightToggle/Accelerate/SpeedLock packets + CoreFlightHook drill. */
public final class Flight implements Listener {
    private final Main m;
    public Flight(Main m) { this.m = m; }

    double maxSpeed() { return m.getConfig().getDouble("maxFlightSpeed", 9); }
    float thr() { return (float) m.getConfig().getDouble("throttleSpeed", 0.017); }
    static boolean survival(Player p) { return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE; }

    // ---------------------------------------------------------------- state changes
    public void switchToHover(Player p, PS s) {
        s.flight = PS.FS.HOVER; s.speedLocked = false; s.throttle = 0; s.accelerating = false; s.boostIndex = -1;
    }
    public void stopFlight(Player p, PS s) {
        s.flight = PS.FS.NONE; s.speedLocked = false; s.throttle = 0; s.accelerating = false; s.boostIndex = -1;
        if (survival(p) && p.isFlying()) p.setFlying(false);
    }
    void setState(PS s, PS.FS n) {
        if ((s.flight == PS.FS.NONE) != (n == PS.FS.NONE)) { s.throttle = 0; s.accelerating = false; s.speedLocked = false; }
        s.flight = n;
    }

    /** FlightToggle: NONE -> HOVER (takeoff burst when sneaking or via /ability takeoff), otherwise back to NONE. */
    public void takeoff(Player p, PS s) {
        if (m.abilities.held(p)) { Abilities.msg(p, "You are being held"); return; }
        if (s.flight != PS.FS.NONE) { stopFlight(p, s); return; }
        enter(p, s, true);
    }
    void enter(Player p, PS s, boolean burst) {
        setState(s, PS.FS.HOVER);
        if (burst) {
            s.takeoffTicks = 5; Fx.shake(s, 8); // TakeoffShake
            World w = p.getWorld(); Location l = p.getLocation();
            U.vfx(m, l.clone().add(0, 0.1, 0), "shock_ring", 1.0f, 9.0f, 10, true);
            w.spawnParticle(Particle.POOF, l, 40, 0.5, 0.2, 0.5, 0.15);
            w.spawnParticle(Particle.CLOUD, l, 20, 0.4, 0.1, 0.4, 0.1);
            U.sound(w, l, "minecraft:entity.ender_dragon.flap", 1.5f, 1.2f);
            U.sound(w, l, "minecraft:entity.dragon_fireball.explode", 1.8f, 1.2f);
            U.sound(w, l, Abilities.CUSTOM_NS + "takeoff", 1.8f, 1.2f);
            if (m.getConfig().getBoolean("breakBlocksOnTakeoff", true)) debris(p);
        }
        p.setAllowFlight(true); p.setFlying(true);
    }

    void debris(Player p) {
        World w = p.getWorld(); Location base = p.getLocation();
        int bx = base.getBlockX(), by = base.getBlockY(), bz = base.getBlockZ();
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            if (x * x + z * z > 9) continue;
            for (int yo = 2; yo >= -4; yo--) {
                Block b = w.getBlockAt(bx + x, by + yo, bz + z);
                if (U.air(b) || U.fluid(b)) continue;
                float h = U.hard(b);
                if (h == 0) { U.setAir(b); continue; }
                if (h > 0 && h < 50) {
                    org.bukkit.block.data.BlockData bd = b.getBlockData();
                    U.setAir(b);
                    FallingBlock fb = w.spawnFallingBlock(b.getLocation().add(0.5, 0, 0.5), bd);
                    Restore.debris(fb);
                    Vector out = new Vector(x, 0, z); if (out.lengthSquared() > 1e-6) out.normalize();
                    double sp = 0.1 + U.R.nextDouble() * 0.15;
                    fb.setVelocity(new Vector(out.getX() * sp, 0.4 + U.R.nextDouble() * 0.6, out.getZ() * sp));
                }
                break;
            }
        }
    }

    /** /ability boost : step the throttle up (locked), after the last step wrap to the first. */
    public void boost(Player p, PS s) {
        if (m.abilities.held(p)) return;
        if (s.flight == PS.FS.NONE) { Abilities.msg(p, "Not flying - use /ability takeoff"); return; }
        List<Double> steps = m.getConfig().getDoubleList("boostSteps");
        if (steps.isEmpty()) steps = List.of(0.3, 0.6, 0.8, 1.0);
        s.boostIndex = (s.boostIndex + 1) % steps.size();
        s.throttle = steps.get(s.boostIndex).floatValue();
        s.speedLocked = true; s.accelerating = false;
        Abilities.msg(p, "Speed " + (s.boostIndex + 1) + "/" + steps.size());
    }

    // ---------------------------------------------------------------- native bonus controls
    @EventHandler public void onToggleFlight(PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        if (!Access.ok(p) || !survival(p)) return;
        PS s = m.st(p); if (!s.viltrumite) return;
        if (!e.isFlying()) { if (s.flight != PS.FS.NONE) e.setCancelled(true); return; } // keep flying while in a flight state
        e.setCancelled(true);
        if (s.flight == PS.FS.NONE) enter(p, s, p.isSneaking()); else stopFlight(p, s);
    }
    @EventHandler public void onSprint(PlayerToggleSprintEvent e) {
        Player p = e.getPlayer(); if (!Access.ok(p)) return;
        PS s = m.st(p); if (s.flight != PS.FS.NONE) s.accelerating = e.isSprinting();
    }
    @EventHandler public void onSneak(PlayerToggleSneakEvent e) {
        Player p = e.getPlayer(); if (!Access.ok(p) || !e.isSneaking()) return;
        PS s = m.st(p);
        if (s.flight != PS.FS.NONE && s.throttle > 0.2f) s.speedLocked = !s.speedLocked;
    }

    // ---------------------------------------------------------------- tick
    boolean crashAhead(Player p, Vector vel) {
        World w = p.getWorld();
        if (vel.lengthSquared() < 1e-6) return false;
        BoundingBox bb = p.getBoundingBox().expandDirectional(vel.clone().normalize().multiply(Math.min(1.0, vel.length()) + 0.3));
        for (int x = (int) Math.floor(bb.getMinX()); x <= (int) Math.floor(bb.getMaxX()); x++)
            for (int y = (int) Math.floor(bb.getMinY()); y <= (int) Math.floor(bb.getMaxY()); y++)
                for (int z = (int) Math.floor(bb.getMinZ()); z <= (int) Math.floor(bb.getMaxZ()); z++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (!b.isPassable()) return true;
                }
        return false;
    }

    public void tickPlayer(Player p, PS s) {
        if (!survival(p)) return;
        if (s.flight == PS.FS.NONE) {
            if (p.isFlying()) p.setFlying(false);
        }
        if (s.takeoffTicks > 0) { s.takeoffTicks--; Vector v = p.getVelocity(); v.setY(2.8); p.setVelocity(v); }
        if (s.flight == PS.FS.NONE) {
            s.flightTicks = Math.max(0, s.flightTicks - 2);
            if (s.poseFixed) { p.setPose(Pose.STANDING, false); s.poseFixed = false; }
            if (!s.ghost.isEmpty()) ghostTick(p, s, false);
            return;
        }
        if (p.isInsideVehicle()) { stopFlight(p, s); return; }
        p.setSprinting(false);
        // throttle
        if (!s.speedLocked) {
            if (s.accelerating) s.throttle = Math.min(1f, s.throttle + thr());
            else s.throttle = Math.max(0f, s.throttle - 2 * thr());
        }
        if (s.throttle > 0.5f) s.flightTicks = Math.min(400, s.flightTicks + 1); else s.flightTicks = Math.max(0, s.flightTicks - 2);
        // state from throttle
        PS.FS ns = s.throttle >= 0.8f ? PS.FS.SONIC : s.throttle > 0 ? PS.FS.CRUISE : PS.FS.HOVER;
        if (ns != s.flight && s.flight != PS.FS.NONE) s.flight = ns;
        if (!p.isFlying()) { p.setAllowFlight(true); p.setFlying(true); }
        if (s.prevThrottle < 0.6f && s.throttle >= 0.6f) { U.vfx(m, p.getLocation().add(0, 1, 0), "shock_ring", 2.0f, 14.0f, 10, false); Fx.burst(s, Fx.SONIC, 20); }
        if (s.prevThrottle < 0.6f && s.throttle >= 0.6f) U.sound(p.getWorld(), p.getLocation(), Abilities.CUSTOM_NS + "sonic_boom", 2.0f, 1.0f);
        s.prevThrottle = s.throttle;
        // hitbox tilt (flight PlayerEntityMixin): height = clamp(1.8|cos t| + 0.6|sin t|, 0.6, 1.8), t = rad(clamp(throttle/0.35,0,1) * (pitch+90)).
        // Servers can't set a custom size, so the swimming pose (0.6 tall, horizontal body) is used when that height is low.
        double t = Math.toRadians(Math.max(0, Math.min(1, s.throttle / 0.35)) * (p.getLocation().getPitch() + 90));
        double hgt = Math.max(0.6, Math.min(1.8, 1.8 * Math.abs(Math.cos(t)) + 0.6 * Math.abs(Math.sin(t))));
        // crawl (swimming pose, not in water = flat horizontal body) once the body is tilted past ~35 degrees, including a dive (tilt > 90)
        // hysteresis (on at 35 degrees, off below 25) so the pose does not flicker while the camera moves around the threshold
        double tiltDeg = Math.toDegrees(t);
        boolean lying = m.getConfig().getBoolean("flightCrawl", true) && (s.poseFixed ? (hgt < 1.2 || tiltDeg >= 25.0) : (hgt < 1.2 || tiltDeg >= 35.0));
        if (lying != s.poseFixed) { if (lying) p.setPose(Pose.SWIMMING, true); else { p.setPose(Pose.STANDING, false); } s.poseFixed = lying; }
        if (lying) {
            // pure crawl: only the fixed SWIMMING pose is set (vanilla crawling is that same pose, without the swimming flag)
            if (s.tick % 10 == 0) p.setPose(Pose.SWIMMING, true); // re-assert in case something reset the fixed pose
        }
        // ghost ceiling only for fairly level fast flight (steep climbs/dives would bump into it)
        float pitchAbs = Math.abs(p.getLocation().getPitch());
        boolean ghostWant = m.getConfig().getBoolean("flightGhostCeiling", false) && lying && s.throttle >= 0.35f
            && pitchAbs <= (s.ghostOn ? 32f : 25f) && !s.dashing;
        s.ghostOn = ghostWant;
        if (ghostWant || !s.ghost.isEmpty()) ghostTick(p, s, ghostWant);
        if (s.throttle > 0.2f && s.tick - s.lastWind >= 280) { s.lastWind = s.tick; p.playSound(p, Abilities.CUSTOM_NS + "wind_loop", SoundCategory.PLAYERS, 0.8f, 1.0f); }
        if (s.flight == PS.FS.CRUISE || s.flight == PS.FS.SONIC) {
            Vector look = p.getEyeLocation().getDirection().normalize();
            Vector vel = s.steering.velocity(look, s.throttle * maxSpeed(), s.throttle, s.tick);
            if (!s.dashing) p.setVelocity(vel);
            // (onGround || horizontalCollision) in CRUISE/SONIC -> handleFlightCollision(): hover, cancelled by CoreFlightHook when throttle >= 0.6
            boolean collided = ((Entity) p).isOnGround() || crashAhead(p, vel);
            if (collided && s.throttle < 0.6f) switchToHover(p, s);
        } else if (s.flight == PS.FS.HOVER && ((Entity) p).isOnGround() && !p.isFlying()) {
            stopFlight(p, s);
        }
    }

    /**
     * Experimental: client-only barrier blocks just above your head (sent to you alone) make your OWN client crawl, exactly like
     * crawling under a 1-block ceiling. The ceiling is placed along the predicted flight path, 0.5-1.5 blocks over your feet.
     */
    private static final org.bukkit.block.data.BlockData BARRIER = Bukkit.createBlockData(Material.BARRIER);
    void ghostTick(Player p, PS s, boolean want) {
        World w = p.getWorld();
        if (s.ghostWorld != null && s.ghostWorld != w) { s.ghost.clear(); s.ghostWorld = null; }
        Set<BlockVector> now = new HashSet<>();
        if (want) {
            Vector v = p.getVelocity(); Location l = p.getLocation();
            int steps = (int) Math.min(8, Math.ceil(v.length() * 2) + 2);
            for (int i = -2; i <= steps; i++) {
                double fx = l.getX() + v.getX() * i, fy = l.getY() + v.getY() * i, fz = l.getZ() + v.getZ() * i;
                int yb = (int) Math.ceil(fy + 0.6);
                if (yb - fy >= 1.5) yb--;                      // keep the ceiling below crouch height so the client picks crawl
                for (double dx : new double[] {-0.31, 0.31}) for (double dz : new double[] {-0.31, 0.31})
                    now.add(new BlockVector((int) Math.floor(fx + dx), yb, (int) Math.floor(fz + dz)));
            }
        }
        Map<Location, org.bukkit.block.data.BlockData> upd = new HashMap<>();
        Set<BlockVector> shown = new HashSet<>();
        for (BlockVector b : s.ghost) if (!now.contains(b) && w.isChunkLoaded(b.getBlockX() >> 4, b.getBlockZ() >> 4))
            upd.put(new Location(w, b.getBlockX(), b.getBlockY(), b.getBlockZ()), w.getBlockAt(b.getBlockX(), b.getBlockY(), b.getBlockZ()).getBlockData());
        for (BlockVector b : now) {
            if (!w.isChunkLoaded(b.getBlockX() >> 4, b.getBlockZ() >> 4)) continue;
            Block rb = w.getBlockAt(b.getBlockX(), b.getBlockY(), b.getBlockZ());
            if (!rb.getType().isAir()) continue;               // never fake over real blocks
            shown.add(b);
            if (!s.ghost.contains(b)) upd.put(rb.getLocation(), BARRIER);
        }
        if (!upd.isEmpty()) p.sendMultiBlockChange(upd);
        s.ghost = shown; s.ghostWorld = shown.isEmpty() ? null : w;
    }

    boolean impendingUnbreakable(Player p, Vector vel) {
        World w = p.getWorld();
        double ny = p.getLocation().getY() + vel.getY();
        if (ny < w.getMinHeight() || ny > w.getMaxHeight() + 32) return true;
        BoundingBox bb = p.getBoundingBox().expandDirectional(vel).expand(0.1);
        for (int x = (int) Math.floor(bb.getMinX()); x <= (int) Math.floor(bb.getMaxX()); x++)
            for (int y = (int) Math.floor(bb.getMinY()); y <= (int) Math.floor(bb.getMaxY()); y++)
                for (int z = (int) Math.floor(bb.getMinZ()); z <= (int) Math.floor(bb.getMaxZ()); z++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (U.air(b) || U.fluid(b)) continue;
                    float h = U.hard(b);
                    if (h < 0 || h >= 50) return true;
                }
        return false;
    }

    // ---------------------------------------------------------------- drill (CoreFlightHook)
    public void tickDrill(Player p, PS s) {
        if (!s.drill || s.throttle < 0.6f || (s.flight != PS.FS.CRUISE && s.flight != PS.FS.SONIC)) return;
        World w = p.getWorld();
        Vector look = p.getEyeLocation().getDirection().normalize();
        double length = 15.0 * s.throttle, radius = 3.0;
        Vector centre = p.getLocation().toVector().add(new Vector(0, p.getHeight() / 2.0, 0));
        Vector start = centre.clone().subtract(look.clone().multiply(4.0)), end = centre.clone().add(look.clone().multiply(length));
        Vector seg = end.clone().subtract(start); double segLen2 = seg.lengthSquared();
        BoundingBox scan = BoundingBox.of(start, end).expand(radius);
        boolean any = false; int count = 0;
        outer:
        for (int x = (int) Math.floor(scan.getMinX()); x <= (int) Math.floor(scan.getMaxX()); x++)
            for (int y = (int) Math.floor(scan.getMinY()); y <= (int) Math.floor(scan.getMaxY()); y++)
                for (int z = (int) Math.floor(scan.getMinZ()); z <= (int) Math.floor(scan.getMaxZ()); z++) {
                    Vector bc = new Vector(x + 0.5, y + 0.5, z + 0.5);
                    double t = Math.max(0, Math.min(1, bc.clone().subtract(start).dot(seg) / segLen2));
                    if (bc.distanceSquared(start.clone().add(seg.clone().multiply(t))) > radius * radius) continue;
                    Block b = w.getBlockAt(x, y, z);
                    if (U.air(b) || U.fluid(b)) continue;
                    float h = U.hard(b);
                    if (h < 0 || h >= 50) continue;
                    U.blockParticle(w, b, 2, 0.2, 0.1);
                    U.breakBlock(b, false); any = true;
                    if (++count >= 500) break outer;
                }
        if (!any) return;
        PS ps = s;
        if (ps.grabbed != null) U.hurt(ps.grabbed, DamageType.GENERIC, null, 10 + s.throttle * 10);
        for (Entity e : w.getNearbyEntities(scan.clone().expand(1))) {
            if (!(e instanceof LivingEntity t) || e == p || t == s.grabbed) continue;
            U.hurt(t, DamageType.PLAYER_ATTACK, p, 5 + s.throttle * maxSpeed());
            Vector push = t.getLocation().toVector().subtract(p.getLocation().toVector());
            if (push.lengthSquared() > 1e-8) push.normalize();
            t.setVelocity(t.getVelocity().add(new Vector(push.getX() * 2.0, 0.5, push.getZ() * 2.0)));
        }
        w.spawnParticle(Particle.CLOUD, p.getLocation().add(0, p.getHeight() / 2, 0), 4, 0.4, 0.4, 0.4, 0.1);
        U.sound(w, p.getLocation(), "minecraft:entity.zombie.break_wooden_door", 1.0f, 0.5f);
    }
}
