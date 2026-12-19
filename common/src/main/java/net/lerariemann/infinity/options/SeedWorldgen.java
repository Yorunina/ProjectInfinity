package net.lerariemann.infinity.options;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.lerariemann.infinity.access.SeedWorldgenAccess;
import net.minecraft.block.BlockState;
import net.minecraft.block.FallingBlock;
import net.minecraft.block.TntBlock;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryOps;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.structure.StructureSet;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;
import net.minecraft.world.dimension.DimensionOptions;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.FlatChunkGenerator;
import net.minecraft.world.gen.chunk.NoiseChunkGenerator;
import net.minecraft.world.gen.chunk.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.gen.chunk.placement.StructurePlacement;
import net.minecraft.world.gen.chunk.placement.StructurePlacementCalculator;
import net.minecraft.world.gen.chunk.placement.StructurePlacementType;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.gen.structure.Structure;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/** Immutable generation rules owned by one opted-in dimension's chunk generator. */
public final class SeedWorldgen {
    public static final String FILE_NAME = "seed_worldgen.json";
    private final SeedWorldgenSpec spec;
    private final @Nullable BlockState ore;
    private final Set<Structure> unrestricted;
    private final RegistryEntryList<Biome> localBiomes;

    private SeedWorldgen(SeedWorldgenSpec spec, @Nullable BlockState ore, Set<Structure> unrestricted,
                         Set<RegistryEntry<Biome>> biomes) {
        this.unrestricted = Set.copyOf(unrestricted);
        this.localBiomes = RegistryEntryList.of(unrestricted.isEmpty() ? List.of() : List.copyOf(biomes));
        this.spec = spec;
        this.ore = ore;
    }

    public static @Nullable SeedWorldgen get(ChunkGenerator generator) {
        return ((SeedWorldgenAccess) generator).infinity$getSeedWorldgen();
    }

    public long seed() { return spec.seed(); }
    public boolean naturalOres() { return spec.naturalOres(); }
    public boolean dungeons() { return spec.dungeons(); }
    public @Nullable BlockState ore() { return ore; }
    public int attempts() { return spec.attempts(); }
    public int size() { return spec.size(); }

    /** Validates the KubeJS payload before any file is written; only Java chooses the seed. */
    public static JsonObject prepare(JsonElement input, ChunkGenerator generator, DynamicRegistryManager registries) {
        var spec = SeedWorldgenSpec.create(input, ThreadLocalRandom.current().nextLong());
        validateGenerator(generator, spec, input.getAsJsonObject());
        var saved = resolve(spec, registries, generator.getBiomeSource()).spec.toJson();
        if (generator.getClass() == FlatChunkGenerator.class) {
            saved.remove("attempts");
            saved.remove("size");
        }
        return saved;
    }

    /** The separate file is the opt-in marker; old options.json/SNBT never activates this feature. */
    static @Nullable SeedWorldgen load(Path file, ChunkGenerator generator, DynamicRegistryManager registries) {
        try (var reader = Files.newBufferedReader(file)) {
            var data = JsonParser.parseReader(reader);
            var spec = SeedWorldgenSpec.read(data);
            validateGenerator(generator, spec, data.getAsJsonObject());
            return resolve(spec, registries, generator.getBiomeSource());
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException | JsonParseException | IllegalArgumentException e) {
            throw new IllegalStateException("Cannot load seed worldgen rules: " + file, e);
        }
    }

    public static DimensionOptions bind(Path file, String name, DimensionOptions options, DynamicRegistryManager registries) {
        // Lithostitched can replace inline settings with a registry reference, ignoring surface rules.
        if (options.chunkGenerator() instanceof NoiseChunkGenerator noise && noise.getSettings().getKey().isPresent() && Files.isRegularFile(file)) {
            Path dimension = file.resolveSibling("dimension").resolve(name + ".json");
            try (var reader = Files.newBufferedReader(dimension)) {
                var ops = RegistryOps.of(JsonOps.INSTANCE, registries);
                options = DimensionOptions.CODEC.parse(ops, JsonParser.parseReader(reader)).result()
                        .orElseThrow(() -> new IllegalStateException("Invalid saved dimension: " + dimension));
            } catch (IOException e) {
                throw new IllegalStateException("Cannot restore seed terrain: " + dimension, e);
            }
        }
        var generator = options.chunkGenerator();
        var rules = load(file, generator, registries);
        if (rules != null) ((SeedWorldgenAccess) generator).infinity$bindSeedWorldgen(rules);
        return options;
    }

    private static void validateGenerator(ChunkGenerator generator, SeedWorldgenSpec spec, JsonObject data) {
        if (generator.getClass() == FlatChunkGenerator.class) {
            if (spec.structures().isEmpty()) {
                throw new IllegalArgumentException("seed_worldgen.structures must not be empty for minecraft:flat");
            }
            if (spec.naturalOres() || spec.dungeons()) {
                throw new IllegalArgumentException("seed_worldgen requires natural_ores=false and dungeons=false for minecraft:flat");
            }
            // Reject even explicit default tuning values; flat worlds only opt in to structures.
            if (data.has("ore") || data.has("attempts") || data.has("size")) {
                throw new IllegalArgumentException("seed_worldgen ore, attempts and size require minecraft:noise");
            }
            return;
        }
        if (generator.getClass() != NoiseChunkGenerator.class) {
            throw new IllegalArgumentException("seed_worldgen requires a minecraft:noise or minecraft:flat generator");
        }
        var settings = ((NoiseChunkGenerator) generator).getSettings();
        if (settings.getKey().isPresent()) {
            throw new IllegalArgumentException("seed_worldgen requires inline generator.settings");
        }
        if (!spec.naturalOres() && settings.value().oreVeins()) {
            throw new IllegalArgumentException("seed_worldgen.natural_ores=false requires generator.settings.ore_veins_enabled=false");
        }
    }

