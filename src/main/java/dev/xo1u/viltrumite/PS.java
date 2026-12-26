package dev.xo1u.viltrumite;

import java.util.*;
import org.bukkit.entity.LivingEntity;

/** Per-player state (ViltrumiteCorePlayer + ViltrumiteFlightPlayer fields). */
public final class PS {
    public boolean viltrumite = true;
    public int punchTicks, punchCooldown, chopTicks, thunderclapTicks, dashTicks;
    public boolean dashing, leftArm, leftChop; public int chopType;
    public int slamArmed = -1, slamCd; public boolean blocking, tryingToGrab, superSpeed, barraging, chargingPunch, drill = true;
    public int blockCooldown, internalBlockTicks;
    public int barrageTicks, barrageCooldown;
    public int chargeTicks, chargeCooldown; public float chargePower;
    public java.util.Set<org.bukkit.util.BlockVector> ghost = new java.util.HashSet<>(); public org.bukkit.World ghostWorld; public boolean ghostOn; public long lastRightMs; public String hudMsg = ""; public int hudMsgTicks; public boolean fxOff; public int fxKind, fxTicks, fxMax, shakeTicks; public String holdSel; public boolean poseFixed; public LivingEntity grabbed; public double heat;
    public Set<UUID> chopHit = new HashSet<>();
    public float punchStrength;
    // flight
    public enum FS { NONE, HOVER, CRUISE, SONIC }
    public FS flight = FS.NONE;
    public float throttle; public boolean accelerating, speedLocked;
    public int flightTicks, takeoffTicks, boostIndex = -1;
    public final FlightSteering steering = new FlightSteering();
    public int tick; public float prevExh;
    public int lockedSightLost; public LivingEntity lockTarget;
    // gun / selector
    public int selector;
    public int lastWind = -100000; public float prevThrottle;
}
