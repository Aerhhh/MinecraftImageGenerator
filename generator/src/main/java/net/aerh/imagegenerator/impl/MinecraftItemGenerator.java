package net.aerh.imagegenerator.impl;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.ToString;
import lombok.extern.slf4j.Slf4j;
import net.aerh.imagegenerator.context.GenerationContext;
import net.aerh.imagegenerator.Generator;
import net.aerh.imagegenerator.builder.ClassBuilder;
import net.aerh.imagegenerator.effect.EffectContext;
import net.aerh.imagegenerator.effect.EffectPipeline;
import net.aerh.imagegenerator.effect.impl.DurabilityBarEffect;
import net.aerh.imagegenerator.effect.impl.GlintImageEffect;
import net.aerh.imagegenerator.effect.impl.HoverImageEffect;
import net.aerh.imagegenerator.effect.impl.OverlayApplicationEffect;
import net.aerh.imagegenerator.exception.GeneratorException;
import net.aerh.imagegenerator.item.GeneratedObject;
import net.aerh.imagegenerator.pack.AnimationTimeline;
import net.aerh.imagegenerator.pack.CustomModelData;
import net.aerh.imagegenerator.pack.DyeColors;
import net.aerh.imagegenerator.pack.ItemDamage;
import net.aerh.imagegenerator.pack.ItemState;
import net.aerh.imagegenerator.pack.PackAnimatedVisual;
import net.aerh.imagegenerator.pack.PackId;
import net.aerh.imagegenerator.pack.PackItemVisual;
import net.aerh.imagegenerator.pack.PackRepository;
import net.aerh.imagegenerator.pack.PackSprites;
import net.aerh.imagegenerator.spritesheet.OverlayLoader;
import net.aerh.imagegenerator.spritesheet.Spritesheet;
import net.aerh.imagegenerator.util.AnimatedGifEncoder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@ToString
public class MinecraftItemGenerator implements Generator {

    /**
     * Canvas px per GUI px for elements renders, matching the established 256-per-16 sprite
     * canvas convention ({@link PackSprites#scaleToCanvas}).
     */
    private static final int ELEMENTS_PX_PER_GUI_PX = 16;

    private final String itemId;
    @Nullable
    private final String itemModel;
    private final CustomModelData customModelData;
    // Nullable and non-transient: absent damage must key differently from damage 0/max in the
    // reflective render cache key, exactly like customModelData.
    @Nullable
    private final ItemDamage itemDamage;
    private final boolean fullGuiRotations;
    private final String data;
    private final String color;
    // The color read as a dyed color, or null when it is absent or not a dye color (vanilla
    // overlay color names stay valid for vanilla items). Derived from color, so it adds nothing
    // new to the render cache key.
    @Nullable
    private final Integer dyedColor;
    private final int stackSize;
    private final boolean enchanted;
    private final boolean hoverEffect;
    private final Integer durabilityPercent;
    private final OverlayLoader overlayLoader;
    private final EffectPipeline effectPipeline;
    @Nullable
    private final PackId packId;
    @ToString.Exclude
    private final transient PackRepository packRepository;

    @Override
    public @NotNull GeneratedObject render(@Nullable GenerationContext generationContext) {
        log.debug("Rendering item '{}' ({})", displayId(), this);

        if (PackId.isActive(packId)) {
            GeneratedObject animated = renderAnimatedTextures();
            if (animated != null) {
                return animated;
            }
        }

        // Load base item texture: selected pack first, then the vanilla spritesheet
        BaseTexture base = resolveBaseTexture();

        // Create initial effect context
        EffectContext.Builder contextBuilder = new EffectContext.Builder()
            .withImage(base.image())
            .withItemId(displayId())
            .withEnchanted(enchanted)
            .withHovered(hoverEffect)
            .putMetadata("data", data)
            .putMetadata("color", color)
            .putMetadata(OverlayApplicationEffect.PACK_VISUAL_METADATA, base.fromPack());

        if (durabilityPercent != null) {
            contextBuilder.putMetadata("durabilityPercent", durabilityPercent);
        }

        EffectContext context = contextBuilder.build();

        // Execute effect pipeline (overlay, glint, hover, durability)
        context = effectPipeline.execute(context);

        BufferedImage finalImage = context.getImage();

        if (context.isAnimated()) {
            try {
                List<BufferedImage> frames = context.getAnimationFrames().stream()
                    .map(this::withStackSize)
                    .toList();
                byte[] gifData = AnimatedGifEncoder.encode(
                    frames,
                    context.getFrameDelayMs()
                );
                log.debug("Rendered animated item '{}' ({} frames, delay {}ms)",
                    displayId(), frames.size(), context.getFrameDelayMs());
                return new GeneratedObject(gifData, frames, context.getFrameDelayMs());
            } catch (IOException e) {
                throw new GeneratorException("Failed to encode animation", e);
            }
        }

        log.debug("Rendered static item '{}' (dimensions {}x{})",
            displayId(), finalImage.getWidth(), finalImage.getHeight());
        return new GeneratedObject(withStackSize(finalImage));
    }

