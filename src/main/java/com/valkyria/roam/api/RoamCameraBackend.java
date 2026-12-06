package com.valkyria.roam.api;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Camera transport contract. Implementations must keep the actual server player
 * at the origin, with normal damage, inventory and combat semantics.
 * No spectator-only or invulnerable fallback is acceptable.
 * All calls occur on the server thread.
 */
public interface RoamCameraBackend {
    boolean available();
    /** Start a detached camera. On failure, leave the player unchanged. */
    void begin(Player player, Location origin, int radius) throws Exception;
    /** Actual camera location, not the physical player's location. */
    Location cameraLocation(Player player) throws Exception;
    /** Clamp camera only; never teleport the physical player. */
    void constrain(Player player, Location location) throws Exception;
    /** Restore camera, input and normal client view. Must be idempotent. */
    void end(Player player) throws Exception;
}
