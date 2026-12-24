package club.sitmc.sitParkourWarrior.listener;

import club.sitmc.sitParkourWarrior.config.PkwWorldManager;
import club.sitmc.sitParkourWarrior.course.CourseLayoutAnalyzer;
import club.sitmc.sitParkourWarrior.map.CourseLinker;
import club.sitmc.sitParkourWarrior.map.Deployment;
import club.sitmc.sitParkourWarrior.map.MapManager;
import club.sitmc.sitParkourWarrior.map.NodeType;
import club.sitmc.sitParkourWarrior.map.ParkourMap;
import club.sitmc.sitParkourWarrior.pkws.PkwsRaceManager;
import club.sitmc.sitParkourWarrior.session.ParkourSession;
import club.sitmc.sitParkourWarrior.session.RunProgress;
import club.sitmc.sitParkourWarrior.session.SessionManager;
import club.sitmc.sitParkourWarrior.util.ItemUtil;
import club.sitmc.sitParkourWarrior.util.Msg;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Handles right-click on PKW interactive items.
 */
public class PkwItemInteractListener implements Listener {

    private final SessionManager sessionManager;
    private final MapManager mapManager;
    private final PkwWorldManager pkwWorldManager;
    private final CourseLayoutAnalyzer courseLayoutAnalyzer;
    private final PkwsRaceManager pkwsRaceManager;

    public PkwItemInteractListener(SessionManager sessionManager, MapManager mapManager,
                                   PkwWorldManager pkwWorldManager, CourseLayoutAnalyzer courseLayoutAnalyzer,
                                   PkwsRaceManager pkwsRaceManager) {
        this.sessionManager = sessionManager;
        this.mapManager = mapManager;
        this.pkwWorldManager = pkwWorldManager;
        this.courseLayoutAnalyzer = courseLayoutAnalyzer;
        this.pkwsRaceManager = pkwsRaceManager;
    }

    /** Window in which a second right-click on the quit item confirms the abandon. */
    private static final long QUIT_CONFIRM_WINDOW_MILLIS = 5000L;

    /** First right-click of a pending quit confirmation, keyed by player. */
    private final Map<UUID, PendingQuitConfirm> pendingQuitConfirms = new HashMap<>();

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player player = event.getPlayer();
        if (pkwWorldManager.isPkwsWorld(player.getWorld())) {
            ItemStack item = event.getItem();
            if (item != null && ItemUtil.isSettlementItem(item)) {
                event.setCancelled(true);
                pkwsRaceManager.settleByItem(player);
            } else if (item != null && ItemUtil.isQuitItem(item)) {
                event.setCancelled(true);
                pkwsRaceManager.requestAbandonByItem(player);
            }
            return;
        }
        if (!pkwWorldManager.isPkwWorld(player.getWorld())) return;

        ItemStack item = event.getItem();
        if (item == null) return;

        if (ItemUtil.isForkReturnItem(item)) {
            event.setCancelled(true);
            handleForkReturn(player);
        } else if (ItemUtil.isQuitItem(item)) {
            event.setCancelled(true);
            handleQuit(player);
        }
    }

    private void handleForkReturn(Player player) {
        ParkourSession session = sessionManager.getSession(player.getUniqueId());
        RunProgress rp = sessionManager.getRunProgress(player.getUniqueId());

        if (session == null) {
            Msg.send(player, "你还没有进行中的跑酷。");
            return;
        }

        ParkourMap map = mapManager.getMap(session.getMapId());
        if (map == null) return;
        if (map.getNodeType().isPkwsType()) return;
        Deployment dep = map.getDeployment(session.getDeploymentId());
        if (dep == null) return;

        NodeType nodeType = map.getNodeType();

        // 1) Currently in a FORK → use handleForkFallback (nearest visited fork point)
        if (nodeType == NodeType.FORK) {
            sessionManager.handleForkFallback(player, session);
            return;
        }

        // 2) Currently in a branch LEVEL → teleport to the bound FORK point
        CourseLayoutAnalyzer.LevelRoleInfo role = courseLayoutAnalyzer.getLevelRole(
                player.getWorld().getName(), session.getMapId(), session.getDeploymentId());
        if (role != null && "branch".equals(role.role) && role.branchEndDepId != null) {
            CourseLayoutAnalyzer.BranchBindingInfo binding = courseLayoutAnalyzer.getBranchBinding(
                    player.getWorld().getName(), role.branchEndMapId, role.branchEndDepId);
            if (binding != null && binding.forkPoint != null) {
                sessionManager.teleportToStartLocation(player, binding.forkPoint.clone());
                return;
            }
        }

        // 3) Main line or other → teleport to last visited FORK
        if (rp != null && rp.getLastForkPoint() != null) {
            sessionManager.teleportToStartLocation(player, rp.getLastForkPoint().clone());
            return;
        }

        // 4) No FORK visited yet
        Msg.send(player, "你还没有经过任何岔路口。");
    }

    private void handleQuit(Player player) {
        if (!confirmQuit(player)) {
            return;
        }
        boolean hadRun = sessionManager.getRunProgress(player.getUniqueId()) != null
                || sessionManager.getSession(player.getUniqueId()) != null;
        if (hadRun) {
            sessionManager.quitRun(player);
            sessionManager.endSession(player, false);
        }
        sessionManager.cleanupPlayerEquipment(player);
        player.setFallDistance(0f);
        player.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
        // 标记为内部传送，避免 PlayerTeleportListener 误判为"离开地图"
        // （quitRun 已清理 RunProgress，此处仅为安全兜底）
        sessionManager.teleportToStartLocation(player, player.getWorld().getSpawnLocation());
        Msg.send(player, hadRun ? "已放弃当前跑酷。" : "已传送回出生点。");
    }

    /**
     * Records one right-click on the quit item. The first click only asks for a
     * confirmation, a second click on the same item within
     * {@link #QUIT_CONFIRM_WINDOW_MILLIS} and inside the same world executes the
     * abandon. A pending confirmation never survives a world change or a quit.
     *
     * @return true when this click confirms a prompt shown within the window;
     *         false when it only (re)starts the confirmation
     */
    private boolean confirmQuit(Player player) {
        long now = System.currentTimeMillis();
        String worldName = player.getWorld().getName();
        PendingQuitConfirm previous = pendingQuitConfirms.put(player.getUniqueId(),
                new PendingQuitConfirm(worldName, now));
        if (previous != null && previous.worldName.equals(worldName)
                && now - previous.clickedAt <= QUIT_CONFIRM_WINDOW_MILLIS) {
            pendingQuitConfirms.remove(player.getUniqueId());
            return true;
        }
        Msg.send(player, "再次右键确认放弃当前跑酷（5 秒内有效）");
        return false;
    }

    /** Leaving the world voids a pending confirmation; coming back starts over. */
    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        pendingQuitConfirms.remove(event.getPlayer().getUniqueId());
    }

    /** A player who logs out must not keep a pending confirmation around. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pendingQuitConfirms.remove(event.getPlayer().getUniqueId());
    }

    /** One pending quit confirmation: which world it was given in and when. */
    private static final class PendingQuitConfirm {
        private final String worldName;
        private final long clickedAt;

        private PendingQuitConfirm(String worldName, long clickedAt) {
            this.worldName = worldName;
            this.clickedAt = clickedAt;
        }
    }
}
