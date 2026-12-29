package me.thegabro.playtimemanager;

import me.thegabro.playtimemanager.GUIs.Goals.AllGoalsGui;
import me.thegabro.playtimemanager.GUIs.JoinStreak.AllJoinStreakRewardsGui;
import me.thegabro.playtimemanager.GUIs.Misc.ConfirmationGui;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** The admin GUIs hold buttons only: an admin's own items must not end up in them and get lost. */
@Tag("commands")
class AdminGuiProtectionTest extends PluginTestBase {

    private void assertProtected(PlayerMock admin) {
        var view = admin.getOpenInventory();
        Inventory gui = view.getTopInventory();
        ItemStack stack = new ItemStack(Material.DIAMOND, 8);

        for (ClickType click : new ClickType[]{ClickType.LEFT, ClickType.SHIFT_LEFT, ClickType.DOUBLE_CLICK}) {
            assertTrue(admin.simulateInventoryClick(view, click, gui.getSize()).isCancelled(),
                    click + " in the admin's own inventory");
        }

        InventoryDragEvent drag = new InventoryDragEvent(view, null, stack, false, Map.of(10, stack));
        server.getPluginManager().callEvent(drag);
        assertTrue(drag.isCancelled(), "dragging items over the GUI");
    }

    @Test
    void itemsCannotBePutInTheGoalsGui() {
        PlayerMock admin = server.addPlayer("GoalAdmin");
        new AllGoalsGui().openInventory(admin);
        assertProtected(admin);
    }

    @Test
    void itemsCannotBePutInTheJoinStreakGui() {
        PlayerMock admin = server.addPlayer("StreakAdmin");
        new AllJoinStreakRewardsGui().openInventory(admin);
        assertProtected(admin);
    }

    @Test
    void theConfirmationGuiIsProtectedAndItsButtonsStillWork() {
        PlayerMock admin = server.addPlayer("ConfirmAdmin");
        AtomicReference<Boolean> answer = new AtomicReference<>();
        new ConfirmationGui(new ItemStack(Material.STONE), answer::set).openInventory(admin);
        assertProtected(admin);
        assertNull(answer.get(), "clicks outside the buttons answer nothing");

        int size = admin.getOpenInventory().getTopInventory().getSize();
        for (int slot = 0; slot < size && answer.get() == null; slot++) {
            admin.simulateInventoryClick(slot);
        }
        assertNotNull(answer.get(), "a button was pressed");
    }
}
