package me.thegabro.playtimemanager;

import me.thegabro.playtimemanager.GUIs.Goals.AllGoalsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalRequirementsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalRewardsGui;
import me.thegabro.playtimemanager.GUIs.Goals.GoalSettingsGui;
import me.thegabro.playtimemanager.GUIs.Misc.ConfirmationGui;
import me.thegabro.playtimemanager.Goals.Goal;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** The goal GUIs must use real colors: a code left in the text can be shown to the player as it is. */
@Tag("goals")
class GoalGuiColorsTest extends PluginTestBase {
    private static final Pattern RAW_CODE = Pattern.compile("[&§][0-9a-fk-orA-FK-OR#]");

    private void assertNoRawCodes(PlayerMock admin, String gui) {
        Inventory inventory = admin.getOpenInventory().getTopInventory();
        int texts = 0;
        for (ItemStack item : inventory.getContents()) {
            if (item == null || !item.hasItemMeta()) continue;
            List<Component> lines = new ArrayList<>();
            if (item.getItemMeta().displayName() != null) lines.add(item.getItemMeta().displayName());
            if (item.getItemMeta().lore() != null) lines.addAll(item.getItemMeta().lore());
            for (Component line : lines) {
                String text = PlainTextComponentSerializer.plainText().serialize(line);
                assertFalse(RAW_CODE.matcher(text).find(), gui + ": " + text);
                texts++;
            }
        }
        assertTrue(texts > 0, gui + " shows some text");
    }

    @Test
    void noGoalGuiShowsRawColorCodes() {
        PlayerMock admin = server.addPlayer("ColorAdmin");
        Goal goal = new Goal(plugin, "colors", true);
        goal.addCommand("say hi");

        AllGoalsGui all = new AllGoalsGui();
        all.openInventory(admin);
        assertNoRawCodes(admin, "all goals");

        GoalSettingsGui settings = new GoalSettingsGui(goal, all);
        for (boolean on : new boolean[]{true, false}) { // the texts depend on the options
            goal.setRepeatable(on);
            goal.setPerPlayerCheck(on);
            goal.setOfflineRewardEnabling(on);
            settings = new GoalSettingsGui(goal, all);
            settings.openInventory(admin);
            assertNoRawCodes(admin, "goal settings");
        }

        new GoalRequirementsGui(goal, settings).openInventory(admin);
        assertNoRawCodes(admin, "goal requirements");
        new GoalRewardsGui(goal, settings).openInventory(admin);
        assertNoRawCodes(admin, "goal rewards");
        new ConfirmationGui(new ItemStack(Material.STONE), answer -> {}).openInventory(admin);
        assertNoRawCodes(admin, "confirmation");
    }
}
