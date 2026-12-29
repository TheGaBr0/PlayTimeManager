package me.thegabro.playtimemanager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Legacy codes must give the same component as the MiniMessage tags they stand for. */
class ColorParsingTest {

    private static void assertParsesAs(String miniMessage, String input) {
        assertEquals(MiniMessage.miniMessage().deserialize(miniMessage), Utils.parseColors(input), input);
    }

    @Test
    void legacyCodesAreParsed() {
        assertParsesAs("<gray><#FF8000>Hex", "&7&#FF8000Hex");
        assertParsesAs("<gold><bold>Title <reset><gray>text", "&6&LTitle &r§7text");
    }

    @Test
    void aColorCodeEndsTheStylesBeforeIt() {
        assertParsesAs("<gold><bold>Title <!bold><gray>text", "&6&lTitle &7text");
        assertParsesAs("<bold><italic>A<!bold><!italic><#FF8000>B<red>C", "&l&oA&#FF8000B&cC");
    }

    @Test
    void stylesFromMiniMessageTagsSurviveColorCodes() {
        assertParsesAs("<bold><red>A<gray>B</bold>C", "<bold>&cA&7B</bold>C");
    }

    @Test
    void aColorCodeDoesNotCloseMiniMessageTags() {
        assertParsesAs("<bold>A <hover:show_text:'tip'>B <!bold><gray>C</hover> D", "&lA <hover:show_text:'tip'>B &7C</hover> D");
    }

    @Test
    void stripColorRemovesEverySupportedFormat() {
        assertEquals("Daily reward for %PLAYER_NAME%", Utils.stripColor(
                "&6&LDaily §ereward &#FF8000for <gradient:red:blue>%PLAYER_NAME%</gradient>"));
        assertEquals("Tom & Jerry <3", Utils.stripColor("Tom & Jerry <3"));
    }
}