    static SeedWorldgen resolve(SeedWorldgenSpec spec, DynamicRegistryManager registries, BiomeSource source) {
        Set<Structure> unrestricted = new HashSet<>();
        Set<RegistryEntry<Biome>> biomes = spec.biomeFallback() ? source.getBiomes() : Set.of();
        if (!spec.structures().isEmpty()) {
            var structures = registries.get(RegistryKeys.STRUCTURE);
            for (Identifier id : spec.structures()) {
                var structure = structures.get(id);
                if (structure == null) {
                    throw new IllegalArgumentException("seed_worldgen.structures: unknown structure " + id);
                }
                var valid = structure.getValidBiomes();
                if (!biomes.isEmpty() && valid.size() > 0 && valid.stream().noneMatch(biomes::contains)) {
                    unrestricted.add(structure);
                }
            }
        }
        return new SeedWorldgen(spec, spec.ore() == null ? null : resolveOre(spec.ore()), unrestricted, biomes);
    }

    public RegistryEntryList<Biome> structureBiomes(Structure structure, RegistryEntryList<Biome> original) {
        return unrestricted.contains(structure) ? localBiomes : original;
    }

    private static BlockState resolveOre(Identifier id) {
        var block = Registries.BLOCK.getOrEmpty(id)
                .orElseThrow(() -> new IllegalArgumentException("seed_worldgen.ore: unknown block " + id));
        BlockState state = block.getDefaultState();
        if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()
                || block instanceof FallingBlock || block instanceof TntBlock
                || !state.isFullCube(EmptyBlockView.INSTANCE, BlockPos.ORIGIN)
                || state.getHardness(EmptyBlockView.INSTANCE, BlockPos.ORIGIN) < 0) {
            throw new IllegalArgumentException("seed_worldgen.ore: not a safe ore block: " + id);
        }
        return state;
    }

    /** Map registry entries to private copies, keeping registry iteration order and entry weights. */
    Map<RegistryEntry<StructureSet>, RegistryEntry<StructureSet>> selectStructureSets(RegistryWrapper<StructureSet> sets) {
        Map<RegistryEntry<StructureSet>, RegistryEntry<StructureSet>> selected = new LinkedHashMap<>();
        if (spec.structures().isEmpty()) return selected;
        sets.streamEntries().forEachOrdered(entry -> {
            StructureSet set = entry.value();
            var structures = set.structures().stream().filter(choice -> choice.structure().getKey()
                    .map(key -> spec.structures().contains(key.getValue())).orElse(false)).toList();
            if (!structures.isEmpty()) {
                var placement = adjustPlacement(set.placement(), spec.density());
                selected.put(entry, (structures.size() == set.structures().size() && placement == set.placement())
                        ? entry : RegistryEntry.of(new StructureSet(structures, placement)));
            }
        });
        return selected;
    }

    private static StructurePlacement adjustPlacement(StructurePlacement placement, int density) {
        if (density == 1 || !(placement instanceof RandomSpreadStructurePlacement random)
                || placement.getType() != StructurePlacementType.RANDOM_SPREAD) return placement;
        // Virtual getters include pack configuration (e.g. Create Structures Arise's dynamic random spread).
        int spacing = Math.max(1, random.getSpacing() / density);
        int separation = Math.min(spacing - 1, random.getSeparation() / density);
        return new RandomSpreadStructurePlacement(random.getLocateOffset(), random.getFrequencyReductionMethod(),
                random.getFrequency(), random.getSalt(), random.getExclusionZone(), spacing, separation, random.getSpreadType());
    }

    public StructurePlacementCalculator createCalculator(RegistryWrapper<StructureSet> sets, NoiseConfig noise, BiomeSource biomes) {
        return new SeedPlacementCalculator(noise, biomes, this, selectStructureSets(sets));
    }

    public static final class SeedPlacementCalculator extends StructurePlacementCalculator {
        private final SeedWorldgen rules;
        private final Map<RegistryEntry<StructureSet>, RegistryEntry<StructureSet>> selected;

        private SeedPlacementCalculator(NoiseConfig noise, BiomeSource biomes, SeedWorldgen rules,
                                        Map<RegistryEntry<StructureSet>, RegistryEntry<StructureSet>> selected) {
            // The vanilla Stream factory uses zero for rings (flat worlds); noise worlds use their seed for both.
            super(noise, biomes, rules.seed(), rules.seed(), selected.values().stream()
                    .filter(entry -> hasValidBiome(entry.value(), biomes) || entry.value().structures().stream()
                            .anyMatch(choice -> rules.unrestricted.contains(choice.structure().value()))).toList());
            this.rules = rules;
            this.selected = Map.copyOf(selected);
        }

        public Set<RegistryEntry<Biome>> placementBiomes(Set<RegistryEntry<Biome>> original) {
            if (rules.unrestricted.isEmpty()) return original;
            // Vanilla indexes placements a second time, including concentric rings, by biome intersection.
            var indexed = new HashSet<>(original);
            for (var structure : rules.unrestricted) indexed.add(structure.getValidBiomes().get(0));
            return indexed;
        }

        @Override
        public boolean canGenerate(RegistryEntry<StructureSet> entry, int chunkX, int chunkZ, int radius) {
            // Exclusion zones refer to a registry entry. Use its local density-adjusted copy when selected;
            // otherwise keep the original exclusion check, without making the excluded set generate.
            return super.canGenerate(selected.getOrDefault(entry, entry), chunkX, chunkZ, radius);
        }
    }
}
