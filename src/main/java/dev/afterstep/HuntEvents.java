package dev.afterstep;

import org.bukkit.Sound;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Egg;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntityShootBowEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;

final class HuntEvents implements Listener {
    private final AfterstepPlugin plugin;

    HuntEvents(AfterstepPlugin plugin) { this.plugin = plugin; }

    @EventHandler public void join(PlayerJoinEvent e) { plugin.join(e.getPlayer()); }
    @EventHandler public void quit(PlayerQuitEvent e) { plugin.quit(e.getPlayer()); }
    @EventHandler public void changeWorld(PlayerChangedWorldEvent e) { plugin.stop(e.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent e) {
        Hunt hunt = plugin.hunt(e.getPlayer());
        if (hunt != null) hunt.teleported();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void restrictTargets(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() != null && (plugin.hunter(e.getEntity()) != null || plugin.hunter(e.getTarget()) != null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void mount(EntityMountEvent e) {
        if (plugin.hunter(e.getEntity()) != null || plugin.hunter(e.getMount()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void changeBlock(EntityChangeBlockEvent e) {
        if (plugin.hunter(e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void restrictDamage(EntityDamageByEntityEvent e) {
        Hunt hunt = plugin.hunter(e.getDamager());
        if (hunt != null && (!hunt.delivering() || hunt.player() != e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void cancelledStrike(EntityDamageByEntityEvent e) {
        if (!e.isCancelled()) return;
        Hunt hunt = plugin.hunter(e.getDamager());
        if (hunt != null && e.getEntity() == hunt.player()) hunt.cancelledDamage();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void hurt(EntityDamageEvent e) {
        Hunt hunt = plugin.hunter(e.getEntity());
        if (hunt != null) hunt.hurt(e.getFinalDamage(), e.getDamageSource().getCausingEntity() == hunt.player());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drops(EntityDeathEvent e) {
        if (plugin.hunter(e.getEntity()) == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void death(EntityDeathEvent e) {
        if (e.getEntity() instanceof Player player) {
            Hunt hunt = plugin.hunt(player);
            var direct = e.getDamageSource().getDirectEntity();
            if (hunt != null) hunt.death(false, direct != null && hunt.bodyId().equals(direct.getUniqueId()));
        } else {
            Hunt hunter = plugin.hunter(e.getEntity());
            if (hunter != null) hunter.death(true, false);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void transform(EntityTransformEvent e) {
        if (plugin.hunter(e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void portal(EntityPortalEvent e) {
        if (plugin.hunter(e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void mine(BlockBreakEvent e) {
        Hunt hunt = plugin.hunt(e.getPlayer());
        if (hunt != null) hunt.noise(e.getBlock().getLocation().add(0.5, 0.5, 0.5), 32,
                e.getBlock().getBlockData().getSoundGroup().getBreakSound(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent e) {
        Hunt hunt = plugin.hunt(e.getPlayer());
        if (hunt != null) hunt.noise(e.getBlockPlaced().getLocation().add(0.5, 0.5, 0.5), 24,
                e.getBlockPlaced().getBlockData().getSoundGroup().getPlaceSound(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void use(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND
                || e.useInteractedBlock() == Event.Result.DENY || e.getClickedBlock() == null) return;
        Hunt hunt = plugin.hunt(e.getPlayer());
        if (hunt == null) return;
        var block = e.getClickedBlock();
        if (block.getBlockData() instanceof Openable door) {
            hunt.noise(block.getLocation(), 23, door.isOpen() ? Sound.BLOCK_WOODEN_DOOR_CLOSE : Sound.BLOCK_WOODEN_DOOR_OPEN, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void container(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player player)) return;
        Hunt hunt = plugin.hunt(player);
        if (hunt == null) return;
        var inventory = e.getInventory();
        Sound sound = switch (inventory.getType()) {
            case CHEST -> Sound.BLOCK_CHEST_OPEN;
            case BARREL -> Sound.BLOCK_BARREL_OPEN;
            case SHULKER_BOX -> Sound.BLOCK_SHULKER_BOX_OPEN;
            case ENDER_CHEST -> Sound.BLOCK_ENDER_CHEST_OPEN;
            default -> null;
        };
        if (sound == null) return;
        var source = inventory.getLocation();
        if (source != null && player.getWorld() == source.getWorld() && source.distanceSquared(player.getLocation()) <= 64) {
            hunt.noise(source, 14, sound, false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void eat(PlayerItemConsumeEvent e) {
        Hunt hunt = plugin.hunt(e.getPlayer());
        if (hunt != null) hunt.noise(e.getPlayer().getLocation(), 13, Sound.ENTITY_GENERIC_EAT, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void shoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player player)) return;
        Hunt hunt = plugin.hunt(player);
        if (hunt != null) hunt.noise(player.getLocation(), 20, Sound.ENTITY_ARROW_SHOOT, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void decoy(ProjectileHitEvent e) {
        var projectile = e.getEntity();
        if (!(projectile.getShooter() instanceof Player player) || e.getHitBlock() == null) return;
        Hunt hunt = plugin.hunt(player);
        if (hunt == null) return;
        if (projectile instanceof Snowball || projectile instanceof Egg || projectile instanceof AbstractArrow) {
            hunt.noise(projectile.getLocation(), 27, Sound.ENTITY_ARROW_HIT, true);
        }
    }
}
