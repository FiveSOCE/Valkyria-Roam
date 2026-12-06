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
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Long> cooldowns = new HashMap<>();

    @Override public void onEnable() {
        saveDefaultConfig();
        Objects.requireNonNull(getCommand("roam")).setExecutor(this);
        Objects.requireNonNull(getCommand("roamadmin")).setExecutor(this);
        Bukkit.getPluginManager().registerEvents(this,this);
        Bukkit.getScheduler().runTaskTimer(this,this::tick,1L,1L);
    }

    @Override public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) end(p,false);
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
        if(!combatClear(p)){message(p,"combat");return true;}
        if(p.getGameMode()!=GameMode.SURVIVAL || p.isDead() || p.isInsideVehicle() || p.isFlying() || p.isInvulnerable() || p.isGliding()) {message(p,"unavailable");return true;}
        long remaining=cooldowns.getOrDefault(p.getUniqueId(),0L)-System.currentTimeMillis();
        if(remaining>0){p.sendMessage(text(getConfig().getString("messages.cooldown","&cWait %seconds%s.").replace("%seconds%",Long.toString((remaining+999)/1000))));return true;}
        RoamCameraBackend backend=Bukkit.getServicesManager().load(RoamCameraBackend.class);
        if(backend==null||!backend.available()){message(p,"unavailable");return true;}
        Location origin=p.getLocation().clone();
        int radius=radius(p);
        if(radius<=0){message(p,"unavailable");return true;}
        try {
            backend.begin(p,origin.clone(),radius);
            sessions.put(p.getUniqueId(),new Session(origin,radius,backend));
            message(p,"entered");
        }catch(Exception ex){
            try{backend.end(p);}catch(Exception ignored){}
            getLogger().warning("Camera activation failed: "+ex.getMessage());message(p,"unavailable");
        }
        return true;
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
                if(!s.backend().available()||!p.hasPermission("valkyriaroam.use")||!combatClear(p)||p.isDead()||p.getGameMode()!=GameMode.SURVIVAL
                    ||p.isInvulnerable()||p.getWorld()!=s.origin().getWorld()||p.getLocation().distanceSquared(s.origin())>0.01){end(p,true);continue;}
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
        Location from=e.getFrom(),to=e.getTo();
        if(to!=null&&(from.getX()!=to.getX()||from.getY()!=to.getY()||from.getZ()!=to.getZ()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOWEST)
    public void teleport(PlayerTeleportEvent e){if(active(e.getPlayer()))end(e.getPlayer(),true);}
    @EventHandler(priority=EventPriority.LOWEST)
    public void damage(EntityDamageEvent e){if(e.getEntity() instanceof Player p&&active(p))end(p,true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void attack(EntityDamageByEntityEvent e){if(e.getDamager() instanceof Player p&&active(p))e.setCancelled(true);}
    @EventHandler public void quit(PlayerQuitEvent e){end(e.getPlayer(),false);}
    @EventHandler public void death(PlayerDeathEvent e){end(e.getEntity(),false);}
    @EventHandler public void mode(PlayerGameModeChangeEvent e){end(e.getPlayer(),true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void command(PlayerCommandPreprocessEvent e){
        if(!active(e.getPlayer()))return;
        String root=e.getMessage().substring(1).split("\\s+",2)[0].toLowerCase(Locale.ROOT);
        if(!root.equals("roam")&&!root.equals("valkyriaroam:roam"))e.setCancelled(true);
    }
    @EventHandler public void interact(PlayerInteractEvent e){if(active(e.getPlayer()))e.setCancelled(true);}
    @EventHandler public void interactEntity(PlayerInteractEntityEvent e){if(active(e.getPlayer()))e.setCancelled(true);}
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
