package dev.xo1u.viltrumite;

import java.util.*;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

public final class Cmds implements CommandExecutor, TabCompleter {
    private final Main m;
    public Cmds(Main m) { this.m = m; }

    public static final List<String> ABILITIES = List.of("block", "grab", "lock", "chop", "punch", "thunderclap",
            "barrage", "charge_punch", "dash", "speed", "drill", "boost", "takeoff", "land", "select", "next", "prev");
    private static final List<String> POWERS = List.of("on", "off", "stats", "flight", "give", "fx", "lockrange", "reload", "status");

    private static boolean allowed(CommandSender s) { return s instanceof Player p && Access.ok(p.getUniqueId()); }

    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (!allowed(sender)) {
            sender.sendMessage(Component.text("Unknown command. Type \"/help\" for help.", NamedTextColor.RED));
            return true;
        }
        Player p = (Player) sender; PS s = m.st(p);
        if (cmd.getName().equalsIgnoreCase("ability")) {
            if (a.length == 0) { p.sendMessage(Component.text("/ability <" + String.join("|", ABILITIES) + ">", NamedTextColor.GRAY)); return true; }
            if (!s.viltrumite) { p.sendMessage(Component.text("You are not a Viltrumite.", NamedTextColor.RED)); return true; }
            if (m.abilities.held(p) && !List.of("select", "next", "prev").contains(a[0].toLowerCase())) { p.sendMessage(Component.text("You are being held.", NamedTextColor.RED)); return true; }
            m.abilities.run(p, s, a[0].toLowerCase());
            return true;
        }
        // /powers
        if (a.length == 0) { p.sendMessage(Component.text("/powers <" + String.join("|", POWERS) + ">", NamedTextColor.GRAY)); return true; }
        switch (a[0].toLowerCase()) {
            case "on", "off" -> {
                boolean on = a[0].equalsIgnoreCase("on");
                Player t = p;
                if (a.length > 1) { Player o = Bukkit.getPlayerExact(a[1]); if (o == null || !Access.ok(o)) { p.sendMessage("Player not found."); return true; } t = o; }
                m.setViltrumite(t.getUniqueId(), on);
                if (!on) { PS ts = m.st(t); m.flight.stopFlight(t, ts); m.abilities.reset(t, ts); }
                p.sendMessage(Component.text(t.getName() + " Viltrumite: " + on, NamedTextColor.GREEN));
            }
            case "stats", "status" -> {
                var c = m.getConfig();
                p.sendMessage(Component.text("viltrumite=" + s.viltrumite + " baseDamage=19 reduction=" + c.getDouble("damageReductionPercent")
                        + "% flight=" + s.flight + " throttle=" + String.format("%.2f", s.throttle), NamedTextColor.AQUA));
            }
            case "flight" -> {
                boolean on = !p.getAllowFlight();
                if (a.length > 1) on = a[1].equalsIgnoreCase("on");
                p.setAllowFlight(on);
                if (!on) m.flight.stopFlight(p, s);
                p.sendMessage(Component.text("allowFlying: " + on, NamedTextColor.GREEN));
            }
            case "give" -> {
                if (a.length < 2) { p.sendMessage("/powers give <" + String.join("|", Items.NAMES) + ">"); return true; }
                if (!m.items.give(p, a[1].toLowerCase())) p.sendMessage("Unknown item.");
            }
            case "fx" -> {
                String sub = a.length > 1 ? a[1].toLowerCase() : "";
                switch (sub) {
                    case "off" -> { s.fxOff = true; p.clearTitle(); p.sendMessage(Component.text("Screen overlays off.", NamedTextColor.GREEN)); }
                    case "on" -> { s.fxOff = false; p.sendMessage(Component.text("Screen overlays on.", NamedTextColor.GREEN)); }
                    case "clear" -> { p.clearTitle(); p.resetTitle(); }
                    case "test" -> {
                        int k = a.length > 2 ? Math.max(0, Math.min(3, Integer.parseInt(a[2]))) : 0;
                        int l = a.length > 3 ? Math.max(0, Math.min(4, Integer.parseInt(a[3]))) : 4;
                        Fx.test(p, k, l);
                    }
                    default -> p.sendMessage("/powers fx <on|off|clear|test [kind 0-3] [level 0-4]>");
                }
            }
            case "lockrange" -> {
                if (a.length < 2) { p.sendMessage(Component.text("Lock range: " + m.abilities.lockRange() + " blocks. /powers lockrange <1-512>", NamedTextColor.AQUA)); return true; }
                try {
                    double v = Math.max(1.0, Math.min(512.0, Double.parseDouble(a[1])));
                    m.getConfig().set("lockRange", v); m.saveConfig();
                    p.sendMessage(Component.text("Lock range set to " + v + " blocks (a lock breaks at " + v * 1.5 + ").", NamedTextColor.GREEN));
                } catch (NumberFormatException ex) { p.sendMessage("Give a number, e.g. /powers lockrange 100"); }
            }
            case "reload" -> { m.reloadConfig(); p.sendMessage(Component.text("Config reloaded.", NamedTextColor.GREEN)); }
            default -> p.sendMessage("Unknown sub-command.");
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command cmd, String label, String[] a) {
        if (!allowed(sender)) return Collections.emptyList();
        List<String> base;
        if (cmd.getName().equalsIgnoreCase("ability")) base = a.length == 1 ? ABILITIES : List.of();
        else if (a.length == 1) base = POWERS;
        else if (a.length == 2 && a[0].equalsIgnoreCase("give")) base = Items.NAMES;
        else if (a.length == 2 && (a[0].equalsIgnoreCase("on") || a[0].equalsIgnoreCase("off")))
            base = Bukkit.getOnlinePlayers().stream().filter(Access::ok).map(Player::getName).collect(Collectors.toList());
        else if (a.length == 2 && a[0].equalsIgnoreCase("flight")) base = List.of("on", "off");
        else if (a.length == 2 && a[0].equalsIgnoreCase("lockrange")) base = List.of("32", "64", "100", "200");
        else if (a.length == 2 && a[0].equalsIgnoreCase("fx")) base = List.of("on", "off", "clear", "test");
        else base = List.of();
        String last = a[a.length - 1].toLowerCase();
        return base.stream().filter(x -> x.toLowerCase().startsWith(last)).collect(Collectors.toList());
    }
}
