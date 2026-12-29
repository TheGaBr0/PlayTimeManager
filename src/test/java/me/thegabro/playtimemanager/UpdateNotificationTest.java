package me.thegabro.playtimemanager;

import me.thegabro.playtimemanager.Updates.UpdateChecker;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Who is told on join that a plugin update is available. */
@Tag("updater")
class UpdateNotificationTest extends PluginTestBase {

    /** Joins with a checker that already found a newer version (no network involved). */
    private boolean isNotified(PlayerMock player) throws Exception {
        UpdateChecker checker = new UpdateChecker(plugin, "playtimemanager", "owner", "repo", "1.0.0");
        Field latest = UpdateChecker.class.getDeclaredField("latestVersion");
        latest.setAccessible(true);
        latest.set(checker, "2.0.0");

        while (player.nextComponentMessage() != null) { /* drop the messages of the real join */ }
        checker.onPlayerJoin(new PlayerJoinEvent(player, Component.empty()));
        server.getScheduler().performTicks(41);

        boolean notified = false;
        Component message;
        while ((message = player.nextComponentMessage()) != null) {
            notified |= PlainTextComponentSerializer.plainText().serialize(message).contains("NEW UPDATE IS AVAILABLE");
        }
        return notified;
    }

    @Test
    void normalPlayerIsNotNotified() throws Exception {
        assertFalse(isNotified(server.addPlayer("UpdNormal")));
    }

    @Test
    void playerWithThePermissionIsNotifiedWithoutOp() throws Exception {
        PlayerMock player = server.addPlayer("UpdPerm");
        player.addAttachment(plugin, "playtime.updatenotification", true);
        assertFalse(player.isOp());
        assertTrue(isNotified(player));
    }

    @Test
    void opIsNotifiedByDefault() throws Exception {
        PlayerMock player = server.addPlayer("UpdOp");
        player.setOp(true);
        assertTrue(isNotified(player));
    }

    @Test
    void opWithThePermissionRevokedIsNotNotified() throws Exception {
        PlayerMock player = server.addPlayer("UpdOpRevoked");
        player.setOp(true);
        player.addAttachment(plugin, "playtime.updatenotification", false);
        assertFalse(isNotified(player));
    }
}
