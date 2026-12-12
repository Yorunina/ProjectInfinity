package net.lerariemann.infinity.mixin.options;

import net.lerariemann.infinity.options.SeedFeatureOre;
import net.lerariemann.infinity.options.SeedFeatureRules;
import net.lerariemann.infinity.options.SeedWorldgen;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.StructureAccessor;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.NoiseChunkGenerator;
import net.minecraft.world.gen.feature.Feature;
import net.minecraft.world.gen.feature.FeatureConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkGenerator.class)
public abstract class SeedFeatureMixin {
    @Inject(method = "generateFeatures", at = @At("TAIL"))
    private void infinity$placeSeedOre(StructureWorldAccess world, Chunk chunk, StructureAccessor structures, CallbackInfo ci) {
        if (!(world instanceof ChunkRegion) || !((Object) this instanceof NoiseChunkGenerator generator)) return;
        SeedWorldgen rules = SeedWorldgen.get(generator);
        if (rules == null || rules.ore() == null) return;
        SeedFeatureOre.place(chunk, generator.getSettings().value().defaultBlock(), rules.ore(),
                rules.attempts(), rules.size(), rules.seed());
    }

    @Mixin(Feature.class)
    public abstract static class FeatureFilter {
        @Inject(method = "generateIfValid", at = @At("HEAD"), cancellable = true)
        private void infinity$filterSeedFeature(FeatureConfig config, StructureWorldAccess world, ChunkGenerator generator,
                                               Random random, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
            if (!(world instanceof ChunkRegion)) return; // Do not change /place feature or normal gameplay.
            SeedWorldgen rules = SeedWorldgen.get(generator);
            if (rules != null && SeedFeatureRules.blocked((Feature<?>) (Object) this, config, rules.naturalOres(), rules.dungeons())) {
                cir.setReturnValue(false);
            }
        }
    }
}
