package net.aerh.imagegenerator.impl.tooltip;

import net.aerh.imagegenerator.data.Rarity;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MinecraftTooltipGeneratorAnsiTest {

    @Test
    void rendersNameLoreBlankLinesAndRarityFooter() {
        MinecraftTooltipGenerator generator = new MinecraftTooltipGenerator.Builder()
            .withName("Fractured Mithril Pickaxe")
            .withRarity(Rarity.byName("uncommon"))
            .withType("PICKAXE")
            .withItemLore("&7Breaking Power 5\n\n&bDamage: &c+30")
            .build();

        assertEquals(
            """
            \u001B[38;2;85;255;85mFractured Mithril Pickaxe
            \u001B[38;2;170;170;170mBreaking Power 5

            \u001B[38;2;85;255;255mDamage: \u001B[38;2;255;85;85m+30
            \u001B[1;38;2;85;255;85mUNCOMMON PICKAXE\
            """,
            generator.renderAnsi()
        );
    }

    @Test
    void usesStandardAnsiColorsOnlyForExactPaletteMatches() {
        MinecraftTooltipGenerator generator = new MinecraftTooltipGenerator.Builder()
            .withItemLore("&#ff0000Red\n&#123456Custom")
            .build();

        assertEquals(
            "\u001B[91mRed\n\u001B[38;2;18;52;86mCustom",
            generator.renderAnsi(true)
        );
    }

    @Test
    void doesntUseStandardAnsiColorsOnlyForExactPaletteMatchesWhenSpecified() {
        MinecraftTooltipGenerator generator = new MinecraftTooltipGenerator.Builder()
            .withItemLore("&#ff0000Red\n&#123456Custom")
            .build();

        assertEquals(
            "[38;2;255;0;0mRed\n\u001B[38;2;18;52;86mCustom",
            generator.renderAnsi(false)
        );
    }

    @Test
    void canDisableStandardAnsiColorMapping() {
        MinecraftTooltipGenerator generator = new MinecraftTooltipGenerator.Builder()
            .withItemLore("&#ff0000Red\n&#123456Custom")
            .build();

        assertEquals(
            "\u001B[38;2;255;0;0mRed\n\u001B[38;2;18;52;86mCustom",
            generator.renderAnsi(false)
        );
    }

    @Test
    void rendersFormattingAndReplacesObfuscatedRunsWithStrikethroughX() {
        MinecraftTooltipGenerator generator = new MinecraftTooltipGenerator.Builder()
            .withItemLore("&lBold\n&rPlain\n&oItalic\n&nUnderline\n&mStrike\n&kHidden")
            .build();

        assertEquals(
            """
            \u001B[1;38;2;170;170;170mBold
            \u001B[22mPlain
            \u001B[3mItalic
            \u001B[4mUnderline
            \u001B[9mStrike
            \u001B[29;9mX\
            """,
            generator.renderAnsi()
        );
    }
}
