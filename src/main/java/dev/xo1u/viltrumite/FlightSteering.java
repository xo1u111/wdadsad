package dev.xo1u.viltrumite;

import org.bukkit.util.Vector;

/** Port of FlightSteering (per-player state). Config values from AnimationClientConfig defaults. */
public final class FlightSteering {
    private Vector heading;
    private Vector prevLook;
    private float slowdown;
    private int lastTick = Integer.MIN_VALUE;

    public Vector velocity(Vector look, double speed, float throttle, int tick) {
        Main m = Main.get();
        if (tick != lastTick + 1) { heading = null; prevLook = null; slowdown = 0f; }
        lastTick = tick;
        if (speed < 1.0E-4) { heading = null; return look.clone().multiply(speed); }
        Vector dir = look;
        dir = curve(look, throttle);
        double scale = 1.0;
        // turnSpeedLoss = 0 in the original defaults -> no scale change
        if (m.getConfig().getBoolean("turnSlowdown", true)) {
            float rate = prevLook == null ? 0f : (float) Math.toDegrees(FlightTurn.angleBetween(prevLook, look)) * 20.0f;
            prevLook = look.clone();
            slowdown = step(slowdown, rate, 0.05f);
            scale *= 1.0 - 0.14 * slowdown;
        } else { prevLook = null; slowdown = 0f; }
        return dir.clone().multiply(speed * scale);
    }

    private static float step(float cur, float rate, float dt) {
        float target = (float) Math.tanh(Math.abs(rate) / 300.0);
        float seconds = target > cur ? 0.1f : 0.6f;
        return cur + (target - cur) * (1.0f - (float) Math.exp(-dt / seconds));
    }

    private Vector curve(Vector desired, float throttle) {
        if (heading == null) { heading = desired.clone(); return desired; }
        Main m = Main.get();
        float t = Math.max(0f, Math.min(1f, (throttle - 0.35f) / 0.65f));
        float cr = (float) m.getConfig().getDouble("cruiseTurnRate", 140), sr = (float) m.getConfig().getDouble("sonicTurnRate", 110);
        float rate = cr + (sr - cr) * t;
        double maxStep = Math.toRadians(rate) / 20.0;
        Vector next = FlightTurn.rotateTowards(heading, desired, maxStep);
        double lag = FlightTurn.angleBetween(next, desired);
        double maxLag = Math.toRadians(90.0);
        if (lag > maxLag) { next = FlightTurn.rotateTowards(next, desired, lag - maxLag); lag = maxLag; }
        heading = next;
        float strength = (float) m.getConfig().getDouble("curveStrength", 0.15);
        if (strength <= 0f) return desired;
        return strength >= 1f ? next : FlightTurn.rotateTowards(desired, next, lag * strength);
    }
}