    /** The identifier used for logs, effect metadata and error messages. */
    private String displayId() {
        return itemModel != null ? itemModel : itemId;
    }

    /**
     * The animated-textures render: when the pack visual uses at least one animated texture,
     * every timeline step renders one canvas (static effects applied per frame) and the result
     * is the GIF form of {@link GeneratedObject} with per-frame delays. Null when the item is
     * absent from the pack or none of its textures animate - the caller renders the static
     * image exactly as before.
     *
     * <p>The enchant glint is NOT applied on this path (its 33 ms cycle cannot join the
     * tick-based texture timeline); an enchanted item logs a warning and renders unglinted.
     * Hover, overlay and durability effects apply per frame as usual.
     */
    @Nullable
    private GeneratedObject renderAnimatedTextures() {
        String packRef = itemModel != null ? namespacedItemModel() : itemId;
        PackAnimatedVisual animation = packRepository.resolveItemVisualAnimation(
            packId, packRef, packItemState(), itemDamage, ELEMENTS_PX_PER_GUI_PX, fullGuiRotations).orElse(null);
        if (animation == null) {
            return null;
        }
        requireDyeColorForPackVisual();
        if (enchanted) {
            log.warn("Item '{}': the enchant glint is not applied while animated pack textures drive the output",
                displayId());
        }
        List<BufferedImage> frames = new ArrayList<>(animation.steps().size());
        for (PackItemVisual visual : animation.steps()) {
            BufferedImage base = switch (visual) {
                case PackItemVisual.Sprite sprite -> PackSprites.scaleToCanvas(sprite.sprite(), 256);
                case PackItemVisual.ElementsRaster raster -> raster.image();
            };
            frames.add(withStackSize(applyStaticEffects(base)));
        }
        List<Integer> delaysMs = animation.stepTicks().stream()
            .map(AnimationTimeline::ticksToMillis)
            .toList();
        try {
            byte[] gifData = AnimatedGifEncoder.encode(frames, delaysMs);
            log.debug("Rendered texture-animated item '{}' ({} frames)", displayId(), frames.size());
            return new GeneratedObject(gifData, frames, delaysMs);
        } catch (IOException e) {
            throw new GeneratorException("Failed to encode animation", e);
        }
    }

    /**
     * Runs the effect pipeline over one animation frame with the glint suppressed (see
     * {@link #renderAnimatedTextures()}); every other effect sees the same context the static
     * path builds.
     */
    private BufferedImage applyStaticEffects(BufferedImage base) {
        EffectContext.Builder contextBuilder = new EffectContext.Builder()
            .withImage(base)
            .withItemId(displayId())
            .withEnchanted(false)
            .withHovered(hoverEffect)
            .putMetadata("data", data)
            .putMetadata("color", color)
            .putMetadata(OverlayApplicationEffect.PACK_VISUAL_METADATA, true);
        if (durabilityPercent != null) {
            contextBuilder.putMetadata("durabilityPercent", durabilityPercent);
        }
        return effectPipeline.execute(contextBuilder.build()).getImage();
    }

