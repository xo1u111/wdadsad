package dev.xo1u.viltrumite;

import java.util.UUID;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/** Only these two UUIDs may see/use the commands and hold the items. Checked by UUID only. */
public final class Access {
    public static final UUID XO1U = UUID.fromString("c74b6b9d-8ea6-4057-99ce-257f719ec458");
    public static final UUID DSBV = UUID.fromString("01668aa0-0c1e-44ba-b8e6-c21a8d643ffe");
    private Access() {}
    public static boolean ok(UUID u) { return XO1U.equals(u) || DSBV.equals(u); }
    public static boolean ok(Entity e) { return e instanceof Player && ok(e.getUniqueId()); }
}
