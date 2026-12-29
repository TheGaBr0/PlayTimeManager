package me.thegabro.playtimemanager.GUIs;

import org.bukkit.inventory.InventoryHolder;

/**
 * A GUI whose items are only buttons: while it is open {@link InventoryListener} cancels every click
 * and drag, in the player's own inventory too, so no item can be put in it or taken out of it.
 */
public interface ProtectedGUI extends InventoryHolder {}
