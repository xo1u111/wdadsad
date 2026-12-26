package dev.xo1u.viltrumite;

import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** The ability selector item (cycles through the combat/flight abilities). */
public final class Items implements Listener {
    private final Main m;
    private final NamespacedKey KEY;
    public static final List<String> NAMES = List.of("ability_selector");
    /** order requested: block, grab, lock, chop, punch, thunderclap, barrage, charge punch, dash, speed, drilling */
    public static final List<String> SELECTOR = List.of("block", "grab", "lock", "chop", "punch", "thunderclap", "barrage", "charge_punch", "dash", "speed", "drill");

    public Items(Main m) { this.m = m; KEY = new NamespacedKey(m, "item"); }

    public String id(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
    }

    static Component label(String ability) {
        String n = ability.replace('_', ' '); n = Character.toUpperCase(n.charAt(0)) + n.substring(1);
        return Component.text(n, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false);
    }

    public ItemStack make(String ability) {
        ItemStack it = new ItemStack(Material.BLAZE_POWDER);
        ItemMeta im = it.getItemMeta();
        im.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, "ability_selector");
        im.displayName(label(ability));
        im.setItemModel(new NamespacedKey("xosviltrumite", "ability_selector"));
        im.setMaxStackSize(1);
        im.lore(List.of(Component.text("Left-click: next   Sneak + Left-click: previous   Right-click: use", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        it.setItemMeta(im);
        // Right-click-and-hold detection: a never-finishing consumable with no animation/particles, so Player#isHandRaised() == "key held".
        it.setData(io.papermc.paper.datacomponent.DataComponentTypes.CONSUMABLE,
            io.papermc.paper.datacomponent.item.Consumable.consumable().consumeSeconds(3600f)
                .animation(io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation.NONE).hasConsumeParticles(false).build());
        return it;
    }
    public boolean give(Player p, String name) {
        if (!name.equals("ability_selector")) return false;
        p.getInventory().addItem(make(SELECTOR.get(m.st(p).selector)));
        return true;
    }

    public void cycle(Player p, PS s, int dir) {
        s.selector = ((s.selector + dir) % SELECTOR.size() + SELECTOR.size()) % SELECTOR.size();
        String ab = SELECTOR.get(s.selector);
        s.hudMsg = ""; s.hudMsgTicks = 0;
        // the item is invisible (blank model); its name is the selected ability, and the client pops the name up whenever it changes
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (id(hand) != null) { ItemMeta im = hand.getItemMeta(); im.displayName(label(ab)); hand.setItemMeta(im); }
    }

    // original ChargePunchHudOverlay: bar (97x7, 2/3 alpha) at h-70, marker (10x6) at bar.x-4+progress*96, bar.y-4, via the pack's "charge" font
    private static String sp(int n) { return String.valueOf((char) ((n >= 0 ? 0xE200 : 0xE300) + Math.abs(n))); }
    private static void chargeHud(Player p, PS s) {
        if (s.chargeTicks <= 0) return;
        int xrel = Math.round(Math.max(0f, Math.min(1f, s.chargePower)) * 96f) - 4;
        final int K = 104, L = K - 97, WB = 98, WM = 11;
        String str = sp(L) + "\uE100" + sp(xrel - WB) + "\uE101" + sp(K - xrel - WM);
        p.sendActionBar(Component.text(str, NamedTextColor.WHITE).font(net.kyori.adventure.key.Key.key("xosviltrumite", "charge"))
            .shadowColor(net.kyori.adventure.text.format.ShadowColor.none()));
    }

    /** One action bar for everything: selected ability + flight state/throttle + short notices. */
    private void hud(Player p, PS s) {
        if (s.chargeTicks > 0) return; // the charge-punch bar owns the action bar while charging
        if (s.hudMsgTicks > 0) s.hudMsgTicks--;
        boolean flying = s.flight != PS.FS.NONE;
        boolean holding = id(p.getInventory().getItemInMainHand()) != null;
        if (!flying && !holding && s.hudMsgTicks <= 0) return;
        if (s.tick % 2 != 0) return;
        String ab = SELECTOR.get(s.selector).replace('_', ' ').toUpperCase();
        Component c = Component.text("\u25C6 ", NamedTextColor.AQUA).append(Component.text(ab, NamedTextColor.GOLD));
        if (flying) {
            int n = Math.round(s.throttle * 10);
            c = c.append(Component.text("   " + s.flight.name() + " [" + "|".repeat(n) + ".".repeat(10 - n) + "] " + Math.round(s.throttle * 100) + "%" + (s.speedLocked ? " LOCKED" : ""),
                s.flight == PS.FS.SONIC ? NamedTextColor.RED : NamedTextColor.AQUA));
        }
        if (s.hudMsgTicks > 0 && !s.hudMsg.isEmpty()) c = c.append(Component.text("   " + s.hudMsg, NamedTextColor.GRAY));
        p.sendActionBar(c);
    }

    static boolean holdType(String a) { return a.equals("barrage") || a.equals("charge_punch"); }

    /** Barrage / charge punch follow the held right-click, like the original's held keybind. */
    public void tickPlayer(Player p, PS s) {
        if (!Access.ok(p) || !s.viltrumite) return;
        boolean held = id(p.getInventory().getItemInMainHand()) != null && p.isHandRaised() && p.getActiveItemHand() == EquipmentSlot.HAND;
        chargeHud(p, s);
        hud(p, s);
        Fx.tick(p, s);
        String sel = SELECTOR.get(s.selector);
        if (held && s.holdSel == null && holdType(sel)) { s.holdSel = sel; m.abilities.run(p, s, sel); }
        else if (!held && s.holdSel != null) {
            String h = s.holdSel; s.holdSel = null;
            if (h.equals("barrage") && s.barraging) m.abilities.run(p, s, "barrage");
            else if (h.equals("charge_punch") && s.chargingPunch) m.abilities.run(p, s, "charge_punch");
        }
    }
    @EventHandler public void onConsume(org.bukkit.event.player.PlayerItemConsumeEvent e) {
        if (id(e.getItem()) != null) e.setCancelled(true);
    }

    @EventHandler public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getHand() != EquipmentSlot.HAND) return;
        String id = id(p.getInventory().getItemInMainHand());
        if (id == null) return;
        if (!Access.ok(p)) { e.setCancelled(true); return; }
        PS s = m.st(p); if (!s.viltrumite) return;
        Action a = e.getAction();
        boolean right = a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK;
        long nowMs = System.currentTimeMillis();
        if (right) s.lastRightMs = nowMs;
        if (right && holdType(SELECTOR.get(s.selector))) return; // hold abilities are driven by tickPlayer
        e.setCancelled(true);
        // using an ability makes the client send an arm-swing packet right after the right-click, which the server reports as a
        // left-click (= "next ability"). Ignore any left-click that arrives just after a right-click.
        if (!right && nowMs - s.lastRightMs < 350) return;
        if (right) m.abilities.run(p, s, SELECTOR.get(s.selector));
        else if (a == Action.LEFT_CLICK_AIR || a == Action.LEFT_CLICK_BLOCK) cycle(p, s, p.isSneaking() ? -1 : 1);
    }
    @EventHandler public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && !Access.ok(p) && id(e.getItem().getItemStack()) != null) e.setCancelled(true);
    }
    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (Access.ok(p)) return;
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) if (id(c[i]) != null) p.getInventory().setItem(i, null);
    }
}
