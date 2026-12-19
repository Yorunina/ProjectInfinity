package net.lerariemann.infinity.options;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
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
import net.minecraft.world.biome.source.CheckerboardBiomeSource;
import net.minecraft.world.biome.source.FixedBiomeSource;
import net.minecraft.world.gen.GenerationStep;
import net.minecraft.world.gen.StructureTerrainAdaptation;
import net.minecraft.world.gen.chunk.ChunkGeneratorSettings;
import net.minecraft.world.gen.chunk.FlatChunkGenerator;
import net.minecraft.world.gen.chunk.FlatChunkGeneratorConfig;
import net.minecraft.world.gen.chunk.NoiseChunkGenerator;
import net.minecraft.world.gen.chunk.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.gen.chunk.placement.StructurePlacement;
import net.minecraft.world.gen.chunk.placement.SpreadType;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.gen.structure.Structure;
import net.lerariemann.infinity.world.MacroChunkPlanner;
import net.lerariemann.infinity.world.PlannerChunkGenerator;
import net.lerariemann.infinity.world.PlannerIndexTest;
import net.lerariemann.infinity.world.PlannerTemplate;
import net.minecraft.world.gen.structure.SwampHutStructure;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;

import java.io.InputStreamReader;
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
        coversFlatPlacementOverride();
        plansNegativeCoordinatesDeterministically();
        plansMultiChunkOwnership();
        parsesPlannerTemplateConfig();
        PlannerIndexTest.run();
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

    private static void filtersMixedSetsAndRescalesPlacement() throws Exception {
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
        var rules = SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(selected), 5L), registries, new FixedBiomeSource(plains));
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
        var unplaced = SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(
                selected.replace("test:keep", "test:no_set")), 5L), registries, new FixedBiomeSource(plains));
        expect(unplaced.selectStructureSets(wrapper).isEmpty(), "registered structures without placements must not invent one");
        for (String invalid : List.of("test:unknown", "minecraft:air", "minecraft:water", "minecraft:spawner",
                "minecraft:not_registered")) {
            String json = invalid.startsWith("test:") ? selected.replace("test:keep", invalid)
                    : selected.replace("minecraft:diamond_ore", invalid);
            expectInvalid(() -> SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(json), 5L), registries, new FixedBiomeSource(plains)), invalid);
        }
        var noise = NoiseConfig.create(ChunkGeneratorSettings.createMissingSettings(),
                lookup.getWrapperOrThrow(RegistryKeys.NOISE_PARAMETERS), 5L);
        var flatConfig = new FlatChunkGeneratorConfig(Optional.of(RegistryEntryList.of()), plains, List.of());
        persistsFlatStructureSelection(flatConfig, registries, noise, keep, drop);
        var calculator = rules.createCalculator(wrapper, noise, new FixedBiomeSource(plains));
        expect(calculator.getStructureSeed() == 5L, "placement calculator must use the dimension seed");
        expect(calculator.getPlacements(keep).equals(List.of(calculator.getStructureSets().get(0).value().placement())),
                "locate must use the same placement as generation");
        expect(calculator.getPlacements(drop).isEmpty(), "locate must not see filtered entries");
        var woods = new FixedBiomeSource(forest);
        var relaxed = SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(selected), 5L), registries, woods);
        var incompatible = relaxed.createCalculator(wrapper, noise, woods);
        expect(incompatible.getStructureSets().size() == 1, "selected structure must survive a disjoint biome source");
        var valid = keep.value().getValidBiomes();
        expect(relaxed.structureBiomes(keep.value(), valid).contains(forest), "allow local biome for selected structure");
        expect(!relaxed.structureBiomes(drop.value(), valid).contains(forest), "do not relax unselected structures");
        expect(!valid.contains(forest), "global structure biome list changed");
        var mixedSource = new CheckerboardBiomeSource(RegistryEntryList.of(plains, forest), 1);
        var partial = SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(selected), 5L), registries, mixedSource);
        expect(partial.structureBiomes(keep.value(), valid) == valid, "one compatible biome must keep the original predicate");
        var indexed = ((SeedWorldgen.SeedPlacementCalculator) incompatible).placementBiomes(woods.getBiomes());
        expect(indexed.contains(plains) && !woods.getBiomes().contains(plains), "placement index must not modify biome source");
        var legacy = JsonParser.parseString(selected).getAsJsonObject();
        legacy.addProperty("seed", "5");
        var strict = SeedWorldgen.resolve(SeedWorldgenSpec.read(legacy), registries, woods);
        expect(strict.createCalculator(wrapper, noise, new FixedBiomeSource(forest)).getStructureSets().isEmpty(),
                "saved dimensions without biome fallback must stay strict");
        var all = SeedWorldgen.resolve(SeedWorldgenSpec.create(JsonParser.parseString(selected.replace("\"test:keep\"",
                "\"test:keep\",\"test:drop\"")), 5L), registries, new FixedBiomeSource(plains));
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

    private static void persistsFlatStructureSelection(FlatChunkGeneratorConfig flatConfig, DynamicRegistryManager registries,
                                                        NoiseConfig noise, RegistryEntry<Structure> keep,
                                                        RegistryEntry<Structure> drop) throws Exception {
        var wrapper = registries.get(RegistryKeys.STRUCTURE_SET).getReadOnlyWrapper();
        var flat = new FlatChunkGenerator(flatConfig);
        expect(flat.createStructurePlacementCalculator(wrapper, noise, 5L).getStructureSets().isEmpty(),
                "the vanilla empty flat overrides must suppress all structures without opt-in");
        Path file = Files.createTempFile(Path.of("."), "flat-", ".json");
        try {
            var input = JsonParser.parseString("""
                    {"natural_ores":false,"dungeons":false,"structures":["test:keep"],"density":3}
                    """);
            var saved = SeedWorldgen.prepare(input, flat, registries);
            expect(SeedWorldgenSpec.read(saved).biomeFallback(), "new flat dimensions must retain biome fallback after reload");
            for (String key : List.of("natural_ores", "dungeons", "ore", "attempts", "size", "structures")) {
                var invalid = input.getAsJsonObject().deepCopy();
                switch (key) {
                    case "natural_ores", "dungeons" -> invalid.addProperty(key, true);
                    case "ore" -> invalid.addProperty(key, "minecraft:diamond_ore");
                    case "structures" -> invalid.add(key, JsonParser.parseString("[]"));
                    default -> invalid.addProperty(key, 8);
                }
                expectInvalid(() -> SeedWorldgen.prepare(invalid, flat, registries), key);
                invalid.add("seed", saved.get("seed"));
                Files.writeString(file, invalid.toString());
                try {
                    SeedWorldgen.load(file, flat, registries);
                    throw new AssertionError("accepted invalid saved flat rule: " + key);
                } catch (IllegalStateException expected) {
                    expect(expected.getCause().getMessage().contains(key), "wrong saved rule rejected: " + key);
                }
            }
            expect(!saved.has("attempts") && !saved.has("size"), "flat must not persist ore tuning");
            Files.writeString(file, saved.toString());
            var restarted = new FlatChunkGenerator(flatConfig);
            var loaded = SeedWorldgen.load(file, restarted, registries);
            var local = loaded.createCalculator(wrapper, noise, restarted.getBiomeSource());
            expect(local.getStructureSeed() == Long.parseLong(saved.get("seed").getAsString()), "flat seed changed on reload");
            expect(local.getStructureSets().size() == 1 && local.getPlacements(drop).isEmpty(), "flat leaked unselected IDs");
            var spread = (RandomSpreadStructurePlacement) local.getPlacements(keep).get(0);
            expect(spread.getSpacing() == 10 && spread.getSeparation() == 4, "flat density lost on reload");
        } finally {
            Files.deleteIfExists(file);
        }
        expect(SeedWorldgen.load(file, flat, registries) == null, "old flat dimensions must remain unbound");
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
        var overworld = lookup.getWrapperOrThrow(RegistryKeys.CHUNK_GENERATOR_SETTINGS).getOrThrow(ChunkGeneratorSettings.OVERWORLD);
        var withVeins = new NoiseChunkGenerator(source, RegistryEntry.of(overworld.value()));
        expectInvalid(() -> SeedWorldgen.prepare(JsonParser.parseString(input), withVeins, DynamicRegistryManager.EMPTY), "ore_veins_enabled");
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

    // The JVM launcher does not weave mixins. Check that the flat override has its own registered hook:
    // it never calls ChunkGenerator's implementation, even when structure_overrides is empty.
    private static void coversFlatPlacementOverride() throws Exception {
        var loader = SeedWorldgenTest.class.getClassLoader();
        try (var reader = new InputStreamReader(loader.getResourceAsStream("infinity.mixins.json"))) {
            var config = JsonParser.parseReader(reader).getAsJsonObject();
            for (var entry : config.getAsJsonArray("mixins")) {
                String name = entry.getAsString();
                if (!name.startsWith("options.Seed")) continue;
                var mixin = new ClassNode();
                new ClassReader(config.get("package").getAsString() + "." + name).accept(mixin, ClassReader.SKIP_CODE);
                boolean flat = mixin.invisibleAnnotations.stream().anyMatch(a -> a.desc.endsWith("/Mixin;")
                        && a.values.contains(List.of(Type.getType(FlatChunkGenerator.class))));
                if (flat && mixin.methods.stream().anyMatch(m -> m.visibleAnnotations != null
                        && m.visibleAnnotations.stream().anyMatch(a -> a.desc.endsWith("/Inject;")
                        && a.values.contains(List.of("createStructurePlacementCalculator"))))) return;
            }
        }
        throw new AssertionError("flat placement override bypasses seed_worldgen");
    }

    private static void plansNegativeCoordinatesDeterministically() {
        var planner = new MacroChunkPlanner(8, 7, 1234L);
        var a = planner.plan(-9, 0, 370037L);
        var b = planner.plan(-9, 0, 370037L);
        var edgeWest = planner.plan(-1, 0, 370037L);
        var edgeEast = planner.plan(0, 0, 370037L);
        expect(a.equals(b), "planner must be deterministic");
        expect(a.localX() == 7 && a.macroX() == -2, "negative coordinates must use floor division");
        expect(edgeWest.eastWest() && edgeEast.eastWest(), "macro boundary must keep a continuous route");
        expect(a.variant() >= 0 && a.variant() < 7, "variant must stay in profile bounds");
        expect(a.regionVariant() >= 0 && a.regionVariant() < 7, "region variant must stay in profile bounds");
    }

    private static void plansMultiChunkOwnership() {
        expect(PlannerChunkGenerator.ownerChunk(-1, 4) == -4, "multi-chunk ownership must use floor division");
        expect(PlannerChunkGenerator.ownerChunk(3, 4) == 0, "chunks in one footprint must share an owner");
        expect(PlannerChunkGenerator.ownerChunk(4, 4) == 4, "next footprint must start at its boundary");
    }

    private static void parsesPlannerTemplateConfig() {
        var template = PlannerTemplate.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("""
                {"path":"test:landmark","role":"landmark","anchor":"region","size_x":4,
                "size_z":3,"offset":[2,1,4],"rotation":"clockwise_90","mirror":"front_back","stage":"features",
                "profile":{"biomes":["sublimity:shallows"],"sequence":"descent/2"},
                "layer":2,"chance":0.25}
                """)).result().orElseThrow();
        expect(template.role() == PlannerTemplate.Role.LANDMARK, "template role must decode");
        expect(template.anchor() == PlannerTemplate.Anchor.REGION, "template anchor must decode");
        expect(template.sizeX() == 4 && template.sizeZ() == 3, "template footprint must decode");
        expect(template.offsetX() == 2 && template.offsetY() == 1 && template.offsetZ() == 4,
                "template offset must decode");
        expect(template.profile().biomes().contains("sublimity:shallows"), "template biome profile must decode");
        expect(template.profile().sequenceGroup().equals("descent") && template.profile().sequenceIndex() == 2,
                "template sequence profile must decode");
        expect(template.stage() == PlannerTemplate.Stage.FEATURES, "template stage must decode");
        expect(template.layer() == 2 && template.chance() == 0.25, "template placement options must decode");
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