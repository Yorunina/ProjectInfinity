package net.lerariemann.infinity.mixin.options;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.lerariemann.infinity.access.SeedWorldgenAccess;
import net.lerariemann.infinity.options.SeedWorldgen;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.structure.StructureSet;
import net.minecraft.world.StructureLocator;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.FlatChunkGenerator;
import net.minecraft.world.gen.chunk.placement.StructurePlacementCalculator;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.gen.structure.Structure;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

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

    @WrapOperation(method = "trySetStructureStart", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/gen/structure/Structure;getValidBiomes()Lnet/minecraft/registry/entry/RegistryEntryList;"))
    private RegistryEntryList<Biome> infinity$startBiomes(Structure structure, Operation<RegistryEntryList<Biome>> original) {
        var valid = original.call(structure);
        return infinity$seedWorldgen == null ? valid : infinity$seedWorldgen.structureBiomes(structure, valid);
    }

    @Mixin(StructureLocator.class)
    public abstract static class Locator {
        @Shadow @Final private ChunkGenerator chunkGenerator;

        @WrapOperation(method = "isGenerationPossible", at = @At(value = "INVOKE",
                target = "Lnet/minecraft/world/gen/structure/Structure;getValidBiomes()Lnet/minecraft/registry/entry/RegistryEntryList;"))
        private RegistryEntryList<Biome> infinity$locateBiomes(Structure structure, Operation<RegistryEntryList<Biome>> original) {
            var rules = SeedWorldgen.get(chunkGenerator);
            var valid = original.call(structure);
            return rules == null ? valid : rules.structureBiomes(structure, valid);
        }
    }

    @Mixin(StructurePlacementCalculator.class)
    public abstract static class Placements {
        @ModifyExpressionValue(method = "calculate", at = @At(value = "INVOKE",
                target = "Lnet/minecraft/world/biome/source/BiomeSource;getBiomes()Ljava/util/Set;"))
        private Set<RegistryEntry<Biome>> infinity$indexBiomes(Set<RegistryEntry<Biome>> original) {
            return (Object) this instanceof SeedWorldgen.SeedPlacementCalculator local ? local.placementBiomes(original) : original;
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