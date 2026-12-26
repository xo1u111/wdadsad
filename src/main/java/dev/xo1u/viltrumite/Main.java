package dev.xo1u.viltrumite;

import java.io.File;
import java.util.*;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

public final class Main extends JavaPlugin implements Listener {
    private static Main inst;
    public static Main get() { return inst; }
    public final Map<UUID, PS> states = new HashMap<>();
    private File dataFile; private YamlConfiguration data;
    public Abilities abilities; public Flight flight; public Items items;

    public PS st(Player p) { return states.computeIfAbsent(p.getUniqueId(), k -> {
        PS s = new PS(); s.viltrumite = data == null || data.getBoolean("viltrumite." + k, true); return s; }); }

    @Override public void onEnable() {
        inst = this;
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        abilities = new Abilities(this); flight = new Flight(this); items = new Items(this);
        Cmds cmds = new Cmds(this);
        for (String c : new String[] {"ability", "powers"}) {
            PluginCommand pc = getCommand(c);
            if (pc != null) { pc.setExecutor(cmds); pc.setTabCompleter(cmds); }
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().registerEvents(abilities, this);
        Bukkit.getPluginManager().registerEvents(flight, this);
        Bukkit.getPluginManager().registerEvents(items, this);
        Bukkit.getPluginManager().registerEvents(new Restore(), this);
        Bukkit.getScheduler().runTaskTimer(this, () -> Restore.tick(20), 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
    }

    @Override public void onDisable() { Restore.restoreAll(); saveData(); }

    public void setViltrumite(UUID id, boolean v) {
        data.set("viltrumite." + id, v); saveData();
        PS s = states.get(id); if (s != null) s.viltrumite = v;
    }
    private void saveData() { try { data.save(dataFile); } catch (Exception ignored) {} }

    /** Per-tick order copied from the mod: punch, dash, drill, grab, block, superSpeed, chop, strength, thunderclap, barrage, chargePunch; then managers. */
    private void tick() {
        for (Player p : new ArrayList<>(Bukkit.getOnlinePlayers())) {
            if (!Access.ok(p)) continue;
            PS s = st(p);
            if (!s.viltrumite || p.isDead()) continue;
            s.tick++;
            abilities.tickPlayer(p, s);
            flight.tickPlayer(p, s);
            items.tickPlayer(p, s);
        }
        abilities.tickManagers();
    }

    // ---- command visibility: remove from tab list/command tree for everyone else ----
    @EventHandler public void onCommandSend(PlayerCommandSendEvent e) {
        if (Access.ok(e.getPlayer())) return;
        e.getCommands().removeIf(c -> {
            String l = c.toLowerCase();
            return l.equals("ability") || l.equals("powers") || l.endsWith(":ability") || l.endsWith(":powers");
        });
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        PS s = states.get(e.getPlayer().getUniqueId());
        if (s != null) abilities.releaseGrab(e.getPlayer(), s);
        states.remove(e.getPlayer().getUniqueId());
    }
}
