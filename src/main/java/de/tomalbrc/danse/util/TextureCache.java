package de.tomalbrc.danse.util;

import com.google.common.collect.ImmutableList;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import de.tomalbrc.danse.Danse;
import it.unimi.dsi.fastutil.booleans.BooleanArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.item.equipment.trim.ArmorTrim;

import javax.imageio.ImageIO;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class TextureCache {
    private static final Map<CacheKey, CustomModelData> ARMOR_CACHE = new ConcurrentHashMap<>();
    private static final Map<CacheKey, CustomModelData> TRIM_CACHE = new ConcurrentHashMap<>();
    private static final Map<Identifier, Optional<EquipmentAsset>> EQUIPMENT_CACHE = new ConcurrentHashMap<>();
    private static final Map<Identifier, List<Integer>> PALETTE_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Identifier> BASE_PALETTE_CACHE = new ConcurrentHashMap<>();
    private static final Identifier DEFAULT_BASE_PALETTE = Identifier.withDefaultNamespace("trim_base");

    public static CustomModelData armorCustomModelData(MinecraftSkinParser.BodyPart part, ItemStack itemStack, boolean inner) {
        if (!itemStack.has(DataComponents.EQUIPPABLE))
            return CustomModelData.EMPTY;

        Equippable eq = itemStack.get(DataComponents.EQUIPPABLE);
        if (eq == null || eq.assetId().isEmpty()) {
            return CustomModelData.EMPTY;
        }

        Identifier loc = eq.assetId().get().identifier();
        CacheKey key = new CacheKey(loc, part, inner);
        CustomModelData cachedData = ARMOR_CACHE.get(key);
        if (cachedData != null) {
            CustomModelData trimCmd = trim(part, itemStack, inner);

            if (cachedData != CustomModelData.EMPTY && trimCmd != CustomModelData.EMPTY) {
                return merged(new CustomModelData(cachedData.floats(), new BooleanArrayList(cachedData.flags()), cachedData.strings(), new IntArrayList(cachedData.colors())), trimCmd);
            }

            return cachedData;
        }

        EquipmentAsset asset = equipmentAsset(loc);
        if (asset == null)
            return CustomModelData.EMPTY;

        String folder;
        EquipmentAsset.TextureEntry[] entries;
        if (!inner && asset.layers.humanoid != null && asset.layers.humanoid.length > 0) {
            entries = asset.layers.humanoid;
            folder = "humanoid";
        } else {
            entries = asset.layers.humanoidLeggings;
            folder = "humanoid_leggings";
        }

        if (entries == null || entries.length == 0 || entries[0].texture == null) {
            return CustomModelData.EMPTY;
        }

        CustomModelData trimCmd = trim(part, itemStack, inner);

        CustomModelData result = null;
        DyedItemColor dyedColor = itemStack.get(DataComponents.DYED_COLOR);
        for (EquipmentAsset.TextureEntry entry : entries) {
            if (result == null) {
                result = loadArmorTextureData(part, entry, dyedColor, folder);
            } else {
                merged(result, loadArmorTextureData(part, entry, dyedColor, folder));
            }
        }

        if (!itemStack.has(DataComponents.DYE)) ARMOR_CACHE.put(key, result);

        if (result != CustomModelData.EMPTY && trimCmd != CustomModelData.EMPTY) {
            return merged(new CustomModelData(result.floats(), new BooleanArrayList(result.flags()), result.strings(), new IntArrayList(result.colors())), trimCmd);
        }

        return result;
    }

    private static EquipmentAsset equipmentAsset(Identifier loc) {
        return EQUIPMENT_CACHE.computeIfAbsent(loc, l -> Optional.ofNullable(loadEquipmentAsset(l))).orElse(null);
    }

    private static EquipmentAsset loadEquipmentAsset(Identifier loc) {
        String path = String.format("assets/%s/equipment/%s.json", loc.getNamespace(), loc.getPath());
        byte[] jsonBytes = Danse.RESOURCEPACK_BUILDER.getDataOrSource(path);

        if (jsonBytes == null) return null;

        try (InputStreamReader reader = new InputStreamReader(new ByteArrayInputStream(jsonBytes), StandardCharsets.UTF_8)) {
            return new Gson().fromJson(reader, EquipmentAsset.class);
        } catch (IOException e) {
            throw new RuntimeException("Failed to parse equipment JSON for " + loc, e);
        }
    }

    /** A palette by id, as 26.3 keeps them: {@code trim_base} and {@code trim/gold} under {@code textures/palettes/}. Empty when missing. */
    private static List<Integer> palette(Identifier id) {
        return PALETTE_CACHE.computeIfAbsent(id, TextureCache::loadPaletteData);
    }

    private static List<Integer> loadPaletteData(Identifier id) {
        String pngPath = String.format("assets/%s/textures/palettes/%s.png", id.getNamespace(), id.getPath());
        byte[] pngBytes = Danse.RESOURCEPACK_BUILDER.getDataOrSource(pngPath);
        if (pngBytes == null) {
            return List.of();
        }

        try {
            BufferedImage img = readImage(pngBytes);
            List<Integer> colors = new IntArrayList();
            for (int i = 0; i < img.getWidth(); i++) {
                colors.add(img.getRGB(i, 0) & 0xFFFFFF);
            }
            return colors;
        } catch (IOException e) {
            throw new UncheckedIOException("Error reading PNG: " + pngPath, e);
        }
    }

    /**
     * A PNG as its stored colors. Java treats grey PNGs as linear and brightens them through
     * {@link BufferedImage#getRGB}, but most vanilla trim patterns are grey with alpha and are
     * keyed on their stored values, so a grey image is copied sample by sample instead.
     */
    static BufferedImage readImage(byte[] pngBytes) throws IOException {
        BufferedImage img;
        try (InputStream in = new ByteArrayInputStream(pngBytes)) {
            img = ImageIO.read(in);
        }
        if (img == null) throw new IOException("Not an image");
        if (img.getColorModel().getColorSpace().getType() != ColorSpace.TYPE_GRAY) return img;

        Raster raster = img.getRaster();
        int bands = raster.getNumBands();
        int greyMax = (1 << raster.getSampleModel().getSampleSize(0)) - 1;
        int alphaMax = bands > 1 ? (1 << raster.getSampleModel().getSampleSize(1)) - 1 : 1;
        BufferedImage out = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int v = raster.getSample(x, y, 0) * 255 / greyMax;
                int a = bands > 1 ? raster.getSample(x, y, 1) * 255 / alphaMax : 255;
                out.setRGB(x, y, (a << 24) | (v << 16) | (v << 8) | v);
            }
        }
        return out;
    }

    private static CustomModelData loadArmorTextureData(MinecraftSkinParser.BodyPart part, EquipmentAsset.TextureEntry textureEntry, DyedItemColor itemColor, String folder) {
        var id = Identifier.parse(textureEntry.texture);
        String pngPath = String.format("assets/%s/textures/entity/equipment/%s/%s.png", id.getNamespace(), folder, id.getPath());
        byte[] pngBytes = Danse.RESOURCEPACK_BUILDER.getDataOrSource(pngPath);
        if (pngBytes == null) {
            return CustomModelData.EMPTY;
        }

        try {
            BufferedImage img = readImage(pngBytes);
            List<Integer> colors = new ArrayList<>();
            List<Boolean> alphas = new ArrayList<>();

            for (Direction dir : MinecraftSkinParser.DIRECTIONS) {
                MinecraftSkinParser.extractTextureRGB(img, MinecraftSkinParser.NOTCH_TEXTURE_MAP, part, MinecraftSkinParser.Layer.INNER, dir, data -> {
                    if (textureEntry.dyeable != null) {
                        int tint = textureEntry.dyeable.colorWhenUndyed;
                        if (itemColor != null) {
                            tint = itemColor.rgb();
                        }

                        colors.add(multiplyRGB(data.color(), tint));
                        alphas.add(data.alpha());
                    } else {
                        colors.add(data.color());
                        alphas.add(data.alpha());
                    }
                });
            }

            return new CustomModelData(ImmutableList.of(), alphas, ImmutableList.of(), colors);
        } catch (IOException e) {
            throw new UncheckedIOException("Error reading PNG: " + pngPath, e);
        }
    }

    private static CustomModelData loadTrimTextureData(MinecraftSkinParser.BodyPart part, Identifier id, String folder) {
        String pngPath = String.format("assets/%s/textures/trims/entity/%s/%s.png", id.getNamespace(), folder, id.getPath());
        byte[] pngBytes = Danse.RESOURCEPACK_BUILDER.getDataOrSource(pngPath);
        if (pngBytes == null) {
            return CustomModelData.EMPTY;
        }

        try {
            BufferedImage img = readImage(pngBytes);
            List<Integer> colors = new IntArrayList();
            List<Boolean> alphas = new BooleanArrayList();

            for (Direction dir : MinecraftSkinParser.DIRECTIONS) {
                MinecraftSkinParser.extractTextureRGB(img, MinecraftSkinParser.NOTCH_TEXTURE_MAP, part, MinecraftSkinParser.Layer.INNER, dir, data -> {
                    colors.add(data.color());
                    alphas.add(data.alpha());
                });
            }

            return new CustomModelData(ImmutableList.of(), alphas, ImmutableList.of(), colors);
        } catch (IOException e) {
            throw new UncheckedIOException("Error reading PNG: " + pngPath, e);
        }
    }

    public static CustomModelData trim(MinecraftSkinParser.BodyPart part, ItemStack itemStack, boolean inner) {
        if (!itemStack.has(DataComponents.TRIM))
            return CustomModelData.EMPTY;

        ArmorTrim trim = itemStack.get(DataComponents.TRIM);
        assert trim != null;

        var patternId = trim.pattern().value().assetId();
        String folder = inner ? "humanoid_leggings" : "humanoid";

        CacheKey key = new CacheKey(patternId, part, inner);
        CustomModelData data = TRIM_CACHE.computeIfAbsent(key, k -> loadTrimTextureData(part, patternId, folder));
        if (data == CustomModelData.EMPTY)
            return data;

        List<Integer> base = palette(basePalette(patternId, folder));
        List<Integer> colored = palette(materialPalette(itemStack, trim));
        return tinted(new CustomModelData(data.floats(), new BooleanArrayList(data.flags()), data.strings(), new IntArrayList(data.colors())), base, colored);
    }

    /** The palette a pattern is keyed on, named by its {@code .png.mcmeta}; vanilla's all say {@code trim_base}. */
    private static Identifier basePalette(Identifier patternId, String folder) {
        String mcmetaPath = String.format("assets/%s/textures/trims/entity/%s/%s.png.mcmeta", patternId.getNamespace(), folder, patternId.getPath());
        return BASE_PALETTE_CACHE.computeIfAbsent(mcmetaPath, p -> {
            byte[] bytes = Danse.RESOURCEPACK_BUILDER.getDataOrSource(p);
            if (bytes == null) return DEFAULT_BASE_PALETTE;
            try {
                JsonObject palette = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("palette");
                if (palette != null && palette.has("base_palette"))
                    return Identifier.parse(palette.get("base_palette").getAsString());
            } catch (RuntimeException e) {
                Danse.LOGGER.warn("Unreadable trim metadata {}", p, e);
            }
            return DEFAULT_BASE_PALETTE;
        });
    }

    /** The material's palette, or the armor's override for it (gold on gold armor takes {@code trim/gold_darker}). */
    private static Identifier materialPalette(ItemStack itemStack, ArmorTrim trim) {
        Equippable eq = itemStack.get(DataComponents.EQUIPPABLE);
        EquipmentAsset asset = eq == null || eq.assetId().isEmpty() ? null : equipmentAsset(eq.assetId().get().identifier());
        if (asset != null && asset.trimOverrides != null) {
            for (EquipmentAsset.TrimOverride override : asset.trimOverrides) {
                if (override.palette == null || override.when == null) continue;
                if (override.when.material != null && !is(trim.material(), override.when.material)) continue;
                if (override.when.pattern != null && !is(trim.pattern(), override.when.pattern)) continue;
                return Identifier.parse(override.palette);
            }
        }
        return trim.material().value().paletteId();
    }

    private static boolean is(Holder<?> holder, String id) {
        return holder.unwrapKey().map(k -> k.identifier().equals(Identifier.parse(id))).orElse(false);
    }

    private static CustomModelData tinted(CustomModelData data, List<Integer> base, List<Integer> colored) {
        if (base.isEmpty() || colored.isEmpty())
            return data;

        for (int i = 0; i < data.colors().size(); i++) {
            if (data.getBoolean(i) == Boolean.TRUE) {
                var color = data.getColor(i);
                if (color == null) continue;
                var paletteIndex = base.indexOf(color & 0xFFFFFF);
                if (paletteIndex != -1 && paletteIndex < colored.size())
                    data.colors().set(i, 0xFF000000 | colored.get(paletteIndex));
            }
        }

        return data;
    }

    private static CustomModelData merged(CustomModelData texture, CustomModelData overlay) {
        if (overlay != CustomModelData.EMPTY) {
            for (int i = 0; i < texture.colors().size(); i++) {
                var armorColor = texture.getColor(i);
                var trimColor = overlay.getColor(i);

                var armorVisible = texture.getBoolean(i);
                var trimVisible = overlay.getBoolean(i);

                if (trimColor != null && trimVisible == Boolean.TRUE)
                    texture.colors().set(i, trimColor);
                else {
                    texture.colors().set(i, armorColor);
                }

                var visible = armorVisible == Boolean.TRUE || trimVisible == Boolean.TRUE;
                if (visible)
                    texture.flags().set(i, true);
            }
        }

        return texture;
    }

    public static int multiplyRGB(int color1, int color2) {
        int r1 = (color1 >> 16) & 0xFF;
        int g1 = (color1 >> 8) & 0xFF;
        int b1 = color1 & 0xFF;

        int r2 = (color2 >> 16) & 0xFF;
        int g2 = (color2 >> 8) & 0xFF;
        int b2 = color2 & 0xFF;

        int r = (r1 * r2) / 255;
        int g = (g1 * g2) / 255;
        int b = (b1 * b2) / 255;

        return (r << 16) | (g << 8) | b;
    }
}
