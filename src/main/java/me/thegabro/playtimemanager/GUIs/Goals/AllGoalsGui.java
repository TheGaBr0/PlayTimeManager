package me.thegabro.playtimemanager.GUIs.Goals;

import me.thegabro.playtimemanager.GUIs.ProtectedGUI;
import me.thegabro.playtimemanager.Events.ChatEventManager;
import me.thegabro.playtimemanager.Goals.Goal;
import me.thegabro.playtimemanager.Goals.GoalsManager;
import me.thegabro.playtimemanager.PlayTimeManager;
import me.thegabro.playtimemanager.Utils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class AllGoalsGui implements ProtectedGUI, Listener {
    private final Inventory inv;
    private final ArrayList<Integer> protectedSlots = new ArrayList<>();
    private final Map<Integer, String> goalNames = new HashMap<>(); // by slot
    private final PlayTimeManager plugin = PlayTimeManager.getInstance();
    private final GoalsManager goalsManager = GoalsManager.getInstance();
    public AllGoalsGui() {
        inv = Bukkit.createInventory(this, 54, Component.text("Goals"));
    }
    private final ChatEventManager chatEventManager = ChatEventManager.getInstance();
    private final int CREATE_GOAL = 4;


    public void openInventory(Player p) {
        initializeItems();
        p.openInventory(inv);
    }

    public void initializeItems() {
        int leftIndex = 9;
        int rightIndex = 17;

        List<Goal> sortedGoals = goalsManager.getGoals().stream()
                .sorted(Comparator.comparing(Goal::getName)) // Sort by name
                .toList();

        protectedSlots.clear();
        goalNames.clear();
        inv.clear();

        // Create GUI borders
        for(int i = 0; i < 54; i++) {
            if(i <= 9 || i >= 45 || i == leftIndex || i == rightIndex) {
                inv.setItem(i, createGuiItem(Material.BLACK_STAINED_GLASS_PANE, Utils.parseColors("&f[&6P.T.M.&f]&7")));
                protectedSlots.add(i);
                if(i == leftIndex) leftIndex += 9;
                if(i == rightIndex) rightIndex += 9;
            }
        }

        inv.setItem(CREATE_GOAL, createGuiItem(
                Material.EMERALD,
                Utils.parseColors("&a&lCreate New Goal"),
                Utils.parseColors("&7Click to create a new goal")
        ));

        if(!sortedGoals.isEmpty()) {
            int slot = 0;
            for(Goal goal : sortedGoals) {
                // Find next available slot
                while(protectedSlots.contains(slot)) slot++;
                if(slot >= 54) break; // Stop if inventory is full

                // Create goal item
                ItemStack item = goal.isActive() ?  new ItemStack(Material.EXPERIENCE_BOTTLE) : new ItemStack(Material.RED_DYE);
                ItemMeta meta = item.getItemMeta();
                meta.displayName(Utils.parseColors("&e<name>", Placeholder.unparsed("name", goal.getName())).decoration(TextDecoration.ITALIC, false));

                Map<String, Object> scheduleInfo = goal.getNextSchedule();
                String timeRequired = goal.getRequirements().getTime() != Long.MAX_VALUE
                        ? Utils.ticksToFormattedPlaytime(goal.getRequirements().getTime())
                        : "-";

                List<Component> lore = Arrays.asList(
                        statusIcon(goal.isActive(), "Active")
                                .append(Component.text("  "))
                                .append(statusIcon(goal.isRepeatable(), "Repeatable"))
                                .append(Component.text("  "))
                                .append(statusIcon(goal.isPerPlayerCheck(), "Per-Player"))
                                .append(Component.text("  "))
                                .append(statusIcon(goal.areOfflineRewardsEnabled(), "Offline"))
                                .decoration(TextDecoration.ITALIC, false),
                        Utils.parseColors("").decoration(TextDecoration.ITALIC, false),
                        Utils.parseColors("&7Requires: &e" + timeRequired + " &7playtime").decoration(TextDecoration.ITALIC, false),
                        Utils.parseColors("&7Checked &e" + scheduleInfo.get("timeCheckToText") +
                                " &7· next in &e" + scheduleInfo.get("timeRemaining")).decoration(TextDecoration.ITALIC, false),
                        Utils.parseColors("&7Rewards: &e" + goal.getRewardPermissions().size() + " &7perms · &e"
                                + goal.getRewardCommands().size() + " &7commands").decoration(TextDecoration.ITALIC, false),
                        Utils.parseColors("&7Requirements: &e" + goal.getRequirements().getPermissions().size() + " &7perms · &e"
                                + goal.getRequirements().getPlaceholderConditions().size() + " &7placeholder cond.").decoration(TextDecoration.ITALIC, false),
                        Utils.parseColors("").decoration(TextDecoration.ITALIC, false),
                        Utils.parseColors("&c&oShift-Right Click to delete")
                );
                meta.lore(lore);
                item.setItemMeta(meta);

                inv.setItem(slot, item);
                goalNames.put(slot, goal.getName());
                slot++;
            }
        } else {
            // Display message if no goals exist
            inv.setItem(22, createGuiItem(
                    Material.BARRIER,
                    Utils.parseColors("&c&lNo goals have been created!")
            ));
        }
    }

    private Component statusIcon(boolean value, String label) {
        return Component.text((value ? "✔ " : "✖ ") + label)
                .color(value ? TextColor.color(0x55FF55) : TextColor.color(0xFF5555));
    }

    private ItemStack createGuiItem(Material material, @Nullable Component name, @Nullable Component...lore) {
        ItemStack item = new ItemStack(material, 1);
        ItemMeta meta = item.getItemMeta();

        if (name != null) {
            meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        }

        ArrayList<Component> metalore = new ArrayList<>();
        if (lore != null) {
            // Disable italic for each lore line
            for (Component loreLine : lore) {
                metalore.add(loreLine.decoration(TextDecoration.ITALIC, false));
            }
        }

        meta.lore(metalore);
        item.setItemMeta(meta);
        return item;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inv;
    }

    public void onGUIClick(Player whoClicked, int slot, ItemStack clickedItem, @NotNull InventoryAction action, InventoryClickEvent event) {

        if (clickedItem == null || clickedItem.getType().equals(Material.AIR)
                || clickedItem.getType().equals(Material.BLACK_STAINED_GLASS_PANE)) {
            return;
        }

        if(slot == CREATE_GOAL){
            createGoalDialog(whoClicked);
            return;
        }

        if (goalNames.containsKey(slot)) {
            Goal g = goalsManager.getGoal(goalNames.get(slot));
            if (g == null) { // deleted since the GUI was opened
                initializeItems();
                return;
            }

            if (event.isShiftClick() && event.isRightClick()) {
                handleDeleteGoal(whoClicked, g);
            } else if (!event.getClick().isCreativeAction()) {
                whoClicked.closeInventory();
                GoalSettingsGui settingsGui = new GoalSettingsGui(g, this);
                settingsGui.openInventory(whoClicked);
            }
        }

    }

    private void handleDeleteGoal(Player player, Goal goal) {
        player.sendMessage(Utils.parseColors(Utils.withPrefix("&7Deleting goal &e" + goal.getName() + "&7...")));
        Bukkit.getScheduler().runTaskAsynchronously(PlayTimeManager.getInstance(), () -> {
            goal.kill(false);

            // Switch back to main thread for UI updates
            Bukkit.getScheduler().runTask(PlayTimeManager.getInstance(), () -> {
                player.sendMessage(Utils.parseColors(Utils.withPrefix("&aSuccessfully &7deleted goal &e" + goal.getName())));
                initializeItems();
                player.updateInventory();
            });
        });
    }

    private void createGoalDialog(Player player) {
        Component header = Utils.parseColors("&6&l➕ Goal creation");
        Component divider = Utils.parseColors("&8▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬▬");

        Component instructions = Utils.parseColors(
                "&7Create a new goal, type a new name:\n" +
                        "&7• Choose a unique name (not already in use)\n" +
                        "&7• Goal will be set as &einactive&7 by default\n" +
                        "&7• Type &c&ocancel&r&7 to exit creation\n"+
                        "Use &f/playtimegoal create &7if chat input &cdoesn't work&7\n"+
                        "&7For more info take a look at the wiki"
        );

        Component fullMessage = Component.empty()
                .append(header)
                .append(Component.newline())
                .append(divider)
                .append(Component.newline())
                .append(Component.newline())
                .append(instructions)
                .append(Component.newline())
                .append(divider);

        player.closeInventory();
        player.sendMessage(fullMessage);

        chatEventManager.startChatInput(player, (p, message) -> {
            if (!message.equalsIgnoreCase("cancel")) {
                if(!message.isEmpty()){
                    goalsManager.addGoal(new Goal(plugin, message, false));
                }
                player.sendMessage(Utils.parseColors("&aGoal &e" + message + " &ahas been created"));
            } else {
                player.sendMessage(Utils.parseColors("&cGoal creation cancelled"));
            }

            openInventory(player);
        });
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if(e.getInventory().getHolder() instanceof AllGoalsGui gui) {
            if((e.getRawSlot() < e.getInventory().getSize())) {
                e.setCancelled(true);

                gui.onGUIClick((Player)e.getWhoClicked(), e.getRawSlot(), e.getCurrentItem(), e.getAction(), e);

            }else{
                if(e.getAction().equals(InventoryAction.MOVE_TO_OTHER_INVENTORY)){
                    e.setCancelled(true);
                }
            }
        }
    }
}
