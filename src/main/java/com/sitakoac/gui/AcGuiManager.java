package com.sitakoac.gui;

import com.sitakoac.SitakoAntiCheatPlugin;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.engine.ViolationEngine;
import com.sitakoac.engine.ViolationEngine.CheckConfig;
import com.sitakoac.model.CheckType;
import com.sitakoac.util.TextUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Interactive 54-slot emerald-gold SitakoAntiCheat Control Panel (/ac gui).
 */
public final class AcGuiManager implements Listener {

    private final SitakoAntiCheatPlugin plugin;

    public AcGuiManager(SitakoAntiCheatPlugin plugin) {
        this.plugin = plugin;
    }

    // -------------------------------------------------------------------------
    // 1. MAIN CONTROL DASHBOARD
    // -------------------------------------------------------------------------

    public void openMainMenu(Player p) {
        MainHolder h = new MainHolder();
        Inventory inv = Bukkit.createInventory(h, 45,
                TextUtil.mm("<gradient:#FF2E4D:#FFD700><bold>🛡 SITAKO ANTICHEAT PANEL</bold></gradient>"));
        h.setInventory(inv);
        fillFrame(inv, 5);

        ViolationEngine ve = plugin.getViolationEngine();
        boolean enforce = ve.isEnforcementEnabled();
        boolean alertsOn = ve.hasAlertsEnabled(p.getUniqueId());
        boolean bypassPermOn = plugin.getConfig().getBoolean("settings.bypass-permission-enabled", false);
        PlayerPhysicsState selfSt = plugin.getState(p.getUniqueId());

        long activeChecks = 0;
        for (CheckType t : CheckType.values()) if (ve.isCheckEnabled(t)) activeChecks++;

        int suspects = 0;
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (plugin.getState(o.getUniqueId()).getTotalVl() > 0.0) suspects++;
        }

        inv.setItem(11, makeBtn(
                enforce ? Material.NETHER_STAR : Material.REDSTONE_TORCH,
                enforce ? "<#00FF5A><bold>⚡ Enforcement: ACTIVE</bold></#00FF5A>"
                        : "<gold><bold>👁 Enforcement: SILENT ALERT-ONLY</bold></gold>",
                List.of(
                        "<dark_gray>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬</dark_gray>",
                        "<gray>Mode: " + (enforce ? "<#00FF5A>Setbacks (5/10) + Kick (10/10)" : "<yellow>Alerts Only (No Setbacks/Kicks)") + "</gray>",
                        "",
                        "<yellow>» Click to switch enforcement mode</yellow>"
                ), enforce));

        inv.setItem(13, makeBtn(
                Material.ANVIL,
                "<gradient:#00FF5A:#FFD700><bold>⚙ Checks Manager (" + activeChecks + "/" + CheckType.values().length + ")</bold></gradient>",
                List.of(
                        "<dark_gray>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬</dark_gray>",
                        "<gray>Enable/disable any of the " + CheckType.values().length + " checks,</gray>",
                        "<gray>toggle setbacks, or adjust Max Kick VL live.</gray>",
                        "",
                        "<#00FF5A>» Click to open Checks Manager</#00FF5A>"
                ), true));

        inv.setItem(15, makeBtn(
                Material.SPYGLASS,
                "<red><bold>🎯 Live Suspects (" + suspects + ")</bold></red>",
                List.of(
                        "<dark_gray>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬</dark_gray>",
                        "<gray>Inspect online players with VL > 0,</gray>",
                        "<gray>teleport directly, or reset their VLs.</gray>",
                        "",
                        "<yellow>» Click to view Live Suspects</yellow>"
                ), suspects > 0));

        inv.setItem(29, makeBtn(
                alertsOn ? Material.BELL : Material.GRAY_DYE,
                alertsOn ? "<#00FF5A><bold>🔔 Your Alerts: ON</bold></#00FF5A>"
                        : "<gray><bold>🔕 Your Alerts: OFF</bold></gray>",
                List.of("<gray>Toggle live chat cheat alerts for yourself.</gray>"), alertsOn));

