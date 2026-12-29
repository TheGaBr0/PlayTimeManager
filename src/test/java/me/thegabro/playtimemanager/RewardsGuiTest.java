package me.thegabro.playtimemanager;

import me.thegabro.playtimemanager.Database.DatabaseHandler;
import me.thegabro.playtimemanager.JoinStreaks.ManagingClasses.JoinStreaksManager;
import me.thegabro.playtimemanager.JoinStreaks.ManagingClasses.RewardRegistry;
import me.thegabro.playtimemanager.JoinStreaks.Models.JoinStreakReward;
import me.thegabro.playtimemanager.Users.OnlineUsersManager;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** /claimrewards: what the rewards GUI shows and what clicking in it does. */
@Tag("joinstreak")
class RewardsGuiTest extends PluginTestBase {
    private static final List<String> EXECUTED = new CopyOnWriteArrayList<>();
    private static final int CLAIM_ALL_SLOT = 46;
    private static final int FILTER_LOCKED_SLOT = 5;
    private static final int NEXT_PAGE_SLOT = 50;
    private int nextRewardId = 500;

    @BeforeAll
    void registerRewardProbe() {
        server.getCommandMap().register("test", new Command("rewardprobe") {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                EXECUTED.add(String.join(" ", args));
                return true;
            }
        });
    }

    @BeforeEach
    void noRewardsBetweenTests() {
        RewardRegistry.getInstance().clearRewards();
        plugin.getConfiguration().set("rewards-check-schedule-activation", true);
    }

    @AfterEach
    void everybodyLeaves() throws Exception {
        for (Player online : List.copyOf(server.getOnlinePlayers())) {
            ((PlayerMock) online).disconnect();
        }
        settle();
    }

    private JoinStreakReward reward(int requiredJoins, String tag) {
        JoinStreakReward reward = new JoinStreakReward(nextRewardId++, requiredJoins);
        reward.addCommand("rewardprobe " + tag + " PLAYER_NAME");
        RewardRegistry.getInstance().addReward(reward);
        return reward;
    }

    private long given(String tag) {
        return EXECUTED.stream().filter(c -> c.startsWith(tag + " ")).count();
    }

    /** A player who joined without the automatic claim permission, so the reward waits in the GUI. */
    private PlayerMock joinWithoutAutoClaim(String name) throws Exception {
        PlayerMock player = new PlayerMock(server, name, UUID.randomUUID());
        player.addAttachment(plugin, "playtime.joinstreak.claim.automatic", false);
        server.addPlayer(player);
        settle();
        return player;
    }

    private Inventory openRewardsGui(PlayerMock player) throws Exception {
        server.execute("claimrewards", player);
        settle();
        return player.getOpenInventory().getTopInventory();
    }

    /** The "reward_type" the plugin stamps on a reward item (CLAIMABLE, CLAIMED, LOCKED), or null. */
    private String rewardType(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer()
                .get(new NamespacedKey(plugin, "reward_type"), PersistentDataType.STRING);
    }

    private List<Integer> slotsOfType(Inventory gui, String type) {
        List<Integer> slots = new ArrayList<>();
        for (int slot = 0; slot < gui.getSize(); slot++) {
            if (type.equals(rewardType(gui.getItem(slot)))) slots.add(slot);
        }
        return slots;
    }

    @Test
    void anAvailableRewardCanBeClaimedWithAClick() throws Exception {
        reward(1, "clickme");
        reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("Clicker");
        var streaks = DatabaseHandler.getInstance().getStreakDAO();
        assertEquals(1, streaks.getRewardsToBeClaimed(player.getUniqueId().toString()).size(), "setup: waiting");

        Inventory gui = openRewardsGui(player);
        List<Integer> claimable = slotsOfType(gui, "CLAIMABLE");
        assertEquals(1, claimable.size(), "the GUI offers the reward");

        player.simulateInventoryClick(claimable.get(0));
        settle();

        assertEquals(1, given("clickme"), "the reward command ran");
        assertTrue(EXECUTED.contains("clickme Clicker"));
        assertTrue(streaks.getRewardsToBeClaimed(player.getUniqueId().toString()).isEmpty(), "no longer waiting");
        assertEquals(1, streaks.getReceivedRewards(player.getUniqueId().toString()).size(), "recorded as received");
        assertTrue(slotsOfType(player.getOpenInventory().getTopInventory(), "CLAIMABLE").isEmpty(),
                "and the GUI no longer offers it");
    }

    @Test
    void claimAllClaimsEveryWaitingReward() throws Exception {
        reward(1, "allA");
        reward(2, "allB");
        reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("AllClaimer");
        // The end of the cycle: the second day's reward becomes available too
        JoinStreaksManager.getInstance().resetMissingPlayerStreaksAsync();
        settle();
        var streaks = DatabaseHandler.getInstance().getStreakDAO();
        assertEquals(2, streaks.getRewardsToBeClaimed(player.getUniqueId().toString()).size(), "setup: two waiting");

        openRewardsGui(player);
        player.simulateInventoryClick(CLAIM_ALL_SLOT);
        settle();

        assertEquals(1, given("allA"));
        assertEquals(1, given("allB"));
        assertTrue(streaks.getRewardsToBeClaimed(player.getUniqueId().toString()).isEmpty());
        assertEquals(2, streaks.getReceivedRewards(player.getUniqueId().toString()).size());
    }

    @Test
    void whoOnlyLooksAtAnotherPlayersRewardsCannotClaimThem() throws Exception {
        reward(1, "stolen");
        reward(50, "far");
        PlayerMock owner = joinWithoutAutoClaim("RewardOwner");
        PlayerMock watcher = server.addPlayer("RewardWatcher");
        watcher.setOp(true); // seeplayer needs playtime.joinstreak.seeplayer
        settle();

        server.execute("playtimejoinstreak", watcher, "seeplayer", "RewardOwner");
        settle();
        Inventory gui = watcher.getOpenInventory().getTopInventory();
        assertNotNull(gui, "the watcher sees the owner's rewards");
        List<Integer> claimable = slotsOfType(gui, "CLAIMABLE");
        assertEquals(1, claimable.size());

        watcher.simulateInventoryClick(claimable.get(0));
        watcher.simulateInventoryClick(CLAIM_ALL_SLOT);
        settle();

        // (the watcher is an operator, so they get their own reward at login: only the owner's matters)
        assertFalse(EXECUTED.contains("stolen RewardOwner"), "the owner's reward was not given away");
        assertEquals(1, DatabaseHandler.getInstance().getStreakDAO()
                .getRewardsToBeClaimed(owner.getUniqueId().toString()).size(), "still waiting for the owner");
    }

    /** An item carrying the same data the GUI stamps on a claimable reward, as a creative client could make. */
    private ItemStack forgedClaimable(JoinStreakReward reward, int requiredJoins) {
        ItemStack item = new ItemStack(Material.PAPER);
        ItemMeta meta = item.getItemMeta();
        var pdc = meta.getPersistentDataContainer();
        pdc.set(new NamespacedKey(plugin, "reward_type"), PersistentDataType.STRING, "CLAIMABLE");
        pdc.set(new NamespacedKey(plugin, "reward_id"), PersistentDataType.STRING, reward.getId() + "." + requiredJoins);
        item.setItemMeta(meta);
        return item;
    }

    @Test
    void aForgedRewardItemInThePlayersOwnInventoryClaimsNothing() throws Exception {
        reward(1, "waiting");
        JoinStreakReward locked = reward(50, "forged");
        PlayerMock player = joinWithoutAutoClaim("Forger");

        Inventory gui = openRewardsGui(player);
        player.getInventory().setItem(0, forgedClaimable(locked, 50));
        var view = player.getOpenInventory();
        int ownSlotZero = -1; // raw slot of the player's slot 0, somewhere below the GUI
        for (int raw = gui.getSize(); raw < view.countSlots(); raw++) {
            if ("CLAIMABLE".equals(rewardType(view.getItem(raw)))) { ownSlotZero = raw; break; }
        }
        assertTrue(ownSlotZero >= gui.getSize(), "setup: forged item in the player's own inventory");

        for (int i = 0; i < 3; i++) {
            player.simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT, ownSlotZero);
        }
        settle();

        assertEquals(0, given("forged"), "a click in the player's own inventory is not a GUI action");
        assertEquals(0, given("waiting"), "nor does it claim what was legitimately waiting");
        assertTrue(DatabaseHandler.getInstance().getStreakDAO()
                .getReceivedRewards(player.getUniqueId().toString()).isEmpty(), "nothing recorded as received");
    }

    @Test
    void aRewardThatIsNotWaitingCannotBeClaimedFromTheGui() throws Exception {
        reward(1, "waiting");
        JoinStreakReward locked = reward(50, "notyet");
        PlayerMock player = joinWithoutAutoClaim("Stale");

        Inventory gui = openRewardsGui(player);
        int slot = slotsOfType(gui, "CLAIMABLE").get(0);
        gui.setItem(slot, forgedClaimable(locked, 50)); // a stale or tampered GUI item

        player.simulateInventoryClick(slot);
        settle();

        assertEquals(0, given("notyet"), "only rewards waiting for the player can be claimed");
        assertTrue(DatabaseHandler.getInstance().getStreakDAO()
                .getReceivedRewards(player.getUniqueId().toString()).isEmpty());
    }

    @Test
    void theFilterButtonsSwitchBetweenAvailableAndLockedRewards() throws Exception {
        reward(1, "avail");
        reward(50, "locked");
        PlayerMock player = joinWithoutAutoClaim("Filterer");

        Inventory gui = openRewardsGui(player);
        assertEquals(1, slotsOfType(gui, "CLAIMABLE").size(), "available is shown by default");
        assertTrue(slotsOfType(gui, "LOCKED").isEmpty());

        player.simulateInventoryClick(FILTER_LOCKED_SLOT);
        settle();
        Inventory locked = player.getOpenInventory().getTopInventory();
        assertTrue(slotsOfType(locked, "CLAIMABLE").isEmpty(), "the locked filter hides the claimable one");
        assertFalse(slotsOfType(locked, "LOCKED").isEmpty(), "and shows the rewards that are still locked");
    }

    @Test
    void closingTheGuiEndsItsSession() throws Exception {
        reward(1, "session");
        reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("Sessional2");
        Inventory gui = openRewardsGui(player);
        assertNotNull(gui);

        player.closeInventory();
        settle();

        assertFalse(me.thegabro.playtimemanager.GUIs.InventoryListener.getInstance()
                .hasActiveGUI(player.getUniqueId()), "the GUI is no longer registered for the player");
    }

    @Test
    void claimAllSkipsARewardThatIsNotConfiguredAnymore() throws Exception {
        reward(1, "deleted");
        JoinStreakReward kept = reward(2, "kept");
        JoinStreakReward far = reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("Survivor");
        JoinStreaksManager.getInstance().resetMissingPlayerStreaksAsync();
        settle();
        var streaks = DatabaseHandler.getInstance().getStreakDAO();
        assertEquals(2, streaks.getRewardsToBeClaimed(player.getUniqueId().toString()).size(), "setup: two waiting");

        // As after deleting the first reward's file by hand and reloading
        RewardRegistry.getInstance().clearRewards();
        RewardRegistry.getInstance().addReward(kept);
        RewardRegistry.getInstance().addReward(far);
        openRewardsGui(player);
        player.simulateInventoryClick(CLAIM_ALL_SLOT);
        settle();

        assertEquals(0, given("deleted"));
        assertEquals(1, given("kept"), "the other rewards are still claimed");
        assertEquals(1, streaks.getRewardsToBeClaimed(player.getUniqueId().toString()).size(),
                "the missing one is not lost: it can be claimed if its file comes back");
    }

    @Test
    void anOldRewardCanBeClaimedAfterItsRequiredJoinsChanged() throws Exception {
        JoinStreakReward old = reward(1, "changed");
        reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("Patient");
        OnlineUsersManager.getInstance().getOnlineUser("Patient").migrateUnclaimedRewardsAsync(null); // it now waits from a past cycle
        settle();

        // The same reward, now for another join count (its file would otherwise win over the new value)
        assertTrue(new java.io.File(plugin.getDataFolder(), "Rewards/" + old.getId() + ".yml").delete());
        RewardRegistry.getInstance().clearRewards();
        JoinStreakReward changed = new JoinStreakReward(old.getId(), 30);
        changed.addCommand("rewardprobe changed PLAYER_NAME");
        RewardRegistry.getInstance().addReward(changed);

        List<Integer> claimable = slotsOfType(openRewardsGui(player), "CLAIMABLE");
        assertEquals(1, claimable.size(), "setup: still offered");
        player.simulateInventoryClick(claimable.get(0));
        settle();

        assertEquals(1, given("changed"));
        assertTrue(DatabaseHandler.getInstance().getStreakDAO()
                .getRewardsToBeClaimed(player.getUniqueId().toString()).isEmpty());
    }

    @Test
    void aRewardCannotBeClaimedTwiceWhenUsersAreReloadedWithTheGuiOpen() throws Exception {
        reward(1, "once");
        reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("Reloaded");
        int slot = slotsOfType(openRewardsGui(player), "CLAIMABLE").get(0);

        // What /playtimereload does to the online users
        OnlineUsersManager users = OnlineUsersManager.getInstance();
        users.removeOnlineUser(users.getOnlineUser("Reloaded"));
        users.loadOnlineUsers(null);
        settle();

        player.simulateInventoryClick(slot);
        settle();
        assertEquals(1, given("once"), "claimed from the GUI opened before the reload");

        assertTrue(users.getOnlineUser("Reloaded").getRewardsToBeClaimed().isEmpty(), "not waiting anymore");
        player.closeInventory();
        assertTrue(slotsOfType(openRewardsGui(player), "CLAIMABLE").isEmpty(), "and not offered again");
    }

    @Test
    void nothingIsClaimedWhileUsersAreBeingReloaded() throws Exception {
        reward(1, "midreload");
        reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("MidReload");
        int slot = slotsOfType(openRewardsGui(player), "CLAIMABLE").get(0);

        OnlineUsersManager users = OnlineUsersManager.getInstance();
        users.removeOnlineUser(users.getOnlineUser("MidReload"));
        player.simulateInventoryClick(slot);
        player.simulateInventoryClick(CLAIM_ALL_SLOT);
        settle();
        assertEquals(0, given("midreload"));

        users.loadOnlineUsers(null);
        settle();
        player.simulateInventoryClick(slot);
        settle();
        assertEquals(1, given("midreload"), "it can be claimed once the reload is over");
    }

    @Test
    void claimingTheOnlyRewardOfTheLastPageGoesBackToThePreviousOne() throws Exception {
        for (int i = 0; i < 29; i++) reward(1, "page"); // one more than a page holds
        reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("Pager");
        assertEquals(28, slotsOfType(openRewardsGui(player), "CLAIMABLE").size(), "setup: a full first page");

        player.simulateInventoryClick(NEXT_PAGE_SLOT);
        List<Integer> lastPage = slotsOfType(player.getOpenInventory().getTopInventory(), "CLAIMABLE");
        assertEquals(1, lastPage.size(), "setup: one reward on the second page");
        player.simulateInventoryClick(lastPage.get(0));
        settle();

        assertEquals(1, given("page"));
        assertEquals(28, slotsOfType(player.getOpenInventory().getTopInventory(), "CLAIMABLE").size());
    }

    @Test
    void onlyTheLeadingSlashOfARewardCommandIsRemoved() throws Exception {
        JoinStreakReward reward = reward(1, "slash");
        reward.addCommand("rewardprobe link https://example.com");
        reward.addCommand("/rewardprobe lead https://example.com");
        reward(50, "far");
        PlayerMock player = joinWithoutAutoClaim("Slasher");
        openRewardsGui(player);
        player.simulateInventoryClick(CLAIM_ALL_SLOT);
        settle();

        assertTrue(EXECUTED.contains("link https://example.com"), EXECUTED.toString());
        assertTrue(EXECUTED.contains("lead https://example.com"), EXECUTED.toString());
    }
}
