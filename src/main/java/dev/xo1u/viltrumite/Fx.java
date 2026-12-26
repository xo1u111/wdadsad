package dev.xo1u.viltrumite;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.title.Title;
import java.time.Duration;
import org.bukkit.entity.Player;

/**
 * Server-side stand-in for the client post shaders (dash_impact.fsh / sonic_boom.fsh).
 * Pre-rendered full-screen overlays (pack font "fx") are shown through a refreshed title; the shader's
 * uniforms (DashIntensity, PunchIntensity, Throttle, RippleTime, Charge, Lock) pick the overlay and its strength.
 * Camera shake uses the hurt-tilt animation (no damage).
 */
public final class Fx {
    public static final int DASH = 0, PUNCH = 1, SONIC = 2, VIGNETTE = 3;
    private static final Key FONT = Key.key("xosviltrumite", "fx");

    private Fx() {}

    /** Start a decaying burst (intensity 1 -> 0 over ticks), like the client's DashIntensity / PunchIntensity / RippleTime. */
    public static void burst(PS s, int kind, int ticks) {
        if (s.fxTicks > 0 && s.fxKind != kind && s.fxKind == PUNCH && kind == DASH) return; // punch outranks dash
        s.fxKind = kind; s.fxTicks = ticks; s.fxMax = ticks;
    }

    /** Camera shake via the hurt tilt animation: `ticks` long. */
    public static void shake(PS s, int ticks) { s.shakeTicks = Math.max(s.shakeTicks, ticks); }

    private static char glyph(int kind, double intensity) {
        int lvl = (int) Math.max(0, Math.min(4, Math.ceil(intensity * 5) - 1));
        return (char) (0xE010 + kind * 8 + lvl);
    }

    private static void show(Player p, int kind, double intensity) {
        if (intensity <= 0.02) return;
        Component c = Component.text(String.valueOf(glyph(kind, intensity)), kind == VIGNETTE ? NamedTextColor.BLACK : NamedTextColor.WHITE)
            .font(FONT).shadowColor(ShadowColor.none());
        p.showTitle(Title.title(c, Component.empty(), Title.Times.times(Duration.ZERO, Duration.ofMillis(150), Duration.ZERO)));
    }

    /** Debug: show one overlay for 4 seconds so a missing/blank glyph can be spotted. */
    public static void test(Player p, int kind, int lvl) {
        Component c = Component.text(String.valueOf((char) (0xE010 + kind * 8 + lvl)), kind == VIGNETTE ? NamedTextColor.BLACK : NamedTextColor.WHITE)
            .font(FONT).shadowColor(ShadowColor.none());
        p.showTitle(Title.title(c, Component.empty(), Title.Times.times(Duration.ZERO, Duration.ofSeconds(4), Duration.ZERO)));
    }

    public static void tick(Player p, PS s) {
        if (s.fxOff) { s.fxTicks = 0; return; }
        // shake (hurt-tilt animation, alternating sides)
        if (s.shakeTicks > 0) { s.shakeTicks--; p.playHurtAnimation((s.shakeTicks & 1) == 0 ? 90f : -90f); }
        // 1) decaying burst (dash / punch / sonic ripple)
        if (s.fxTicks > 0) {
            double k = (double) s.fxTicks / Math.max(1, s.fxMax);
            show(p, s.fxKind, k);
            s.fxTicks--; return;
        }
        // 2) charge punch: desaturate + vignette grows with charge (ChargeIntensity)
        if (s.chargeTicks > 0) { show(p, VIGNETTE, Math.min(1.0, s.chargePower) * 0.55); return; }
        // 3) sustained sonic speed blur: sonicFactor = (throttle-0.6)/0.4
        if (s.flight != PS.FS.NONE && s.throttle > 0.6f) { if (s.tick % 2 == 0) show(p, SONIC, (s.throttle - 0.6) / 0.4 * 0.6); return; }
        // 4) target-lock vignette (LockIntensity 0.85)
        if (s.lockTarget != null) { if (s.tick % 2 == 0) show(p, VIGNETTE, 0.85 * 0.5); }
    }
}