        inv.setItem(31, makeBtn(
                selfSt.testMode ? Material.LIME_DYE : Material.ENDER_EYE,
                selfSt.testMode ? "<#FFD700><bold>🧪 Self-Test Mode: ON</bold></#FFD700>"
                        : "<aqua><bold>🧪 Self-Test Mode: OFF</bold></aqua>",
                List.of(
                        "<gray>When ON, SitakoAC will check YOU even if</gray>",
                        "<gray>you are OP or have bypass permission.</gray>",
                        "<yellow>» Click to toggle</yellow>"
                ), selfSt.testMode));

        inv.setItem(33, makeBtn(
                bypassPermOn ? Material.GOLDEN_CHESTPLATE : Material.IRON_CHESTPLATE,
                bypassPermOn ? "<gold><bold>🛡 Bypass Perm: ENABLED</bold></gold>"
                        : "<gray><bold>🛡 Bypass Perm: DISABLED</bold></gray>",
                List.of(
                        "<gray>Controls whether <white>sitakoac.bypass</white></gray>",
                        "<gray>exempts players from checks.</gray>",
                        "<yellow>» Click to toggle</yellow>"
                ), bypassPermOn));

        inv.setItem(40, makeBtn(Material.BARRIER, "<red><bold>Close</bold></red>", List.of(), false));
        p.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 2. CHECKS MANAGER SUB-GUI (ALL 27 CHECKS LIVE IN 28-SLOT GRID)
    // -------------------------------------------------------------------------

    public void openChecksMenu(Player p) {
        ChecksHolder h = new ChecksHolder();
        CheckType[] all = CheckType.values();
        Inventory inv = Bukkit.createInventory(h, 54,
                TextUtil.mm("<gradient:#00FF5A:#FFD700><bold>⚙ SitakoAC — " + all.length + " Checks Manager</bold></gradient>"));
        h.setInventory(inv);
        fillFrame(inv, 6);

        int[] slots = {
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34,
                37, 38, 39, 40, 41, 42, 43
        };
        ViolationEngine ve = plugin.getViolationEngine();

        for (int i = 0; i < all.length && i < slots.length; i++) {
            CheckType type = all[i];
            CheckConfig cc = ve.getCheckConfig(type);
            List<String> lore = List.of(
                    "<dark_gray>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬</dark_gray>",
                    "<gray>" + TextUtil.escape(type.getDescription()) + "</gray>",
                    "",
                    "<gray>Category: <aqua>" + type.getCategory().name() + "</aqua></gray>",
                    "<gray>Status: " + (cc.enabled ? "<#00FF5A><bold>✔ ENABLED</bold></#00FF5A>" : "<red><bold>✖ DISABLED</bold></red>") + "</gray>",
                    "<gray>Setback/Cancel: " + (cc.setback ? "<#00FF5A>ON" : "<red>OFF") + "</gray>",
                    "<gray>Thresholds: <yellow>Soft " + (int) cc.softVl + "</yellow> <dark_gray>|</dark_gray> <red>Hard " + (int) cc.hardVl
                            + "</red> <dark_gray>|</dark_gray> <dark_red>Kick " + (int) cc.maxVl + "</dark_red></gray>",
                    "",
                    "<green>• Left-Click:</green> <white>Toggle Enabled</white>",
                    "<gold>• Right-Click:</gold> <white>Toggle Setback</white>",
                    "<aqua>• Shift-Left / Shift-Right:</aqua> <white>Kick VL +1 / -1</white>"
            );
            inv.setItem(slots[i], makeBtn(
                    type.getIcon(),
                    (cc.enabled ? "<#00FF5A><bold>✔ " : "<red><bold>✖ ") + TextUtil.escape(type.getDisplayName()) + "</bold>",
                    lore,
                    cc.enabled));
            h.slotToCheck.put(slots[i], type);
        }

        inv.setItem(49, makeBtn(Material.ARROW, "<gray>◀ Back to Control Panel</gray>", List.of(), false));
        p.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // 3. LIVE SUSPECTS SUB-GUI
    // -------------------------------------------------------------------------

    public void openSuspectsMenu(Player p) {
        SuspectsHolder h = new SuspectsHolder();
        Inventory inv = Bukkit.createInventory(h, 54,
                TextUtil.mm("<gradient:#FF2E4D:#FFD700><bold>🎯 Live Suspects (VL > 0)</bold></gradient>"));
        h.setInventory(inv);
        fillFrame(inv, 6);

        List<Player> suspects = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (plugin.getState(o.getUniqueId()).getTotalVl() > 0.0) {
                suspects.add(o);
            }
        }
        suspects.sort(Comparator.comparingDouble((Player o) -> plugin.getState(o.getUniqueId()).getTotalVl()).reversed());

        int[] slots = {
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34
        };
        if (suspects.isEmpty()) {
            inv.setItem(22, makeBtn(Material.EMERALD, "<#00FF5A><bold>✔ All Clear!</bold></#00FF5A>",
                    List.of("<gray>No online players currently have violations.</gray>"), true));
        } else {
            for (int i = 0; i < suspects.size() && i < slots.length; i++) {
                Player s = suspects.get(i);
                PlayerPhysicsState st = plugin.getState(s.getUniqueId());
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                SkullMeta meta = (SkullMeta) head.getItemMeta();
                meta.setOwningPlayer(s);
                meta.displayName(TextUtil.mm("<red><bold>" + TextUtil.escape(s.getName()) + "</bold></red> <dark_gray>(" + s.getPing() + "ms)</dark_gray>"));
                List<Component> lore = new ArrayList<>();
                lore.add(TextUtil.mm("<dark_gray>▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬</dark_gray>"));
                for (CheckType t : CheckType.values()) {
                    double v = st.getVl(t);
                    if (v > 0.0) {
                        lore.add(TextUtil.mm("<gray>• <gold>" + t.getDisplayName() + ":</gold> <red>"
                                + String.format(Locale.ROOT, "%.1f", v) + "/" + (int) plugin.getViolationEngine().getCheckConfig(t).maxVl + "</red></gray>"));
                    }
                }
                lore.add(Component.empty());
                lore.add(TextUtil.mm("<green>• Left-Click:</green> <white>Teleport to player</white>"));
                lore.add(TextUtil.mm("<yellow>• Right-Click:</yellow> <white>Reset player VLs</white>"));
                meta.lore(lore);
                head.setItemMeta(meta);
                inv.setItem(slots[i], head);
                h.slotToUuid.put(slots[i], s.getUniqueId());
            }
        }

        inv.setItem(49, makeBtn(Material.ARROW, "<gray>◀ Back to Control Panel</gray>", List.of(), false));
        p.openInventory(inv);
    }

