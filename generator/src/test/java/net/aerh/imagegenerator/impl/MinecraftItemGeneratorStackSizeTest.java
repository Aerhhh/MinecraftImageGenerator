package net.aerh.imagegenerator.impl;

import net.aerh.imagegenerator.testsupport.ImageAssertions;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

        int changedPixels = 0;
        int minX = stacked.getWidth();
        int minY = stacked.getHeight();
        int maxX = 0;
        int maxY = 0;
        for (int y = 0; y < stacked.getHeight(); y++) {
            for (int x = 0; x < stacked.getWidth(); x++) {
                if (plain.getRGB(x, y) != stacked.getRGB(x, y)) {
                    changedPixels++;
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }

        assertTrue(changedPixels > 0, "stack count should add visible pixels");
        assertTrue(minX >= 100, "stack count should be in the lower-right area");
        assertTrue(minY >= 100, "stack count should be in the lower-right area");
        assertTrue(maxX >= 200, "stack count should reach the right edge");
        assertTrue(maxY >= 200, "stack count should reach the bottom edge");
    }

    @Test
    void stackSizeMustBeWithinInventoryLimits() {
        MinecraftItemGenerator.Builder builder = new MinecraftItemGenerator.Builder();

        assertThrows(IllegalArgumentException.class, () -> builder.withStackSize(0));
        assertThrows(IllegalArgumentException.class, () -> builder.withStackSize(65));
    }
}
