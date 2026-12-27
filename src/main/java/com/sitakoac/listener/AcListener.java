package com.sitakoac.listener;

import com.sitakoac.SitakoAntiCheatPlugin;
import com.sitakoac.engine.PlayerPhysicsState;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.event.player.PlayerVelocityEvent;
import org.bukkit.util.Vector;

/**
 * Feeds movement, combat, world, and server-plugin ability/grace events into SitakoAntiCheat.
 */
public final class AcListener implements Listener {

    private final SitakoAntiCheatPlugin plugin;

    public AcListener(SitakoAntiCheatPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        PlayerPhysicsState st = plugin.getState(e.getPlayer().getUniqueId());
        st.joinTimeMs = System.currentTimeMillis();
        st.lastSafeGround = e.getPlayer().getLocation().clone();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.removeState(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        PlayerPhysicsState st = plugin.getState(e.getPlayer().getUniqueId());
        st.teleportGraceUntilMs = System.currentTimeMillis() + 2000L;
        st.airTicks = 0;
        st.serverFallDistance = 0.0;
        if (e.getTo() != null) st.lastSafeGround = e.getTo().clone();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent e) {
        PlayerPhysicsState st = plugin.getState(e.getPlayer().getUniqueId());
        st.teleportGraceUntilMs = System.currentTimeMillis() + 2500L;
        st.airTicks = 0;
        st.serverFallDistance = 0.0;
        st.lastSafeGround = e.getPlayer().getLocation().clone();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        PlayerPhysicsState st = plugin.getState(e.getPlayer().getUniqueId());
        st.teleportGraceUntilMs = System.currentTimeMillis() + 2500L;
        st.airTicks = 0;
        st.serverFallDistance = 0.0;
        st.lastSafeGround = e.getRespawnLocation().clone();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onToggleFlight(PlayerToggleFlightEvent e) {
        PlayerPhysicsState st = plugin.getState(e.getPlayer().getUniqueId());
        // 3.5-second landing grace after turning /fly OFF so falling never triggers Fly/NoFall!
        st.flightGraceUntilMs = System.currentTimeMillis() + 3500L;
        st.serverFallDistance = 0.0;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onToggleGlide(EntityToggleGlideEvent e) {
        if (e.getEntity() instanceof Player p) {
            PlayerPhysicsState st = plugin.getState(p.getUniqueId());
            st.glideGraceUntilMs = System.currentTimeMillis() + 2500L;
            st.serverFallDistance = 0.0;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRiptide(PlayerRiptideEvent e) {
        PlayerPhysicsState st = plugin.getState(e.getPlayer().getUniqueId());
        st.glideGraceUntilMs = System.currentTimeMillis() + 3500L;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent e) {
        Player p = e.getPlayer();
        PlayerPhysicsState st = plugin.getState(p.getUniqueId());
        Vector v = e.getVelocity();
        double horiz = Math.hypot(v.getX(), v.getZ());
        double vert = Math.abs(v.getY());
        long durationMs = Math.min(4000L, Math.max(1200L, (long) ((horiz + vert) * 900.0) + p.getPing() + 600L));
        st.velocityGraceUntilMs = Math.max(st.velocityGraceUntilMs, System.currentTimeMillis() + durationMs);
        st.grantedVelHoriz = Math.max(st.grantedVelHoriz, horiz);
        st.grantedVelVert = Math.max(st.grantedVelVert, vert);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        PlayerPhysicsState st = plugin.getState(p.getUniqueId());
        plugin.getMovementChecks().handleMove(e, p, st);
        if (!e.isCancelled() && e.getTo() != null) {
            plugin.getCombatChecks().handleCombatRotation(p, st);
            plugin.getWorldChecks().handleMoveSafeWalk(p, st, e.getTo());
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamageByEntity(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player attacker) {
            PlayerPhysicsState aState = plugin.getState(attacker.getUniqueId());
            PlayerPhysicsState tState = (e.getEntity() instanceof Player tp)
                    ? plugin.getState(tp.getUniqueId()) : null;
            plugin.getCombatChecks().handleAttack(e, attacker, aState, e.getEntity(), tState);
        }
        if (e.getEntity() instanceof Player victim) {
            PlayerPhysicsState vState = plugin.getState(victim.getUniqueId());
            vState.damageGraceUntilMs = System.currentTimeMillis() + 1200L;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onArmSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() == PlayerAnimationType.ARM_SWING) {
            Player p = e.getPlayer();
            plugin.getCombatChecks().handleSwing(p, plugin.getState(p.getUniqueId()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            PlayerPhysicsState st = plugin.getState(e.getPlayer().getUniqueId());
            st.lastDigActionMs = System.currentTimeMillis();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockDamage(BlockDamageEvent e) {
        PlayerPhysicsState st = plugin.getState(e.getPlayer().getUniqueId());
        st.lastDigActionMs = System.currentTimeMillis();
        st.blockBreakStartMs = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        plugin.getWorldChecks().handleBlockPlace(e, p, plugin.getState(p.getUniqueId()));
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        plugin.getWorldChecks().handleBlockBreak(e, p, plugin.getState(p.getUniqueId()));
    }
}
