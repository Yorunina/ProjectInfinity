package net.lerariemann.infinity.options;

import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.world.gen.feature.EmeraldOreFeatureConfig;
import net.minecraft.world.gen.feature.Feature;
import net.minecraft.world.gen.feature.FeatureConfig;
import net.minecraft.world.gen.feature.OreFeatureConfig;

import java.util.List;
import java.util.Set;

/** Classify actual feature invocations, not biome generation steps or placed-feature names. */
public final class SeedFeatureRules {
    private static final Set<Block> TERRAIN_PATCHES = Set.of(
            Blocks.DIRT, Blocks.GRAVEL, Blocks.CLAY, Blocks.GRANITE, Blocks.DIORITE,
            Blocks.ANDESITE, Blocks.TUFF, Blocks.MAGMA_BLOCK, Blocks.SOUL_SAND,
            Blocks.BLACKSTONE, Blocks.INFESTED_STONE, Blocks.INFESTED_DEEPSLATE);
    private static final Identifier CREATE_LAYERED_ORE = new Identifier("create", "layered_ore");
    private static final Identifier LITHOSTITCHED_ORE = new Identifier("lithostitched", "ore");
    private static final Identifier LITHOSTITCHED_DUNGEON = new Identifier("lithostitched", "dungeon");
    private static final Identifier INFINITY_DUNGEON = new Identifier("infinity", "random_dungeon");

    private SeedFeatureRules() {
    }

    @SuppressWarnings("deprecation") // Cross-loader access to the static feature-type registry is intentional.
    public static boolean blocked(Feature<?> feature, FeatureConfig config, boolean naturalOres, boolean dungeons) {
        if (naturalOres && dungeons) return false;
        // Both vanilla monster_room placed features use this singleton.
        if (feature == Feature.MONSTER_ROOM) return !dungeons;
        // Geodes and fossil overlays yield amethyst and coal/diamond respectively.
        if (feature == Feature.GEODE || feature == Feature.FOSSIL) return !naturalOres;
        if (config instanceof OreFeatureConfig ore) return !naturalOres && hasResourceTarget(ore.targets);
        if (config instanceof EmeraldOreFeatureConfig ore) return !naturalOres && hasResourceTarget(ore.targets);
        // Optional mods use distinct feature types and need no compile-time dependency.
        Identifier id = Registries.FEATURE.getId(feature);
        return (!naturalOres && (CREATE_LAYERED_ORE.equals(id) || LITHOSTITCHED_ORE.equals(id)))
                || (!dungeons && (LITHOSTITCHED_DUNGEON.equals(id) || INFINITY_DUNGEON.equals(id)));
    }

    private static boolean hasResourceTarget(List<OreFeatureConfig.Target> targets) {
        for (OreFeatureConfig.Target target : targets) {
            if (!TERRAIN_PATCHES.contains(target.state.getBlock())) return true;
        }
        return false;
    }
}
