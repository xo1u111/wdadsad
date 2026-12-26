package dev.xo1u.viltrumite;

import org.bukkit.util.Vector;

/** Exact port of FlightTurn. */
public final class FlightTurn {
    private FlightTurn() {}

    public static Vector rotateTowards(Vector from, Vector to, double maxRadians) {
        double dot = Math.max(-1.0, Math.min(1.0, from.dot(to)));
        double angle = Math.acos(dot);
        if (!(angle <= maxRadians) && !(angle < 1.0E-6)) {
            double t = maxRadians / angle;
            double sin = Math.sin(angle);
            if (sin < 1.0E-4) {
                Vector ref = Math.abs(from.getY()) < 0.99 ? new Vector(0, 1, 0) : new Vector(1, 0, 0);
                Vector axis = ref.clone().subtract(from.clone().multiply(from.dot(ref))).normalize();
                return rotateAround(from, axis, maxRadians);
            } else {
                double a = Math.sin((1.0 - t) * angle) / sin;
                double b = Math.sin(t * angle) / sin;
                return from.clone().multiply(a).add(to.clone().multiply(b)).normalize();
            }
        } else {
            return to.clone();
        }
    }

    private static Vector rotateAround(Vector v, Vector axis, double angle) {
        double c = Math.cos(angle), s = Math.sin(angle);
        return v.clone().multiply(c).add(axis.clone().crossProduct(v).multiply(s))
                .add(axis.clone().multiply(axis.dot(v) * (1.0 - c))).normalize();
    }

    public static double angleBetween(Vector a, Vector b) {
        return Math.acos(Math.max(-1.0, Math.min(1.0, a.dot(b))));
    }
}
