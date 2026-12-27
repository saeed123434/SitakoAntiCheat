package com.sitakoac.engine;

import com.sitakoac.SitakoAntiCheatPlugin;
import com.sitakoac.database.AcDatabase;
import com.sitakoac.model.CheckType;
import com.sitakoac.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Progressive 3-Stage Enforcement Engine:
 * - Stage 1 (softVl .. hardVl-1): Soft detection + staff alert + light correction
 * - Stage 2 (hardVl .. maxVl-1): Hard rubberband setback lock / hard combat hit cancellation + warning
 * - Stage 3 (>= maxVl): Automatic kick (or configured punishment command) + SQLite audit record
 */
public final class ViolationEngine {

    public enum Stage {
        NONE,
        SOFT_DETECT,
        HARD_SETBACK,
        PUNISH_KICK
    }

    public static final class CheckConfig {
        public boolean enabled;
        public boolean setback;
        public double softVl;
        public double hardVl;
        public double maxVl;

        public CheckConfig(boolean enabled, boolean setback, double softVl, double hardVl, double maxVl) {
            this.enabled = enabled;
            this.setback = setback;
            this.softVl = softVl;
            this.hardVl = hardVl;
            this.maxVl = maxVl;
        }
    }

    public record FlagResult(Stage stage, double newVl, double maxVl, boolean shouldCancel) {}

    private final SitakoAntiCheatPlugin plugin;
    private final AcDatabase db;
    private final Map<CheckType, CheckConfig> checkConfigs = new EnumMap<>(CheckType.class);
    private final Set<UUID> alertsDisabled = ConcurrentHashMap.newKeySet();
    private volatile boolean enforcementEnabled = true;

    public ViolationEngine(SitakoAntiCheatPlugin plugin, AcDatabase db) {
        this.plugin = plugin;
        this.db = db;
        loadDefaults();
        if (plugin != null) loadFromConfig(plugin.getConfig());
    }

    private void loadDefaults() {
        for (CheckType type : CheckType.values()) {
            checkConfigs.put(type, new CheckConfig(
                    true, true, type.getDefaultSoftVl(), type.getDefaultHardVl(), type.getDefaultMaxVl()));
        }
    }

    public void loadFromConfig(FileConfiguration cfg) {
        this.enforcementEnabled = cfg.getBoolean("settings.enforcement-enabled", true);
        for (CheckType type : CheckType.values()) {
            String base = "checks." + type.name();
            checkConfigs.put(type, new CheckConfig(
                    cfg.getBoolean(base + ".enabled", true),
                    cfg.getBoolean(base + ".setback", true),
                    cfg.getDouble(base + ".soft-vl", type.getDefaultSoftVl()),
                    cfg.getDouble(base + ".hard-vl", type.getDefaultHardVl()),
                    cfg.getDouble(base + ".max-vl", type.getDefaultMaxVl())
            ));
        }
    }

    public void saveCheckConfig(CheckType type) {
        if (plugin == null) return;
        CheckConfig cc = getCheckConfig(type);
        String base = "checks." + type.name();
        plugin.getConfig().set(base + ".enabled", cc.enabled);
        plugin.getConfig().set(base + ".setback", cc.setback);
        plugin.getConfig().set(base + ".soft-vl", cc.softVl);
        plugin.getConfig().set(base + ".hard-vl", cc.hardVl);
        plugin.getConfig().set(base + ".max-vl", cc.maxVl);
        plugin.saveConfig();
    }

    public CheckConfig getCheckConfig(CheckType type) {
        return checkConfigs.computeIfAbsent(type, t ->
                new CheckConfig(true, true, t.getDefaultSoftVl(), t.getDefaultHardVl(), t.getDefaultMaxVl()));
    }

    public boolean isCheckEnabled(CheckType type) {
        return getCheckConfig(type).enabled;
    }

    public boolean isEnforcementEnabled() { return enforcementEnabled; }

    public void setEnforcementEnabled(boolean enabled) {
        this.enforcementEnabled = enabled;
        if (plugin != null) {
            plugin.getConfig().set("settings.enforcement-enabled", enabled);
            plugin.saveConfig();
        }
    }

    public boolean toggleAlerts(UUID staffUuid) {
        if (alertsDisabled.remove(staffUuid)) return true; // Alerts now ON
        alertsDisabled.add(staffUuid);
        return false; // Alerts now OFF
    }

    public boolean hasAlertsEnabled(UUID staffUuid) {
        return !alertsDisabled.contains(staffUuid);
    }