    private BufferedImage withStackSize(BufferedImage image) {
        if (stackSize <= 1) {
            return image;
        }

        BufferedImage copy = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = copy.createGraphics();
        try {
            graphics.drawImage(image, 0, 0, null);
            int scale = MinecraftInventoryGenerator.getScaleFactor();
            int slotSize = 18 * scale;
            MinecraftInventoryGenerator.drawStackCount(graphics, stackSize,
                copy.getWidth() - slotSize, copy.getHeight() - slotSize, scale);
        } finally {
            graphics.dispose();
        }
        return copy;
    }

    /** A base item image and whether it came from the selected pack rather than vanilla. */
    private record BaseTexture(BufferedImage image, boolean fromPack) {
    }

    /**
     * Loads the base item visual: the selected pack first (flat sprites scale onto the 256
     * canvas exactly as before; elements models rasterize at the same 16-px-per-GUI-px target,
     * unclipped for {@code oversized_in_gui} items), then the vanilla spritesheet.
     *
     * <p>The item model path ({@link Builder#withItemModel}) addresses
     * {@code assets/<ns>/items/<path>.json} like the {@code minecraft:item_model} component: a
     * bare reference defaults to the {@code minecraft} namespace, and a pack miss falls back to
     * the vanilla spritesheet keyed by the reference's path.
     */
    private BaseTexture resolveBaseTexture() {
        boolean usingPack = PackId.isActive(packId);
        String packRef = itemModel != null ? namespacedItemModel() : itemId;
        if (usingPack) {
            var visual = packRepository.resolveItemVisual(packId, packRef, packItemState(), itemDamage,
                ELEMENTS_PX_PER_GUI_PX, fullGuiRotations);
            if (visual.isPresent()) {
                requireDyeColorForPackVisual();
                return new BaseTexture(switch (visual.get()) {
                    case PackItemVisual.Sprite sprite -> PackSprites.scaleToCanvas(sprite.sprite(), 256);
                    case PackItemVisual.ElementsRaster raster -> raster.image();
                }, true);
            }
        }
        String vanillaKey = itemModel != null ? vanillaKeyForItemModel() : itemId;
        BufferedImage vanilla = vanillaKey != null ? Spritesheet.getTexture(vanillaKey.toLowerCase()) : null;
        if (vanilla == null) {
            if (usingPack) {
                throw new GeneratorException("Item with ID `%s` not found in pack `%s` or vanilla",
                    displayId(), packId.toString());
            }
            throw new GeneratorException("Item with ID `%s` not found", displayId());
        }
        return new BaseTexture(vanilla, false);
    }

    /** The item state pack renders evaluate against: the custom model data and the dyed color. */
    private ItemState packItemState() {
        return new ItemState(customModelData, dyedColor);
    }

    /**
     * On a pack item the color is its dyed color, so a color that is not a dye color fails
     * instead of silently rendering the dye default. Vanilla items keep accepting overlay
     * color names.
     */
    private void requireDyeColorForPackVisual() {
        if (color != null && !color.isBlank() && dyedColor == null) {
            throw new GeneratorException(
                "Color `%s` is not a dye color for pack item `%s`; use #RRGGBB or a dye name like red or light_blue",
                color, displayId());
        }
    }

    /** The item model reference with the default {@code minecraft} namespace made explicit. */
    private String namespacedItemModel() {
        return itemModel.indexOf(':') < 0 ? "minecraft:" + itemModel : itemModel;
    }

    /**
     * The vanilla spritesheet key for an item model reference: the path of a
     * {@code minecraft}-namespace reference (vanilla item models are keyed by item id), null
     * for foreign namespaces (no vanilla fallback exists for pack-namespace item models).
     */
    @Nullable
    private String vanillaKeyForItemModel() {
        String namespaced = namespacedItemModel();
        int colon = namespaced.indexOf(':');
        return namespaced.startsWith("minecraft:") ? namespaced.substring(colon + 1) : null;
    }

    public static class Builder extends net.hypixel.nerdbot.marmalade.pattern.Builder<MinecraftItemGenerator> implements ClassBuilder<MinecraftItemGenerator> {
        private String itemId;
        private String itemModel;
        private CustomModelData customModelData;
        private ItemDamage itemDamage;
        private boolean fullGuiRotations;
        private String data;
        private String color;
        private int stackSize = 1;
        private boolean enchanted;
        private boolean hoverEffect;
        private Integer durabilityPercent;
        private OverlayLoader overlayLoader;
        private EffectPipeline effectPipeline;
        private PackId packId;
        private PackRepository packRepository;

