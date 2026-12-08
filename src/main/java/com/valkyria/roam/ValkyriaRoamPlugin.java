package com.valkyria.roam;

import com.valkyria.roam.api.RoamCameraBackend;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.block.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

public final class ValkyriaRoamPlugin extends JavaPlugin implements Listener, CommandExecutor {
    private record Session(Location origin, int radius, RoamCameraBackend backend) {}
    private SpectatorBackend nativeBackend;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    @Override public void onEnable() {
        saveDefaultConfig();
        nativeBackend = new SpectatorBackend(this);
        Bukkit.getServicesManager().register(RoamCameraBackend.class,nativeBackend,this,org.bukkit.plugin.ServicePriority.Normal);
        for (Player p : Bukkit.getOnlinePlayers()) recover(p);
        Objects.requireNonNull(getCommand("roam")).setExecutor(this);
        Objects.requireNonNull(getCommand("roamadmin")).setExecutor(this);
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getScheduler().runTaskTimer(this,this::tick,1L,1L);
    }

    @Override public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) end(p,false);
        Bukkit.getServicesManager().unregisterAll(this);
    }

    public boolean isRoaming(UUID id) { return sessions.containsKey(id); }
    public int roamLimit(UUID id) { Session s=sessions.get(id); return s==null?0:s.radius(); }
    public double roamDistance(UUID id) {
        Session s=sessions.get(id); Player p=Bukkit.getPlayer(id);
        if(s==null||p==null)return 0;
        try { Location l=s.backend().cameraLocation(p); return l.getWorld()==s.origin().getWorld()?l.distance(s.origin()):0; }
        catch(Exception e){return 0;}
    }

    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args) {
        if(command.getName().equalsIgnoreCase("roamadmin")){
            if(!sender.hasPermission("valkyriaroam.admin"))return true;
            if(args.length==1&&args[0].equalsIgnoreCase("reload")){
                for(Player p:Bukkit.getOnlinePlayers())end(p,false);
                reloadConfig();sender.sendMessage("Roam configuration reloaded.");return true;
            }
            if(args.length==2&&args[0].equalsIgnoreCase("exit")){
                Player target=Bukkit.getPlayerExact(args[1]);
                if(target!=null)end(target,true);else sender.sendMessage("Player not online.");
                return true;
            }
            return false;
        }
        if(!(sender instanceof Player p)){sender.sendMessage("Players only.");return true;}
        if(args.length!=0)return false;
        if(isRoaming(p.getUniqueId())){end(p,true);return true;}
        if(!p.hasPermission("valkyriaroam.use"))return true;
        if(!getConfig().getBoolean("enabled",false)){message(p,"disabled");return true;}
        if(nativeBackend.pending(p)){recover(p);return true;}
        if(!combatClear(p)){message(p,"combat");return true;}
        String restriction=restriction(p);
        if(restriction!=null){p.sendMessage(text("&c"+restriction));return true;}
        long remaining=cooldowns.getOrDefault(p.getUniqueId(),0L)-System.currentTimeMillis();
        if(remaining>0){p.sendMessage(text(getConfig().getString("messages.cooldown","&cWait %seconds%s.").replace("%seconds%",Long.toString((remaining+999)/1000))));return true;}
        RoamCameraBackend backend=nativeBackend;
        if(backend==null||!backend.available()){p.sendMessage(text("&cRoam camera backend is unavailable. Contact staff."));return true;}
        Location origin=p.getLocation().clone();
        int radius=radius(p);
        if(radius<=0){p.sendMessage(text("&cYour roaming distance is zero. Contact staff."));return true;}
        try {
            p.closeInventory();
            backend.begin(p,origin.clone(),radius);
            sessions.put(p.getUniqueId(),new Session(origin,radius,backend));
            message(p,"entered");
        }catch(Exception | LinkageError ex){
            getLogger().log(java.util.logging.Level.SEVERE,"Roam camera activation failed for "+p.getName(),ex);
            try{backend.end(p);}catch(Exception | LinkageError recovery){
                getLogger().log(java.util.logging.Level.SEVERE,"Roam activation rollback failed for "+p.getName(),recovery);
                p.kick(text("&cRoam recovery failed. Reconnect to restore your player."));return true;
            }
            p.sendMessage(text("&cRoam camera activation failed. Check the server console for details."));
        }
        return true;
    }
    private String restriction(Player p){
        if(p.getGameMode()!=GameMode.SURVIVAL)return "Roaming requires Survival mode.";
        if(p.isDead())return "You cannot roam while dead.";
        if(p.isInsideVehicle())return "Leave your vehicle before roaming.";
        if(p.isGliding())return "Land before roaming.";
        if(p.isFlying())return "Land and stop flying before roaming.";
        if(p.isInvulnerable())return "Disable invulnerability or god mode before roaming.";
        return null;
    }
    private int radius(Player p){
        int cap=Math.max(0,Math.min(3000,getConfig().getInt("maximum-distance",300)));
        int result=Math.max(0,getConfig().getInt("default-distance",25));
        for(int n:getConfig().getIntegerList("distance-permissions"))
            if(n>0&&p.hasPermission("valkyriaroam.distance."+n))result=Math.max(result,n);
        return Math.min(cap,result);
    }
    private boolean combatClear(Player p){
        // Fail closed if the required combat state provider is unavailable.
        try{
            for(Class<?> api:Bukkit.getServicesManager().getKnownServices()){
                if(!api.getName().equals("com.mira.combattag.api.CombatTagApi"))continue;
                var reg=Bukkit.getServicesManager().getRegistration(api);
                if(reg!=null&&reg.getPlugin().isEnabled())
                    return Boolean.FALSE.equals(api.getMethod("inCombat",UUID.class).invoke(reg.getProvider(),p.getUniqueId()));
            }
        }catch(ReflectiveOperationException|RuntimeException ignored){}
        return false;
    }
    private void end(Player p,boolean notify){
        Session s=sessions.remove(p.getUniqueId());
        if(s==null)return;
        try{s.backend().end(p);}catch(Exception ex){
            getLogger().severe("Camera restoration failed for "+p.getUniqueId()+": "+ex.getMessage());
            p.kick(text("&cCamera restoration failed. Reconnect to restore your view."));
        }
        cooldowns.put(p.getUniqueId(),System.currentTimeMillis()+Math.max(0,getConfig().getLong("cooldown-seconds",30))*1000);
        p.sendActionBar(net.kyori.adventure.text.Component.empty());
        if(notify)message(p,"exited");
    }
    private void tick(){
        cooldowns.values().removeIf(t->t<=System.currentTimeMillis());
        for(UUID id:new ArrayList<>(sessions.keySet())){
            Player p=Bukkit.getPlayer(id);if(p==null)continue;
            Session s=sessions.get(id);
            try{
                if(!s.backend().available()||!p.hasPermission("valkyriaroam.use")||!combatClear(p)||p.isDead()||p.getGameMode()!=GameMode.SPECTATOR
                    ||!nativeBackend.bodyValid(p)||p.getWorld()!=s.origin().getWorld()||p.getSpectatorTarget()!=null){end(p,true);continue;}
                Location camera=s.backend().cameraLocation(p);
                if(camera==null||camera.getWorld()!=s.origin().getWorld()||!Double.isFinite(camera.getX())||!Double.isFinite(camera.getY())||!Double.isFinite(camera.getZ())){end(p,true);continue;}
                double distance=camera.distance(s.origin());
                int limit=Math.min(s.radius(),radius(p));
                if(limit<=0){end(p,true);continue;}
                if(distance>limit){
                    var delta=camera.toVector().subtract(s.origin().toVector()).normalize().multiply(limit);
                    Location boundary=s.origin().clone().add(delta);
                    boundary.setYaw(camera.getYaw());boundary.setPitch(camera.getPitch());
                    s.backend().constrain(p,boundary);distance=limit;
                }
                p.sendActionBar(text(getConfig().getString("messages.actionbar","&dROAMING &f%distance%/%limit%")
                    .replace("%distance%",Long.toString(Math.round(distance))).replace("%limit%",Integer.toString(limit))));
            }catch(Exception ex){end(p,true);}
        }
    }
    private boolean active(Player p){return sessions.containsKey(p.getUniqueId());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void move(PlayerMoveEvent e){
        if(e instanceof PlayerTeleportEvent||!active(e.getPlayer()))return;
        if(nativeBackend.internal(e.getPlayer()))return;
        Session s=sessions.get(e.getPlayer().getUniqueId());Location to=e.getTo();
        int limit=Math.min(s.radius(),radius(e.getPlayer()));
        if(to==null||to.getWorld()!=s.origin().getWorld()||limit<=0||to.distanceSquared(s.origin())>limit*(double)limit)e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void teleport(PlayerTeleportEvent e){
        if(nativeBackend.internal(e.getPlayer()))return;
        if(active(e.getPlayer()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void damage(EntityDamageEvent e){
        UUID owner=nativeBackend.owner(e.getEntity());
        if(owner==null)return;
        e.setCancelled(true);
        Player p=Bukkit.getPlayer(owner);
        if(p==null||!active(p))return;
        // Re-enter the real PvP damage pipeline rather than subtracting health directly.
        // Replay the raw hit on the restored player, allowing the real PvP pipeline to calculate final damage.
        double amount=e.getDamage();
        org.bukkit.entity.Entity source=e instanceof EntityDamageByEntityEvent hit?hit.getDamager():null;
        if(source instanceof Player attacker&&active(attacker))return;
        if(source instanceof org.bukkit.entity.Projectile projectile&&projectile.getShooter() instanceof Player attacker&&active(attacker))return;
        if(!Double.isFinite(amount)||amount<=0)return;
        end(p,true);
        if(p.getGameMode()!=GameMode.SURVIVAL||nativeBackend.pending(p))return;
        if(source!=null)p.damage(amount,source);else p.damage(amount);
    }
    @EventHandler public void bodyDeath(EntityDeathEvent e){
        UUID owner=nativeBackend.owner(e.getEntity());if(owner==null)return;
        e.getDrops().clear();e.setDroppedExp(0);
        Player p=Bukkit.getPlayer(owner);if(p!=null)end(p,true);
    }
    @EventHandler public void bodyManipulate(PlayerArmorStandManipulateEvent e){if(nativeBackend.owner(e.getRightClicked())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST) public void bodyInteractAt(PlayerInteractAtEntityEvent e){if(active(e.getPlayer())||nativeBackend.owner(e.getRightClicked())!=null)e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST) public void swap(PlayerSwapHandItemsEvent e){if(active(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void join(PlayerJoinEvent e){recover(e.getPlayer());}
    private void recover(Player p){
        if(nativeBackend==null||!nativeBackend.pending(p))return;
        try{nativeBackend.end(p);}catch(Exception ex){getLogger().severe("Recovery failed: "+ex.getMessage());p.kick(text("&cRoam recovery failed. Contact staff."));}
    }
    @EventHandler public void chunk(org.bukkit.event.world.ChunkLoadEvent e){
        for(var entity:e.getChunk().getEntities())nativeBackend.cleanOrphan(entity);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void attack(EntityDamageByEntityEvent e){if(e.getDamager() instanceof Player p&&active(p))e.setCancelled(true);}
    @EventHandler public void quit(PlayerQuitEvent e){end(e.getPlayer(),false);}
    @EventHandler public void death(PlayerDeathEvent e){end(e.getEntity(),false);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void mode(PlayerGameModeChangeEvent e){
        if(nativeBackend.internal(e.getPlayer())||!active(e.getPlayer()))return;
        e.setCancelled(true);
        end(e.getPlayer(),true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void command(PlayerCommandPreprocessEvent e){
        if(!active(e.getPlayer()))return;
        String root=e.getMessage().substring(1).split("\\s+",2)[0].toLowerCase(Locale.ROOT);
        if(!root.equals("roam")&&!root.equals("valkyriaroam:roam"))e.setCancelled(true);
    }
    @EventHandler public void interact(PlayerInteractEvent e){if(active(e.getPlayer()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST) public void interactEntity(PlayerInteractEntityEvent e){if(active(e.getPlayer())||nativeBackend.owner(e.getRightClicked())!=null)e.setCancelled(true);}
    @EventHandler public void drop(PlayerDropItemEvent e){if(active(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void pickup(EntityPickupItemEvent e){if(e.getEntity() instanceof Player p&&active(p))e.setCancelled(true);}
    @EventHandler public void inventory(InventoryClickEvent e){if(e.getWhoClicked() instanceof Player p&&active(p))e.setCancelled(true);}
    @EventHandler public void drag(InventoryDragEvent e){if(e.getWhoClicked() instanceof Player p&&active(p))e.setCancelled(true);}
    @EventHandler public void open(InventoryOpenEvent e){if(e.getPlayer() instanceof Player p&&active(p))e.setCancelled(true);}
    @EventHandler public void place(BlockPlaceEvent e){if(active(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void breakBlock(BlockBreakEvent e){if(active(e.getPlayer()))e.setCancelled(true);}
    private net.kyori.adventure.text.Component text(String s){return LegacyComponentSerializer.legacyAmpersand().deserialize(s);}
    private void message(Player p,String key){p.sendMessage(text(getConfig().getString("messages."+key,"&cRoam unavailable.")));}
}