    /**
     * Pure deterministic stage resolver (unit-testable without Bukkit!).
     */
    public Stage evaluateStage(CheckType type, double vl) {
        CheckConfig cc = getCheckConfig(type);
        if (vl >= cc.maxVl) return Stage.PUNISH_KICK;
        if (vl >= cc.hardVl) return Stage.HARD_SETBACK;
        if (vl >= cc.softVl) return Stage.SOFT_DETECT;
        return Stage.NONE;
    }

    /**
     * Pure VL escalation without Bukkit side effects (for unit tests).
     */
    public FlagResult escalatePure(PlayerPhysicsState state, CheckType type, double vlGain) {
        CheckConfig cc = getCheckConfig(type);
        if (!cc.enabled) return new FlagResult(Stage.NONE, state.getVl(type), cc.maxVl, false);
        double nextVl = state.addVl(type, vlGain, cc.maxVl);
        Stage stage = evaluateStage(type, nextVl);
        boolean shouldCancel = enforcementEnabled && cc.setback && stage != Stage.NONE;
        return new FlagResult(stage, nextVl, cc.maxVl, shouldCancel);
    }

    /**
     * Full live flag handler: escalates VL, enforces Soft/Hard setback or 10/10 Kick,
     * broadcasts clickable staff alert, and logs to SQLite.
     */
    public FlagResult flag(Player player, PlayerPhysicsState state, CheckType type, double vlGain, String details) {
        FlagResult res = escalatePure(state, type, vlGain);
        if (res.stage() == Stage.NONE && res.newVl() < 1.0) {
            return res;
        }
        CheckConfig cc = getCheckConfig(type);
        int ping = Math.max(0, player.getPing());
        double tps = Bukkit.getTPS().length > 0 ? Math.min(20.0, Bukkit.getTPS()[0]) : 20.0;
        boolean punished = enforcementEnabled && res.stage() == Stage.PUNISH_KICK;

        // Async SQLite audit log
        if (db != null) {
            UUID u = player.getUniqueId();
            String name = player.getName();
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () ->
                    db.logViolation(u, name, type.getDisplayName(), res.newVl(), res.maxVl(), ping, tps, punished, details));
        }

        // Staff alert (rate-limited except on Stage 2/3 transitions)
        if (punished || res.stage() == Stage.HARD_SETBACK || state.canAlertNow(type, 1200L)) {
            broadcastStaffAlert(player, type, res, ping, tps, details);
        }

        if (!enforcementEnabled) {
            return new FlagResult(res.stage(), res.newVl(), res.maxVl(), false);
        }

        // Stage 2: HARD SETBACK LOCK (5/10 -> 9/10)
        if (res.stage() == Stage.HARD_SETBACK && cc.setback) {
            if (type.getCategory() == CheckType.Category.MOVEMENT) {
                applyHardMovementSetback(player, state);
            }
            String warnTpl = plugin.getConfig().getString("messages.player-hard-warning",
                    "<red>⚠</red> <gray>Suspicious movement/combat detected (<yellow>{check}</yellow> <gold>{vl}/{max_vl}</gold>).</gray>");
            String rendered = warnTpl
                    .replace("{check}", type.getDisplayName())
                    .replace("{vl}", String.format(Locale.ROOT, "%.0f", res.newVl()))
                    .replace("{max_vl}", String.format(Locale.ROOT, "%.0f", res.maxVl()));
            player.sendActionBar(TextUtil.mm(rendered));
        }
        // Stage 1: SOFT SETBACK (1/10 -> 4/10)
        else if (res.stage() == Stage.SOFT_DETECT && cc.setback && type.getCategory() == CheckType.Category.MOVEMENT) {
            applySoftMovementSetback(player, state);
        }
        // Stage 3: AUTOMATIC KICK AT 10/10
        else if (res.stage() == Stage.PUNISH_KICK) {
            executePunishment(player, state, type, res);
        }

