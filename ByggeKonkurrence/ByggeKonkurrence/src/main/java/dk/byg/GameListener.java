package dk.byg;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.weather.WeatherChangeEvent;

public final class GameListener implements Listener {

    private final ByggePlugin plugin;
    private final GameManager game;
    private final PlotManager plots;

    public GameListener(ByggePlugin plugin, GameManager game, PlotManager plots) {
        this.plugin = plugin;
        this.game = game;
        this.plots = plots;
    }

    private boolean inWorld(World w) {
        return w != null && w.equals(plots.world());
    }

    // ------------------------------------------------------------------ join / respawn

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // Næste tick, så spilleren er helt færdig med at joine før vi teleporterer
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) game.handleJoin(p);
        });
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        if (plots.isExcluded(p.getUniqueId())) {
            e.setRespawnLocation(plots.lobby());
            return;
        }
        Plot plot = plots.plotOf(p.getUniqueId(), false);
        if (plot != null) e.setRespawnLocation(plots.spawn(plot));
    }

    // ------------------------------------------------------------------ hold spillere på deres plot

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!e.hasChangedPosition()) return;
        Player p = e.getPlayer();
        if (!inWorld(p.getWorld()) || !game.isConfined(p)) return;

        Plot plot = plots.plotOf(p.getUniqueId(), false);
        if (plot == null) return;

        Location to = e.getTo();

        // Faldet ud af verden -> tilbage på plottet
        if (to.getY() < plots.floorY() - 15) {
            e.setTo(plots.spawn(plot));
            return;
        }

        double margin = 0.3;
        double x = clamp(to.getX(), plot.minX() + margin, plot.minX() + plot.size() - margin);
        double z = clamp(to.getZ(), plot.minZ() + margin, plot.minZ() + plot.size() - margin);
        double y = Math.min(to.getY(), plots.floorY() + 120);

        if (x != to.getX() || z != to.getZ() || y != to.getY()) {
            Location fixed = to.clone();
            fixed.setX(x);
            fixed.setZ(z);
            fixed.setY(y);
            e.setTo(fixed);
        }
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (!game.isConfined(p)) return;

        Plot own = plots.plotOf(p.getUniqueId(), false);
        if (own == null) return; // ny spiller - tildeles plot i handleJoin

        Location to = e.getTo();
        if (inWorld(to.getWorld())) {
            Plot dest = plots.plotAt(to.getX(), to.getZ());
            if (dest != null && dest.index() == own.index()) return;
        }
        e.setCancelled(true);
    }

    // ------------------------------------------------------------------ bygning

    private boolean allowed(Player p, Block b) {
        if (p.hasPermission("byg.bypass")) return true;
        if (!game.isBuilding()) return false;
        if (!inWorld(b.getWorld())) return false;
        if (plots.isExcluded(p.getUniqueId())) return false;
        Plot own = plots.plotOf(p.getUniqueId(), false);
        return own != null && plots.inBuildArea(own, b);
    }

    private void check(Cancellable e, Player p, Block b) {
        if (!allowed(p, b)) {
            e.setCancelled(true);
            deny(p);
            return;
        }
        Plot own = plots.plotOf(p.getUniqueId(), false);
        if (own != null) plots.markDirty(own);
    }

    private void deny(Player p) {
        if (game.isBuilding()) {
            p.sendActionBar(GameManager.MM.deserialize("<red>Du kan kun bygge inde på dit eget plot!"));
        } else {
            p.sendActionBar(GameManager.MM.deserialize("<red>Du kan ikke bygge lige nu."));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        check(e, e.getPlayer(), e.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        check(e, e.getPlayer(), e.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        check(e, e.getPlayer(), e.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        check(e, e.getPlayer(), e.getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent e) {
        Player p = e.getPlayer();
        if (p == null) return;
        check(e, p, e.getEntity().getLocation().getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        Entity remover = e.getRemover();
        if (remover instanceof Player p) {
            check(e, p, e.getEntity().getLocation().getBlock());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent e) {
        Player p = e.getPlayer();
        if (p == null) return;
        check(e, p, e.getBlock());
    }

    /** Når byggeriet ikke er i gang kan man ikke bruge items (æg, spande, perler osv.). */
    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (p.hasPermission("byg.bypass") || !inWorld(p.getWorld())) return;
        if (e.getAction() == Action.PHYSICAL) return;
        if (!game.isBuilding()) {
            e.setUseItemInHand(Event.Result.DENY);
        }
    }

    // ------------------------------------------------------------------ beskyt verdenen

    /** Vand/lava må ikke flyde ud over plottets kant. */
    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (!inWorld(e.getBlock().getWorld())) return;
        Plot from = plots.plotAt(e.getBlock().getX(), e.getBlock().getZ());
        Plot to = plots.plotAt(e.getToBlock().getX(), e.getToBlock().getZ());
        if (from == null || to == null || from.index() != to.index() || !plots.inBuildArea(to, e.getToBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (!inWorld(e.getBlock().getWorld())) return;
        Plot pl = plots.plotAt(e.getBlock().getX(), e.getBlock().getZ());
        if (pl == null) {
            e.setCancelled(true);
            return;
        }
        for (Block b : e.getBlocks()) {
            if (!plots.inBuildArea(pl, b.getRelative(e.getDirection()))) {
                e.setCancelled(true);
                return;
            }
        }
        if (!plots.inBuildArea(pl, e.getBlock().getRelative(e.getDirection()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (!inWorld(e.getBlock().getWorld())) return;
        Plot pl = plots.plotAt(e.getBlock().getX(), e.getBlock().getZ());
        if (pl == null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        if (inWorld(e.getLocation().getWorld())) {
            e.blockList().clear();
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (inWorld(e.getBlock().getWorld())) {
            e.blockList().clear();
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (inWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (inWorld(e.getBlock().getWorld())) e.setCancelled(true);
    }

    /** Ingen naturlige mobs - kun spawn eggs (som ryddes ved næste start). */
    @EventHandler(ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent e) {
        if (!inWorld(e.getLocation().getWorld())) return;
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.SPAWNER_EGG) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onWeather(WeatherChangeEvent e) {
        if (inWorld(e.getWorld()) && e.toWeatherState()) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && inWorld(p.getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && inWorld(p.getWorld())) e.setCancelled(true);
    }
}
