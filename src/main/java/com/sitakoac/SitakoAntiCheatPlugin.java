package com.sitakoac;

import com.sitakoac.checks.CombatChecks;
import com.sitakoac.checks.MovementChecks;
import com.sitakoac.checks.WorldChecks;
import com.sitakoac.command.AcCommand;
import com.sitakoac.database.AcDatabase;
import com.sitakoac.engine.ExemptionManager;
import com.sitakoac.engine.PlayerPhysicsState;
import com.sitakoac.engine.ViolationEngine;
import com.sitakoac.gui.AcGuiManager;
import com.sitakoac.listener.AcListener;
import com.sitakoac.model.CheckType;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * SitakoAntiCheat main entrypoint (Paper 1.20.1 / Java 17).
 */
public final class SitakoAntiCheatPlugin extends JavaPlugin {

    private AcDatabase db;
    private ExemptionManager exemptionManager;
    private ViolationEngine violationEngine;
    private MovementChecks movementChecks;
    private CombatChecks combatChecks;
    private WorldChecks worldChecks;
    private AcGuiManager guiManager;
    private BukkitTask decayTask;

    private final Map<UUID, PlayerPhysicsState> states = new ConcurrentHashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        db = new AcDatabase(new File(getDataFolder(), "sitakoac.db"), getLogger());
        try {
            db.init();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Failed initializing sitakoac.db! Disabling SitakoAntiCheat.", e);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        exemptionManager = new ExemptionManager(this);
        violationEngine = new ViolationEngine(this, db);
        movementChecks = new MovementChecks(exemptionManager, violationEngine);
        combatChecks = new CombatChecks(exemptionManager, violationEngine);
        worldChecks = new WorldChecks(exemptionManager, violationEngine);
        guiManager = new AcGuiManager(this);

        Bukkit.getPluginManager().registerEvents(new AcListener(this), this);
        Bukkit.getPluginManager().registerEvents(guiManager, this);

        PluginCommand acCmd = getCommand("ac");
        if (acCmd != null) {
            AcCommand exec = new AcCommand(this);
            acCmd.setExecutor(exec);
            acCmd.setTabCompleter(exec);
        }

        // Smooth VL decay every 10 seconds (200 ticks)
        decayTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            double decay = Math.max(0.05, getConfig().getDouble("settings.vl-decay-per-10s", 0.5));
            for (PlayerPhysicsState st : states.values()) {
                st.decayAll(decay);
            }
        }, 200L, 200L);

        getLogger().info("SitakoAntiCheat v" + getDescription().getVersion()
                + " enabled (" + CheckType.values().length + " checks | 3-stage escalation)!");
    }

    @Override
    public void onDisable() {
        if (decayTask != null) {
            decayTask.cancel();
            decayTask = null;
        }
        states.clear();
        if (db != null) {
            db.close();
        }
    }

    public PlayerPhysicsState getState(UUID uuid) {
        return states.computeIfAbsent(uuid, PlayerPhysicsState::new);
    }

    public void removeState(UUID uuid) {
        states.remove(uuid);
    }

    public String getPrefix() {
        return getConfig().getString("messages.prefix",
                "<dark_gray>[<gradient:#FF2E4D:#FFD700><bold>SitakoAC</bold></gradient>]</dark_gray> ");
    }

    public AcDatabase getDatabase() { return db; }
    public ExemptionManager getExemptionManager() { return exemptionManager; }
    public ViolationEngine getViolationEngine() { return violationEngine; }
    public MovementChecks getMovementChecks() { return movementChecks; }
    public CombatChecks getCombatChecks() { return combatChecks; }
    public WorldChecks getWorldChecks() { return worldChecks; }
    public AcGuiManager getGuiManager() { return guiManager; }
}
