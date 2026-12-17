package net.lerariemann.infinity.mixin.options;

import net.lerariemann.infinity.access.SeedWorldgenAccess;
import net.lerariemann.infinity.options.SeedWorldgen;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.structure.StructureSet;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.FlatChunkGenerator;
import net.minecraft.world.gen.chunk.placement.StructurePlacementCalculator;
import net.minecraft.world.gen.noise.NoiseConfig;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkGenerator.class)
public abstract class SeedChunkGeneratorMixin implements SeedWorldgenAccess {
    @Unique private @Nullable SeedWorldgen infinity$seedWorldgen;

    @Shadow public abstract BiomeSource getBiomeSource();

    @Override
    public @Nullable SeedWorldgen infinity$getSeedWorldgen() {
        return infinity$seedWorldgen;
    }

    @Override
    public void infinity$bindSeedWorldgen(SeedWorldgen worldgen) {
        if (infinity$seedWorldgen != null) throw new IllegalStateException("Seed worldgen generator already belongs to a dimension");
        infinity$seedWorldgen = worldgen;
    }

    @Inject(method = "createStructurePlacementCalculator", at = @At("HEAD"), cancellable = true)
    private void infinity$selectStructures(RegistryWrapper<StructureSet> sets, NoiseConfig noise, long seed,
                                           CallbackInfoReturnable<StructurePlacementCalculator> cir) {
        if (infinity$seedWorldgen != null) {
            cir.setReturnValue(infinity$seedWorldgen.createCalculator(sets, noise, getBiomeSource()));
        }
    }

    // Flat overrides the factory without calling super and normally uses only structure_overrides.
    @Mixin(FlatChunkGenerator.class)
    public abstract static class Flat {
        @Inject(method = "createStructurePlacementCalculator", at = @At("HEAD"), cancellable = true)
        private void infinity$selectFlatStructures(RegistryWrapper<StructureSet> sets, NoiseConfig noise, long seed,
                                                  CallbackInfoReturnable<StructurePlacementCalculator> cir) {
            var generator = (FlatChunkGenerator) (Object) this;
            var rules = SeedWorldgen.get(generator);
            if (rules != null) cir.setReturnValue(rules.createCalculator(sets, noise, generator.getBiomeSource()));
        }
    }
}