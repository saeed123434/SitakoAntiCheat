package com.sitakoac.command;

import com.sitakoac.SitakoAntiCheatPlugin;
import com.sitakoac.database.AcDatabase;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.model.CheckType;
import com.sitakoac.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Handles {@code /ac} (aliases {@code /sitakoac}, {@code /anticheat}, {@code /sac}).
 */
public final class AcCommand implements CommandExecutor, TabCompleter {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("MM/dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private final SitakoAntiCheatPlugin plugin;

    public AcCommand(SitakoAntiCheatPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || args[0].equalsIgnoreCase("gui")) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("Usage from console: /ac reload | /ac logs <player> [page]");
                return true;
            }
            if (!p.hasPermission("sitakoac.admin")) {
                // Non-admin staff with sitakoac.alerts can still toggle alerts directly
                if (p.hasPermission("sitakoac.alerts")) {
                    boolean on = plugin.getViolationEngine().toggleAlerts(p.getUniqueId());
                    p.sendMessage(TextUtil.mm(plugin.getPrefix() + (on
                            ? "<#00FF5A>✔ SitakoAC Alerts ENABLED.</#00FF5A>"
                            : "<yellow>✖ SitakoAC Alerts DISABLED.</yellow>")));
                } else {
                    p.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>No permission.</red>"));
                }
                return true;
            }
            plugin.getGuiManager().openMainMenu(p);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "alerts" -> {
                if (!(sender instanceof Player p) || !p.hasPermission("sitakoac.alerts")) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>No permission.</red>"));
                    return true;
                }
                boolean on = plugin.getViolationEngine().toggleAlerts(p.getUniqueId());
                p.sendMessage(TextUtil.mm(plugin.getPrefix() + (on
                        ? "<#00FF5A>✔ SitakoAC live alerts ENABLED.</#00FF5A>"
                        : "<yellow>✖ SitakoAC live alerts DISABLED.</yellow>")));
            }
            case "profile" -> {
                if (!sender.hasPermission("sitakoac.profile") && !sender.hasPermission("sitakoac.admin")) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>No permission.</red>"));
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>Usage: /ac profile <player></yellow>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>Player must be online.</red>"));
                    return true;
                }
                PlayerPhysicsState st = plugin.getState(target.getUniqueId());
                int kicks = plugin.getDatabase().countKicks(target.getUniqueId());
                sender.sendMessage(TextUtil.mm("<dark_gray>━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━</dark_gray>"));
                sender.sendMessage(TextUtil.mm("<gradient:#FF2E4D:#FFD700><bold>SitakoAC Profile:</bold></gradient> <white>"
                        + TextUtil.escape(target.getName()) + "</white> <gray>(Ping: <aqua>" + target.getPing()
                        + "ms</aqua> | Total Kicks: <red>" + kicks + "</red>)</gray>"));
                boolean any = false;
                for (CheckType t : CheckType.values()) {
                    double v = st.getVl(t);
                    if (v > 0.0) {
                        any = true;
                        int max = (int) plugin.getViolationEngine().getCheckConfig(t).maxVl;
                        sender.sendMessage(TextUtil.mm("<gray>• <gold>" + t.getDisplayName() + ":</gold> <red>"
                                + String.format(Locale.ROOT, "%.1f", v) + "/" + max + "</red></gray>"));
                    }
                }
                if (!any) sender.sendMessage(TextUtil.mm("<#00FF5A>✔ Clean — 0 active violations.</#00FF5A>"));
                sender.sendMessage(TextUtil.mm("<dark_gray>━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━</dark_gray>"));
            }
            case "logs" -> {
                if (!sender.hasPermission("sitakoac.profile") && !sender.hasPermission("sitakoac.admin")) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>No permission.</red>"));
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>Usage: /ac logs <player> [page]</yellow>"));
                    return true;
                }
                int page = 1;
                if (args.length >= 3) {
                    try { page = Math.max(1, Integer.parseInt(args[2])); } catch (NumberFormatException ignored) {}
                }
                List<AcDatabase.ViolationLogRow> rows = plugin.getDatabase().queryLogs(args[1], page, 8);
                sender.sendMessage(TextUtil.mm("<dark_gray>━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━</dark_gray>"));
                sender.sendMessage(TextUtil.mm("<gradient:#FF2E4D:#FFD700><bold>SitakoAC Logs:</bold></gradient> <white>"
                        + TextUtil.escape(args[1]) + "</white> <gray>(Page " + page + ")</gray>"));
                if (rows.isEmpty()) {
                    sender.sendMessage(TextUtil.mm("<gray>No violation logs found.</gray>"));
                } else {
                    for (AcDatabase.ViolationLogRow r : rows) {
                        String ts = TIME_FMT.format(Instant.ofEpochMilli(r.createdAt()));
                        String badge = r.punished() ? "<dark_red>[KICK]</dark_red> " : "";
                        sender.sendMessage(TextUtil.mm("<dark_gray>[" + ts + "]</dark_gray> " + badge
                                + "<gold>" + TextUtil.escape(r.checkName()) + "</gold> <red>("
                                + String.format(Locale.ROOT, "%.1f/%.0f", r.vl(), r.maxVl()) + ")</red> <gray>"
                                + TextUtil.escape(r.details()) + " [" + r.ping() + "ms]</gray>"));
                    }
                }
                sender.sendMessage(TextUtil.mm("<dark_gray>━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━</dark_gray>"));
            }
            case "reset" -> {
                if (!sender.hasPermission("sitakoac.admin")) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>No permission.</red>"));
                    return true;
                }
                if (args.length < 2) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<yellow>Usage: /ac reset <player></yellow>"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>Player must be online.</red>"));
                    return true;
                }
                plugin.getState(target.getUniqueId()).resetAllVls();
                sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<#00FF5A>✔ Reset all VLs for <white>" + target.getName() + "</white>.</#00FF5A>"));
            }
            case "testmode" -> {
                if (!(sender instanceof Player p) || !p.hasPermission("sitakoac.admin")) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>No permission.</red>"));
                    return true;
                }
                PlayerPhysicsState st = plugin.getState(p.getUniqueId());
                st.testMode = !st.testMode;
                p.sendMessage(TextUtil.mm(plugin.getPrefix() + (st.testMode
                        ? "<#FFD700>🧪 Self-Test Mode ON — SitakoAC will now test detections on you!</#FFD700>"
                        : "<gray>🧪 Self-Test Mode OFF.</gray>")));
            }
            case "reload" -> {
                if (!sender.hasPermission("sitakoac.admin")) {
                    sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<red>No permission.</red>"));
                    return true;
                }
                plugin.reloadConfig();
                plugin.getViolationEngine().loadFromConfig(plugin.getConfig());
                sender.sendMessage(TextUtil.mm(plugin.getPrefix() + "<#00FF5A>✔ Reloaded SitakoAntiCheat config!</#00FF5A>"));
            }
            default -> sender.sendMessage(TextUtil.mm(plugin.getPrefix()
                    + "<yellow>Usage: /ac [gui | alerts | profile <player> | logs <player> [page] | reset <player> | testmode | reload]</yellow>"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> subs = new ArrayList<>(List.of("alerts", "profile", "logs"));
            if (sender.hasPermission("sitakoac.admin")) {
                subs.addAll(List.of("gui", "reset", "testmode", "reload"));
            }
            String low = args[0].toLowerCase(Locale.ROOT);
            return subs.stream().filter(s -> s.startsWith(low)).toList();
        }
        if (args.length == 2 && List.of("profile", "logs", "reset").contains(args[0].toLowerCase(Locale.ROOT))) {
            String low = args[1].toLowerCase(Locale.ROOT);
            return Bukkit.getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(low))
                    .toList();
        }
        return List.of();
    }
}
