package net.lerariemann.infinity.options;

import com.google.gson.JsonParser;
import com.mojang.serialization.Lifecycle;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.registry.BuiltinRegistries;
import net.minecraft.registry.DynamicRegistryManager;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.SimpleRegistry;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.entry.RegistryEntryList;
import net.minecraft.structure.StructureSet;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3i;
import net.minecraft.world.biome.BiomeKeys;
import net.minecraft.world.biome.source.FixedBiomeSource;
import net.minecraft.world.gen.GenerationStep;
import net.minecraft.world.gen.StructureTerrainAdaptation;
import net.minecraft.world.gen.chunk.ChunkGeneratorSettings;
import net.minecraft.world.gen.chunk.NoiseChunkGenerator;
import net.minecraft.world.gen.chunk.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.gen.chunk.placement.StructurePlacement;
import net.minecraft.world.gen.chunk.placement.SpreadType;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.gen.structure.Structure;
import net.minecraft.world.gen.structure.SwampHutStructure;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class SeedWorldgenTest {
    private static final String MINIMAL = """
            {"natural_ores":true,"dungeons":false,"structures":[]}
            """;

    public static void main(String[] args) throws Exception {
        roundTripsExactLongAndDefaults();
        rejectsInvalidInput();
        filtersMixedSetsAndRescalesPlacement();
        persistsOnlyExplicitlyEnabledWorlds();
        System.out.println("SeedWorldgen tests passed");
    }

    private static void roundTripsExactLongAndDefaults() {
        long seed = Long.MIN_VALUE + 17;
        var rules = SeedWorldgenSpec.create(JsonParser.parseString(MINIMAL), seed);
        var saved = rules.toJson();
        expect(saved.getAsJsonPrimitive("seed").isString(), "seed must stay a decimal string on disk");
        var loaded = SeedWorldgenSpec.read(JsonParser.parseString(saved.toString()));
        expect(rules.equals(loaded), "saved rules must load unchanged");
        expect(loaded.seed() == seed, "saved seed lost long precision");
        expect(loaded.density() == 1, "missing density must default to 1");
    }

    private static void rejectsInvalidInput() {
        for (String bad : new String[]{"null", "[]", "{}",
                MINIMAL.replace("true", "\"true\""), MINIMAL.replace("false", "0"),
                MINIMAL.replace("[]", "[\"bad namespace:thing\"]"), MINIMAL.replace("[]", "[42]"),
                MINIMAL.replace("[]", "[\"minecraft:\"]"),
                MINIMAL.replace("[]", "[],\"density\":2.5"), MINIMAL.replace("[]", "[],\"density\":4"),
                MINIMAL.replace("[]", "[],\"attempts\":0"), MINIMAL.replace("[]", "[],\"size\":33"),
                MINIMAL.replace("[]", "[],\"ore\":false"), MINIMAL.replace("[]", "[],\"seed\":\"7\"")}) {
            expectInvalid(() -> SeedWorldgenSpec.create(JsonParser.parseString(bad), 5L), "seed_worldgen");
        }
    }

    private static void filtersMixedSetsAndRescalesPlacement() {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        var lookup = BuiltinRegistries.createWrapperLookup();
        var plains = lookup.getWrapperOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS);
        var forest = lookup.getWrapperOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.FOREST);
        var structures = new SimpleRegistry<>(RegistryKeys.STRUCTURE, Lifecycle.stable());
        var sets = new SimpleRegistry<>(RegistryKeys.STRUCTURE_SET, Lifecycle.stable());
        var cfg = new Structure.Config(RegistryEntryList.of(plains), Map.of(), GenerationStep.Feature.SURFACE_STRUCTURES,
                StructureTerrainAdaptation.NONE);
        var keep = Registry.registerReference(structures, new Identifier("test:keep"), new SwampHutStructure(cfg));
        var drop = Registry.registerReference(structures, new Identifier("test:drop"), new SwampHutStructure(cfg));
        Registry.registerReference(structures, new Identifier("test:no_set"), new SwampHutStructure(cfg));
        structures.freeze();
        var dropOnly = Registry.registerReference(sets, new Identifier("test:drop_only"), new StructureSet(drop,
                new RandomSpreadStructurePlacement(20, 3, SpreadType.LINEAR, 123)));
        var placement = new RandomSpreadStructurePlacement(new Vec3i(4, 7, 2),
                StructurePlacement.FrequencyReductionMethod.LEGACY_TYPE_1, 0.25f, 456,
                Optional.of(new StructurePlacement.ExclusionZone(dropOnly, 5)), 30, 12, SpreadType.TRIANGULAR);
        var chosenEntry = StructureSet.createEntry(keep, 7);
        var mixed = Registry.registerReference(sets, new Identifier("test:mixed"),
                new StructureSet(List.of(chosenEntry, StructureSet.createEntry(drop, 11)), placement));
        sets.freeze();
        var registries = new DynamicRegistryManager.ImmutableImpl(List.of(structures, sets));
        String selected = MINIMAL.replace("[]", "[\"test:keep\"],\"density\":3,\"ore\":\"minecraft:diamond_ore\"");
        var rules = SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(selected), 5L), registries);
        var wrapper = sets.getReadOnlyWrapper();
        var filtered = rules.selectStructureSets(wrapper);
        expect(filtered.size() == 1 && !filtered.containsKey(dropOnly), "sets without selected IDs must be omitted");
        var chosen = filtered.get(mixed).value();
        expect(chosen.structures().equals(List.of(chosenEntry)), "retain only the selected entry with its original weight");
        expect(mixed.value().structures().size() == 2 && mixed.value().placement() == placement, "do not alter the registry");
        var scaled = (RandomSpreadStructurePlacement) chosen.placement();
        expect(scaled.getSpacing() == 10 && scaled.getSeparation() == 4, "density 3 scales spacing and separation");
        expect(scaled.getSpreadType() == placement.getSpreadType(), "spread type must not change");
        expect(scaled.getLocatePos(new ChunkPos(0, 0)).equals(placement.getLocatePos(new ChunkPos(0, 0))),
                "locate offset must not change");
        expect(scaled.getFrequency() == placement.getFrequency() && scaled.getSalt() == placement.getSalt()
                && scaled.getFrequencyReductionMethod() == placement.getFrequencyReductionMethod()
                && scaled.getExclusionZone().equals(placement.getExclusionZone()), "vanilla placement metadata changed");
        for (String invalid : List.of("test:unknown", "test:no_set", "minecraft:air", "minecraft:water", "minecraft:spawner",
                "minecraft:not_registered")) {
            String json = invalid.startsWith("test:") ? selected.replace("test:keep", invalid)
                    : selected.replace("minecraft:diamond_ore", invalid);
            expectInvalid(() -> SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(json), 5L), registries), invalid);
        }
        var noise = NoiseConfig.create(ChunkGeneratorSettings.createMissingSettings(),
                lookup.getWrapperOrThrow(RegistryKeys.NOISE_PARAMETERS), 5L);
        var calculator = rules.createCalculator(wrapper, noise, new FixedBiomeSource(plains));
        expect(calculator.getStructureSeed() == 5L, "placement calculator must use the dimension seed");
        expect(calculator.getPlacements(keep).equals(List.of(calculator.getStructureSets().get(0).value().placement())),
                "locate must use the same placement as generation");
        expect(calculator.getPlacements(drop).isEmpty(), "locate must not see filtered entries");
        var incompatible = rules.createCalculator(wrapper, noise, new FixedBiomeSource(forest));
        expect(incompatible.getStructureSets().isEmpty(), "vanilla biome compatibility must still gate candidate sets");
        var all = SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(selected.replace("\"test:keep\"",
                "\"test:keep\",\"test:drop\"")), 5L), registries);
        var allCalculator = all.createCalculator(wrapper, noise, new FixedBiomeSource(plains));
        var scaledExclusion = (RandomSpreadStructurePlacement) all.selectStructureSets(wrapper).get(dropOnly).value().placement();
        var originalExclusion = (RandomSpreadStructurePlacement) dropOnly.value().placement();
        boolean differs = false;
        for (int x = -30; x <= 30; x++) {
            for (int z = -30; z <= 30; z++) {
                boolean original = originalExclusion.shouldGenerate(calculator, x, z);
                boolean local = scaledExclusion.shouldGenerate(allCalculator, x, z);
                differs |= original != local;
                expect(calculator.canGenerate(dropOnly, x, z, 0) == original, "unselected exclusion must keep vanilla placement");
                expect(allCalculator.canGenerate(dropOnly, x, z, 0) == local, "selected exclusion must use local placement");
            }
        }
        expect(differs, "test must include coordinates where local and original placements disagree");
    }

    private static void persistsOnlyExplicitlyEnabledWorlds() throws Exception {
        var lookup = BuiltinRegistries.createWrapperLookup();
        var source = new FixedBiomeSource(lookup.getWrapperOrThrow(RegistryKeys.BIOME).getOrThrow(BiomeKeys.PLAINS));
        var settings = ChunkGeneratorSettings.createMissingSettings();
        var generator = new NoiseChunkGenerator(source, RegistryEntry.of(settings));
        var registry = new SimpleRegistry<>(RegistryKeys.CHUNK_GENERATOR_SETTINGS, Lifecycle.stable());
        var settingsRef = Registry.registerReference(registry, new Identifier("test:noise"), settings);
        registry.freeze();
        var referenceGenerator = new NoiseChunkGenerator(source, settingsRef);
        String input = MINIMAL.replace("true", "false").replace("[]", "[],\"ore\":\"minecraft:diamond_ore\",\"attempts\":4,\"size\":15");
        expectInvalid(() -> SeedWorldgen.prepare(JsonParser.parseString(input), referenceGenerator, DynamicRegistryManager.EMPTY), "inline");
        Path dir = Files.createTempDirectory(Path.of("."), "saved-");
        Path file = dir.resolve(SeedWorldgen.FILE_NAME);
        try {
            expect(SeedWorldgen.load(file, generator, DynamicRegistryManager.EMPTY) == null, "absent store must keep old behavior");
            var saved = SeedWorldgen.prepare(JsonParser.parseString(input), generator, DynamicRegistryManager.EMPTY);
            Files.writeString(file, saved.toString());
            var first = SeedWorldgen.load(file, generator, DynamicRegistryManager.EMPTY);
            var restarted = SeedWorldgen.load(file, new NoiseChunkGenerator(source, RegistryEntry.of(settings)), DynamicRegistryManager.EMPTY);
            expect(first.seed() == restarted.seed() && first.seed() == Long.parseLong(saved.get("seed").getAsString()),
                    "the separate seed must survive a new generator after a restart");
            expect(!restarted.naturalOres() && !restarted.dungeons() && restarted.ore() != null
                    && restarted.attempts() == 4 && restarted.size() == 15, "feature rules must survive reload");
            Files.writeString(file, "{}");
            try {
                SeedWorldgen.load(file, generator, DynamicRegistryManager.EMPTY);
                throw new AssertionError("invalid persisted rules must not fall back to the overworld seed");
            } catch (IllegalStateException expected) {
                expect(expected.getMessage().contains(file.toString()), "cannot diagnose the corrupt file");
            }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
    }

    private static void expectInvalid(Runnable action, String messagePart) {
        try {
            action.run();
            throw new AssertionError("accepted invalid rules: " + messagePart);
        } catch (IllegalArgumentException e) {
            expect(e.getMessage().contains(messagePart), "missing error context: " + e.getMessage());
        }
    }

    private static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}