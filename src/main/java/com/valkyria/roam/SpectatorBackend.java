package com.valkyria.roam;

import com.valkyria.roam.api.RoamCameraBackend;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.player.PlayerTeleportEvent;
import java.io.File;
import java.nio.file.*;
import java.util.*;

final class SpectatorBackend implements RoamCameraBackend {
    private final ValkyriaRoamPlugin plugin;
    private final File file;
    private final YamlConfiguration journal;
    private final NamespacedKey marker;
    private final Map<UUID,ArmorStand> bodies=new HashMap<>();
    private final Map<UUID,Chunk> tickets=new HashMap<>();
    private final Set<UUID> internal=new HashSet<>();
    SpectatorBackend(ValkyriaRoamPlugin plugin){
        this.plugin=plugin;
        file=new File(plugin.getDataFolder(),"recovery.yml");
        journal=new YamlConfiguration();
        try { if(file.exists()) journal.load(file); } catch(Exception ex){throw new IllegalStateException("Unreadable roam recovery journal",ex);}
        marker=new NamespacedKey(plugin,"body_owner");
    }
    boolean internal(Player p){return internal.contains(p.getUniqueId());}
    boolean pending(Player p){return journal.isConfigurationSection(p.getUniqueId().toString());}
    @Override public boolean available(){return true;}
    private void save() throws Exception {
        Path target=file.toPath().toAbsolutePath();
        Files.createDirectories(target.getParent());
        Path temp=Files.createTempFile(target.getParent(),"roam-", ".tmp");
        try {
            try(var out=new java.io.FileOutputStream(temp.toFile())){
                out.write(journal.saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8));out.getFD().sync();
            }
            Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally {Files.deleteIfExists(temp);}
    }
    @Override public void begin(Player p,Location origin,int radius)throws Exception {
        UUID id=p.getUniqueId();String key=id.toString();
        if(pending(p))throw new IllegalStateException("Recovery pending");
        journal.set(key+".world",origin.getWorld().getUID().toString());
        journal.set(key+".x",origin.getX());journal.set(key+".y",origin.getY());journal.set(key+".z",origin.getZ());
        journal.set(key+".yaw",origin.getYaw());journal.set(key+".pitch",origin.getPitch());
        journal.set(key+".mode",p.getGameMode().name());
        journal.set(key+".allow-flight",p.getAllowFlight());
        journal.set(key+".fly-speed",p.getFlySpeed());
        save();
        Chunk chunk=origin.getChunk();chunk.addPluginChunkTicket(plugin);tickets.put(id,chunk);
        ArmorStand body=origin.getWorld().spawn(origin,ArmorStand.class,a->{
            a.getPersistentDataContainer().set(marker,PersistentDataType.STRING,key);
            a.setGravity(false);a.setInvulnerable(false);a.setVisible(true);a.setArms(true);
            a.setBasePlate(false);a.setPersistent(false);
            a.customName(net.kyori.adventure.text.Component.text(p.getName()+" (Roaming)"));
            a.setCustomNameVisible(true);
            EntityEquipment eq=a.getEquipment();
            ItemStack head=p.getInventory().getHelmet();
            if(head==null||head.getType().isAir()){
                head=new ItemStack(Material.PLAYER_HEAD);
                SkullMeta meta=(SkullMeta)head.getItemMeta();meta.setOwningPlayer(p);head.setItemMeta(meta);
            }
            eq.setHelmet(copy(head));eq.setChestplate(copy(p.getInventory().getChestplate()));
            eq.setLeggings(copy(p.getInventory().getLeggings()));eq.setBoots(copy(p.getInventory().getBoots()));
            eq.setItemInMainHand(copy(p.getInventory().getItemInMainHand()));eq.setItemInOffHand(copy(p.getInventory().getItemInOffHand()));
            for(EquipmentSlot slot:List.of(EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET,EquipmentSlot.HAND,EquipmentSlot.OFF_HAND))
                for(ArmorStand.LockType lock:ArmorStand.LockType.values())a.addEquipmentLock(slot,lock);
        });
        bodies.put(id,body);
        internal.add(id);
        try{p.setGameMode(GameMode.SPECTATOR);if(p.getGameMode()!=GameMode.SPECTATOR)throw new IllegalStateException("Spectator denied");p.setSpectatorTarget(null);}
        finally{internal.remove(id);}
    }
    private ItemStack copy(ItemStack item){return item==null?new ItemStack(Material.AIR):item.clone();}
    UUID owner(Entity e){
        if(!(e instanceof ArmorStand))return null;
        String raw=e.getPersistentDataContainer().get(marker,PersistentDataType.STRING);
        try{return raw==null?null:UUID.fromString(raw);}catch(IllegalArgumentException ex){return null;}
    }
    boolean bodyValid(Player p){ArmorStand a=bodies.get(p.getUniqueId());return a!=null&&a.isValid()&&!a.isDead();}
    void cleanOrphan(Entity e){UUID id=owner(e);if(id!=null&&bodies.get(id)!=e)e.remove();}
    @Override public Location cameraLocation(Player p){return p.getLocation();}
    @Override public void constrain(Player p,Location location)throws Exception{
        UUID id=p.getUniqueId();internal.add(id);
        try{p.setSpectatorTarget(null);if(!p.teleport(location,PlayerTeleportEvent.TeleportCause.PLUGIN))throw new IllegalStateException("Camera clamp denied");}
        finally{internal.remove(id);}
    }
    @Override public void end(Player p)throws Exception{
        UUID id=p.getUniqueId();String key=id.toString();
        if(!pending(p))return;
        World world=Bukkit.getWorld(UUID.fromString(journal.getString(key+".world","")));
        if(world==null)throw new IllegalStateException("Origin world unavailable");
        Location origin=new Location(world,journal.getDouble(key+".x"),journal.getDouble(key+".y"),journal.getDouble(key+".z"),
            (float)journal.getDouble(key+".yaw"),(float)journal.getDouble(key+".pitch"));
        internal.add(id);
        try{
            if(p.getGameMode()==GameMode.SPECTATOR)p.setSpectatorTarget(null);
            if(!p.teleport(origin,PlayerTeleportEvent.TeleportCause.PLUGIN))throw new IllegalStateException("Return teleport denied");
            GameMode mode=GameMode.valueOf(journal.getString(key+".mode","SURVIVAL"));
            p.setGameMode(mode);if(p.getGameMode()!=mode)throw new IllegalStateException("Mode restoration denied");
            p.setFlying(false);p.setAllowFlight(journal.getBoolean(key+".allow-flight"));
            p.setFlySpeed((float)journal.getDouble(key+".fly-speed",0.1));
            p.saveData();
            ArmorStand body=bodies.remove(id);if(body!=null)body.remove();
            Chunk chunk=tickets.remove(id);
            if(chunk!=null&&!tickets.containsValue(chunk))chunk.removePluginChunkTicket(plugin);
            journal.set(key,null);save();
        }finally{internal.remove(id);}
    }
}
