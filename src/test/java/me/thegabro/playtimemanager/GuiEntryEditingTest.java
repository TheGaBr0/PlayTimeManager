package me.thegabro.playtimemanager;

import me.thegabro.playtimemanager.GUIs.Goals.AllGoalsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalRequirementsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalRewardsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalSettingsGui;
import me.thegabro.playtimemanager.GUIs.JoinStreak.AllJoinStreakRewardsGui;
import me.thegabro.playtimemanager.GUIs.JoinStreak.JoinStreakRewardPrizesGui;
import me.thegabro.playtimemanager.GUIs.JoinStreak.JoinStreakRewardSettingsGui;
import me.thegabro.playtimemanager.Goals.Goal;
import me.thegabro.playtimemanager.Goals.GoalsManager;
import me.thegabro.playtimemanager.JoinStreaks.Models.JoinStreakReward;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Entries with color codes or tags are shown as typed, and can be edited and deleted like the others. */
@Tag("goals")
@Tag("joinstreak")
class GuiEntryEditingTest extends PluginTestBase {
    private static final String PLAIN = "/say plain";
    private static final String COLORED = "/broadcast &aWell <bold>done</bold> &#FF8000PLAYER_NAME";
    private static final String EDITED = "/broadcast &cEdited";

    private String nameAt(PlayerMock admin, int slot) {
        return PlainTextComponentSerializer.plainText().serialize(
                admin.getOpenInventory().getTopInventory().getItem(slot).getItemMeta().displayName());
    }

    private void click(PlayerMock admin, ClickType type, int slot) {
        admin.simulateInventoryClick(admin.getOpenInventory(), type, slot);
    }

    private String messagesOf(PlayerMock player) {
        StringBuilder text = new StringBuilder();
        Component message;
        while ((message = player.nextComponentMessage()) != null) {
            text.append(PlainTextComponentSerializer.plainText().serialize(message)).append('\n');
        }
        return text.toString();
    }

    /** Slot 0 holds the permission, 1 the plain command and 2 the colored one. */
    private void editThenDeleteTheColoredCommand(PlayerMock admin, List<String> commands) {
        assertEquals(COLORED, nameAt(admin, 2), "shown as typed");

        messagesOf(admin);
        click(admin, ClickType.LEFT, 2);
        assertTrue(messagesOf(admin).contains("Current Command: " + COLORED), "the dialog shows it as typed too");
        server.getPluginManager().callEvent(new PlayerCommandPreprocessEvent(admin, EDITED));
        server.getScheduler().performTicks(2);
        assertEquals(List.of(PLAIN, EDITED), commands, "the old command is replaced");
        assertTrue(messagesOf(admin).contains("edited successfully"));

        click(admin, ClickType.SHIFT_RIGHT, 2);
        assertEquals(List.of(PLAIN), commands, "and the new one can be deleted");

        click(admin, ClickType.SHIFT_RIGHT, 2); // now an empty slot
        assertEquals(List.of(PLAIN), commands);
    }

    @Test
    void goalRewardCommands() {
        PlayerMock admin = server.addPlayer("GoalEditor");
        Goal goal = new Goal(plugin, "editing", true);
        goal.addPermission("some.permission");
        goal.addCommand(PLAIN);
        goal.addCommand(COLORED);
        new GoalRewardsGui(goal, new GoalSettingsGui(goal, new AllGoalsGui())).openInventory(admin);

        editThenDeleteTheColoredCommand(admin, goal.getRewardCommands());
        click(admin, ClickType.SHIFT_RIGHT, 0);
        assertTrue(goal.getRewardPermissions().isEmpty(), "permissions can be deleted too");
    }

    @Test
    void joinStreakRewardCommands() {
        PlayerMock admin = server.addPlayer("StreakEditor");
        JoinStreakReward reward = new JoinStreakReward(900, 5);
        reward.addPermission("some.permission");
        reward.addCommand(PLAIN);
        reward.addCommand(COLORED);
        new JoinStreakRewardPrizesGui(reward, new JoinStreakRewardSettingsGui(reward, new AllJoinStreakRewardsGui()))
                .openInventory(admin);

        editThenDeleteTheColoredCommand(admin, reward.getCommands());
    }

    @Test
    void goalPlaceholderConditions() {
        PlayerMock admin = server.addPlayer("ConditionEditor");
        Goal goal = new Goal(plugin, "conditions", true);
        String condition = "%some_rank% == &6VIP";
        goal.addPlaceholderCondition(condition);
        new GoalRequirementsGui(goal, new GoalSettingsGui(goal, new AllGoalsGui())).openInventory(admin);

        assertEquals(condition, nameAt(admin, 0));
        click(admin, ClickType.SHIFT_RIGHT, 0);
        assertTrue(goal.getRequirements().getPlaceholderConditions().isEmpty());
    }

    @Test
    void aGoalWithAColorCodeInItsNameCanBeOpened() {
        PlayerMock admin = server.addPlayer("NameEditor");
        GoalsManager.getInstance().clearGoals();
        GoalsManager.getInstance().addGoal(new Goal(plugin, "&aVip", true));
        new AllGoalsGui().openInventory(admin);

        int slot = 10; // the first one inside the border
        assertEquals("&aVip", nameAt(admin, slot));
        click(admin, ClickType.LEFT, slot);
        assertInstanceOf(GoalSettingsGui.class, admin.getOpenInventory().getTopInventory().getHolder());
    }
}
