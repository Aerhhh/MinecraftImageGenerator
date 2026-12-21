package net.aerh.imagegenerator.impl;

import net.aerh.imagegenerator.testsupport.ImageAssertions;
import org.junit.jupiter.api.Test;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MinecraftItemGeneratorStackSizeTest {

    @Test
    void defaultAndSingleItemStackRenderIdentically() {
        BufferedImage defaultImage = new MinecraftItemGenerator.Builder().withItem("stone").build()
            .generate().getImage();
        BufferedImage singleImage = new MinecraftItemGenerator.Builder().withItem("stone").withStackSize(1).build()
            .generate().getImage();

        ImageAssertions.assertPixelsEqual(defaultImage, singleImage, "stack size 1");
    }

    @Test
    void stackSizeDrawsCountAtTheBottomRight() {
        BufferedImage plain = new MinecraftItemGenerator.Builder().withItem("stone").build()
            .generate().getImage();
        BufferedImage stacked = new MinecraftItemGenerator.Builder().withItem("stone").withStackSize(12).build()
            .generate().getImage();

        assertEquals(plain.getWidth(), stacked.getWidth());
        assertEquals(plain.getHeight(), stacked.getHeight());

        BufferedImage expected = new BufferedImage(plain.getWidth(), plain.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = expected.createGraphics();
        try {
            graphics.drawImage(plain, 0, 0, null);
            int scale = 16;
            int slotSize = 18 * scale;
            MinecraftInventoryGenerator.drawStackCount(graphics, 12,
                expected.getWidth() - slotSize, expected.getHeight() - slotSize, scale);
        } finally {
            graphics.dispose();
        }

        ImageAssertions.assertPixelsEqual(expected, stacked, "stack count badge placement");
    }

    @Test
    void stackSizeMustBeWithinInventoryLimits() {
        MinecraftItemGenerator.Builder builder = new MinecraftItemGenerator.Builder();

        assertThrows(IllegalArgumentException.class, () -> builder.withStackSize(0));
        assertThrows(IllegalArgumentException.class, () -> builder.withStackSize(65));
    }
}
