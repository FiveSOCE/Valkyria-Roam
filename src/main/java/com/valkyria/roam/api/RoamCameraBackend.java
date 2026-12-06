package com.valkyria.roam.api;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Server-thread camera transport. The spectator camera is the real player;
 * a damageable proxy represents the body at the saved origin. */
public interface RoamCameraBackend {
    boolean available();
    void begin(Player player, Location origin, int radius) throws Exception;
    Location cameraLocation(Player player) throws Exception;
    void constrain(Player player, Location location) throws Exception;
    void end(Player player) throws Exception;
}