        return res;
    }

    private void applySoftMovementSetback(Player player, PlayerPhysicsState state) {
        Location safe = state.lastSafeGround;
        if (safe == null || safe.getWorld() == null || !safe.getWorld().equals(player.getWorld())) return;
        Location tp = safe.clone();
        tp.setYaw(player.getLocation().getYaw());
        tp.setPitch(player.getLocation().getPitch());
        player.setVelocity(new Vector(0, -0.08, 0));
        state.teleportGraceUntilMs = System.currentTimeMillis() + 250L;
        player.teleport(tp);
    }

    private void applyHardMovementSetback(Player player, PlayerPhysicsState state) {
        Location safe = state.lastSafeGround;
        if (safe == null || safe.getWorld() == null || !safe.getWorld().equals(player.getWorld())) return;
        Location tp = safe.clone();
        tp.setYaw(player.getLocation().getYaw());
        tp.setPitch(player.getLocation().getPitch());
        state.setbackAnchor = tp.clone();
        state.setbackLockUntilMs = System.currentTimeMillis() + 650L; // Stronger clamp on 5/10+!
        state.teleportGraceUntilMs = System.currentTimeMillis() + 200L;
        state.airTicks = 0;
        state.serverFallDistance = 0.0;
        player.setVelocity(new Vector(0, -0.20, 0));
        player.setFallDistance(0f);
        player.teleport(tp);
        player.playSound(tp, Sound.ENTITY_ENDERMAN_TELEPORT, 0.45f, 0.6f);
    }

    private void executePunishment(Player player, PlayerPhysicsState state, CheckType type, FlagResult res) {
        state.resetAllVls();
        String customCmd = plugin.getConfig().getString("settings.custom-punish-command", "").trim();
        String vlStr = String.format(Locale.ROOT, "%.0f", res.newVl());
        String maxStr = String.format(Locale.ROOT, "%.0f", res.maxVl());

        if (!customCmd.isEmpty()) {
            String cmd = customCmd
                    .replace("{player}", player.getName())
                    .replace("{check}", type.getDisplayName())
                    .replace("{vl}", vlStr)
                    .replace("{max_vl}", maxStr);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.startsWith("/") ? cmd.substring(1) : cmd);
        } else {
            String kickTpl = plugin.getConfig().getString("settings.kick-message",
                    "<red><bold>SitakoAntiCheat</bold></red><newline><gray>Unfair Advantage: <red>{check}</red> ({vl}/{max_vl})</gray>");
            Component kickComp = TextUtil.mm(kickTpl
                    .replace("{player}", TextUtil.escape(player.getName()))
                    .replace("{check}", TextUtil.escape(type.getDisplayName()))
                    .replace("{vl}", vlStr)
                    .replace("{max_vl}", maxStr));
            player.kick(kickComp);
        }

        String prefix = plugin.getPrefix();
        Component bcast = TextUtil.mm(prefix + "<red><bold>⚡ KICKED</bold></red> <white>"
                + TextUtil.escape(player.getName()) + "</white> <gray>for</gray> <gold>"
                + TextUtil.escape(type.getDisplayName()) + "</gold> <red>(" + vlStr + "/" + maxStr + ")</red>");
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("sitakoac.alerts") && hasAlertsEnabled(staff.getUniqueId())) {
                staff.sendMessage(bcast);
            }
        }
        Bukkit.getConsoleSender().sendMessage(bcast);
    }

    private void broadcastStaffAlert(Player suspect, CheckType type, FlagResult res, int ping, double tps, String details) {
        String prefix = plugin != null ? plugin.getPrefix() : "";
        String stageBadge = switch (res.stage()) {
            case PUNISH_KICK -> "<dark_red><bold>[KICK]</bold></dark_red>";
            case HARD_SETBACK -> "<red><bold>[HARD SETBACK]</bold></red>";
            case SOFT_DETECT -> "<gold>[DETECT]</gold>";
            default -> "<gray>[INFO]</gray>";
        };
        String vlFmt = String.format(Locale.ROOT, "%.1f/%.0f", res.newVl(), res.maxVl());
        String base = prefix + "<white>" + TextUtil.escape(suspect.getName()) + "</white> <gray>failed</gray> "
                + "<#FFD700>" + TextUtil.escape(type.getDisplayName()) + "</#FFD700> "
                + stageBadge + " <red>(" + vlFmt + ")</red> <dark_gray>[" + ping + "ms]</dark_gray>";

        String hover = "<gradient:#FF2E4D:#FFD700><bold>" + TextUtil.escape(type.getDisplayName()) + "</bold></gradient>"
                + "<newline><gray>Player:</gray> <white>" + TextUtil.escape(suspect.getName()) + "</white>"
                + "<newline><gray>VL:</gray> <gold>" + vlFmt + "</gold>  <gray>Ping:</gray> <aqua>" + ping + "ms</aqua>  <gray>TPS:</gray> <green>" + String.format(Locale.ROOT, "%.1f", tps) + "</green>"
                + "<newline><gray>Details:</gray> <yellow>" + TextUtil.escape(details) + "</yellow>"
                + "<newline><newline><#00FF5A>» Click to teleport to " + TextUtil.escape(suspect.getName()) + "</#00FF5A>";

        Component msg = TextUtil.mm(base)
                .hoverEvent(HoverEvent.showText(TextUtil.mm(hover)))
                .clickEvent(ClickEvent.runCommand("/tp " + suspect.getName()));

        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (staff.hasPermission("sitakoac.alerts") && hasAlertsEnabled(staff.getUniqueId())) {
                staff.sendMessage(msg);
            }
        }
    }
}