        public MinecraftItemGenerator.Builder withItem(String itemId) {
            if (itemId == null || itemId.isBlank()) {
                throw new IllegalArgumentException("itemId must not be blank");
            }
            this.itemId = itemId.replace("minecraft:", "");
            return this;
        }

        /**
         * Addresses the item by its {@code minecraft:item_model} component value, resolving
         * {@code assets/<ns>/items/<path>.json} directly with the same rules as vanilla item
         * ids: a bare reference defaults to the {@code minecraft} namespace, and a pack miss
         * falls back to the vanilla spritesheet keyed by the reference's path. Mutually
         * exclusive with {@link #withItem(String)}.
         */
        public MinecraftItemGenerator.Builder withItemModel(String itemModel) {
            if (itemModel == null || itemModel.isBlank()) {
                throw new IllegalArgumentException("itemModel must not be blank");
            }
            this.itemModel = itemModel;
            return this;
        }

        /**
         * Supplies the {@code minecraft:custom_model_data} component value the item model
         * definition evaluates against ({@code range_dispatch} floats, {@code condition} flags,
         * {@code select} strings and tint colors). Defaults to {@link CustomModelData#EMPTY}.
         */
        public MinecraftItemGenerator.Builder withCustomModelData(CustomModelData customModelData) {
            this.customModelData = Objects.requireNonNull(customModelData, "customModelData");
            return this;
        }

        /**
         * Supplies the item's damage state ({@code minecraft:damage} / {@code max_damage}
         * component values), read by {@code range_dispatch} nodes with
         * {@code property: minecraft:damage} - normalized to the 0..1 damage fraction by
         * default, raw when the node declares {@code normalize: false}. Unset evaluates the
         * property at 0. Purely a model-selection input: the durability BAR stays controlled
         * by {@link #withDurability(int)}.
         *
         * @param damage    current damage, 0 (pristine) to {@code maxDamage}
         * @param maxDamage the item's maximum damage
         * @throws IllegalArgumentException when either value is negative or damage exceeds
         *                                  maxDamage
         */
        public MinecraftItemGenerator.Builder withItemDamage(int damage, int maxDamage) {
            this.itemDamage = new ItemDamage(damage, maxDamage);
            return this;
        }

        /**
         * Opts elements-model renders into the true orthographic projection of arbitrary
         * {@code display.gui} rotations - the vanilla GUI presentation of 3D models (no
         * perspective), so [30, 225, 0]-style block angles show three shaded faces instead of
         * failing loudly. Identity and (0, 180, 0)-mirror rotations (within the 5-degree
         * decorative-tilt tolerance) keep their exact flat renders with or without the flag.
         * Default false: rotations beyond those keep throwing PackResolveException.
         */
        public MinecraftItemGenerator.Builder withFullGuiRotations(boolean fullGuiRotations) {
            this.fullGuiRotations = fullGuiRotations;
            return this;
        }


        public MinecraftItemGenerator.Builder withData(String data) {
            this.data = data;
            return this;
        }

        /**
         * The item's color. On items rendered from a pack it is the {@code minecraft:dyed_color}
         * value read by {@code dye} tint sources: {@code #RRGGBB} or a vanilla dye name (see
         * {@link DyeColors#parse}), anything else failing at render time. On vanilla items it
         * selects the overlay color (leather armor, potions) as before.
         */
        public MinecraftItemGenerator.Builder withColor(String color) {
            this.color = color;
            return this;
        }

        /**
         * Sets the stack count shown at the bottom-right of the rendered item.
         *
         * @param stackSize stack size from 1 to 64; 1 hides the count
         */
        public MinecraftItemGenerator.Builder withStackSize(int stackSize) {
            if (stackSize < 1 || stackSize > 64) {
                throw new IllegalArgumentException("stackSize must be between 1 and 64");
            }
            this.stackSize = stackSize;
            return this;
        }

        public MinecraftItemGenerator.Builder isEnchanted(boolean enchanted) {
            this.enchanted = enchanted;
            return this;
        }