    // -------------------------------------------------------------------------
    // Click Handling
    // -------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        InventoryHolder holder = e.getView().getTopInventory().getHolder();
        if (!(holder instanceof MainHolder) && !(holder instanceof ChecksHolder) && !(holder instanceof SuspectsHolder)) {
            return;
        }
        e.setCancelled(true);
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= e.getView().getTopInventory().getSize()) return;

        ViolationEngine ve = plugin.getViolationEngine();

        if (holder instanceof MainHolder) {
            if (raw == 11) {
                ve.setEnforcementEnabled(!ve.isEnforcementEnabled());
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.3f);
                openMainMenu(p);
            } else if (raw == 13) {
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.2f);
                openChecksMenu(p);
            } else if (raw == 15) {
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.2f);
                openSuspectsMenu(p);
            } else if (raw == 29) {
                ve.toggleAlerts(p.getUniqueId());
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.2f);
                openMainMenu(p);
            } else if (raw == 31) {
                PlayerPhysicsState st = plugin.getState(p.getUniqueId());
                st.testMode = !st.testMode;
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.3f);
                openMainMenu(p);
            } else if (raw == 33) {
                boolean next = !plugin.getConfig().getBoolean("settings.bypass-permission-enabled", false);
                plugin.getConfig().set("settings.bypass-permission-enabled", next);
                plugin.saveConfig();
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.1f);
                openMainMenu(p);
            } else if (raw == 40) {
                p.closeInventory();
            }
            return;
        }

        if (holder instanceof ChecksHolder ch) {
            if (raw == 49) { openMainMenu(p); return; }
            CheckType type = ch.slotToCheck.get(raw);
            if (type == null) return;
            CheckConfig cc = ve.getCheckConfig(type);
            ClickType click = e.getClick();
            if (click == ClickType.SHIFT_LEFT) {
                cc.maxVl = Math.min(30.0, cc.maxVl + 1.0);
            } else if (click == ClickType.SHIFT_RIGHT) {
                cc.maxVl = Math.max(4.0, cc.maxVl - 1.0);
                cc.hardVl = Math.min(cc.hardVl, cc.maxVl - 1.0);
            } else if (click.isRightClick()) {
                cc.setback = !cc.setback;
            } else {
                cc.enabled = !cc.enabled;
            }
            ve.saveCheckConfig(type);
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.8f, 1.3f);
            openChecksMenu(p);
            return;
        }

        if (holder instanceof SuspectsHolder sh) {
            if (raw == 49) { openMainMenu(p); return; }
            UUID targetUuid = sh.slotToUuid.get(raw);
            if (targetUuid == null) return;
            Player target = Bukkit.getPlayer(targetUuid);
            if (target == null || !target.isOnline()) {
                openSuspectsMenu(p);
                return;
            }
            if (e.getClick().isRightClick()) {
                plugin.getState(targetUuid).resetAllVls();
                p.sendMessage(TextUtil.mm(plugin.getPrefix() + "<#00FF5A>Reset all VLs for <white>" + target.getName() + "</white>.</#00FF5A>"));
                openSuspectsMenu(p);
            } else {
                p.closeInventory();
                p.teleport(target.getLocation());
                p.sendMessage(TextUtil.mm(plugin.getPrefix() + "<aqua>Teleported to <white>" + target.getName() + "</white>.</aqua>"));
            }
        }
    }

    private static void fillFrame(Inventory inv, int rows) {
        int size = rows * 9;
        ItemStack dark = pane(Material.BLACK_STAINED_GLASS_PANE);
        ItemStack accent = pane(Material.RED_STAINED_GLASS_PANE);
        ItemStack corner = pane(Material.YELLOW_STAINED_GLASS_PANE);
        for (int i = 0; i < size; i++) {
            int r = i / 9, c = i % 9;
            if (r == 0 || r == rows - 1 || c == 0 || c == 8) {
                boolean isCorner = (r == 0 || r == rows - 1) && (c == 0 || c == 8);
                boolean isAccent = (r == 0 || r == rows - 1) && (c == 1 || c == 7);
                inv.setItem(i, isCorner ? corner : (isAccent ? accent : dark));
            }
        }
    }

    private static ItemStack pane(Material m) {
        ItemStack is = new ItemStack(m);
        ItemMeta meta = is.getItemMeta();
        meta.displayName(Component.text(" "));
        is.setItemMeta(meta);
        return is;
    }

    private static ItemStack makeBtn(Material mat, String nameMm, List<String> loreMm, boolean glow) {
        ItemStack is = new ItemStack(mat);
        ItemMeta meta = is.getItemMeta();
        meta.displayName(TextUtil.mm(nameMm));
        if (loreMm != null && !loreMm.isEmpty()) {
            List<Component> lore = new ArrayList<>(loreMm.size());
            for (String s : loreMm) lore.add(s.isEmpty() ? Component.empty() : TextUtil.mm(s));
            meta.lore(lore);
        }
        if (glow) meta.addEnchant(Enchantment.LUCK, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_POTION_EFFECTS);
        is.setItemMeta(meta);
        return is;
    }

    private static final class MainHolder implements InventoryHolder {
        private Inventory inv;
        void setInventory(Inventory inv) { this.inv = inv; }
        @Override public Inventory getInventory() { return inv; }
    }

    private static final class ChecksHolder implements InventoryHolder {
        private Inventory inv;
        final Map<Integer, CheckType> slotToCheck = new HashMap<>();
        void setInventory(Inventory inv) { this.inv = inv; }
        @Override public Inventory getInventory() { return inv; }
    }

    private static final class SuspectsHolder implements InventoryHolder {
        private Inventory inv;
        final Map<Integer, UUID> slotToUuid = new HashMap<>();
        void setInventory(Inventory inv) { this.inv = inv; }
        @Override public Inventory getInventory() { return inv; }
    }
}
