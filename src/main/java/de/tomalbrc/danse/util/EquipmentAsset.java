package de.tomalbrc.danse.util;

import com.google.gson.annotations.SerializedName;

public class EquipmentAsset {
    public Layers layers;
    @SerializedName("trim_overrides")
    public TrimOverride[] trimOverrides;

    public static class Layers {
        public TextureEntry[] humanoid;
        @SerializedName("humanoid_leggings")
        public TextureEntry[] humanoidLeggings;
    }

    public static class TextureEntry {
        public String texture;
        public Dyeable dyeable;

        public static class Dyeable {
            @SerializedName("color_when_undyed")
            public int colorWhenUndyed;
        }
    }

    /** A trim drawn on this armor with another palette, such as gold on gold taking {@code trim/gold_darker}. */
    public static class TrimOverride {
        public String palette;
        public When when;

        public static class When {
            public String material;
            public String pattern;
        }
    }
}