        public MinecraftItemGenerator.Builder withHoverEffect(boolean hoverEffect) {
            this.hoverEffect = hoverEffect;
            return this;
        }

        public MinecraftItemGenerator.Builder withDurability(int durabilityPercent) {
            if (durabilityPercent < 0 || durabilityPercent > 100) {
                throw new IllegalArgumentException("durabilityPercent must be between 0 and 100");
            }
            this.durabilityPercent = durabilityPercent;
            return this;
        }

        /**
         * Inject custom overlay loader
         *
         * @param loader Overlay loader
         * @return This builder
         */
        public MinecraftItemGenerator.Builder withOverlayLoader(OverlayLoader loader) {
            this.overlayLoader = loader;
            return this;
        }

        /**
         * Inject custom effect pipeline
         *
         * @param pipeline Effect pipeline
         * @return This builder
         */
        public MinecraftItemGenerator.Builder withEffectPipeline(EffectPipeline pipeline) {
            this.effectPipeline = pipeline;
            return this;
        }

        /**
         * Selects the resource pack to resolve this item from. Null or {@link PackId#VANILLA}
         * renders from the built-in vanilla spritesheet exactly as before. Rendering with a pack
         * that was never registered, or an item the pack cannot resolve, throws
         * PackResolveException from {@code generate()}.
         */
        public MinecraftItemGenerator.Builder withPack(@Nullable PackId packId) {
            this.packId = packId;
            return this;
        }

        /** Convenience overload accepting {@code "namespace:name"}. */
        public MinecraftItemGenerator.Builder withPack(String packId) {
            return withPack(PackId.parse(packId));
        }

        /**
         * Inject a custom pack repository (tests); defaults to {@link PackRepository#global()}.
         * Cache note: the repository instance is not part of the render cache key; do not share
         * {@code generator.cache.enabled=true} across repositories holding different content
         * under the same pack ID.
         */
        public MinecraftItemGenerator.Builder withPackRepository(PackRepository packRepository) {
            this.packRepository = packRepository;
            return this;
        }

        @Override
        protected void validate() {
            if (itemId != null && itemModel != null) {
                throw new IllegalArgumentException("withItem and withItemModel are mutually exclusive");
            }
            if (itemModel != null) {
                return;
            }
            if (itemId == null || itemId.isBlank()) {
                throw new IllegalArgumentException("itemId must not be blank");
            }
        }

        @Override
        protected MinecraftItemGenerator construct() {
            // Use default overlay loader if not provided
            if (overlayLoader == null) {
                overlayLoader = OverlayLoader.getInstance();
            }

            // Build default effect pipeline if not provided
            if (effectPipeline == null) {
                effectPipeline = buildDefaultEffectPipeline();
            }

            if (packRepository == null) {
                packRepository = PackRepository.global();
            }

            if (customModelData == null) {
                customModelData = CustomModelData.EMPTY;
            }

            OptionalInt dyed = DyeColors.parse(color);
            Integer dyedColor = dyed.isPresent() ? dyed.getAsInt() : null;

            return new MinecraftItemGenerator(
                itemId, itemModel, customModelData, itemDamage, fullGuiRotations, data, color, dyedColor, stackSize,
                enchanted, hoverEffect, durabilityPercent, overlayLoader, effectPipeline,
                packId, packRepository
            );
        }

        private EffectPipeline buildDefaultEffectPipeline() {
            BufferedImage glintTexture = loadGlintTexture();

            return new EffectPipeline.Builder()
                .addEffect(new OverlayApplicationEffect(overlayLoader))
                .addEffect(new GlintImageEffect(glintTexture))
                .addEffect(new HoverImageEffect())
                .addEffect(new DurabilityBarEffect())
                .build();
        }

        private BufferedImage loadGlintTexture() {
            try (InputStream stream = getClass().getResourceAsStream("/minecraft/assets/textures/glint.png")) {
                if (stream == null) {
                    throw new IOException("glint.png not found");
                }
                return ImageIO.read(stream);
            } catch (IOException e) {
                throw new GeneratorException("Failed to load glint texture", e);
            }
        }
    }
}
