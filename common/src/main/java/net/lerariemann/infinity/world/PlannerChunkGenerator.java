package net.lerariemann.infinity.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.resource.ResourceManager;
import net.minecraft.structure.StructurePlacementData;
import net.minecraft.structure.StructureSet;
import net.minecraft.structure.StructureTemplate;
import net.minecraft.structure.StructureTemplateManager;
import net.minecraft.structure.processor.BlockIgnoreStructureProcessor;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockBox;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3i;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.ChunkRegion;
import net.minecraft.world.HeightLimitView;
import net.minecraft.world.Heightmap;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.biome.source.BiomeAccess;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.GenerationStep;
import net.minecraft.world.gen.StructureAccessor;
import net.minecraft.world.gen.chunk.Blender;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.chunk.VerticalBlockSample;
import net.minecraft.world.gen.chunk.placement.StructurePlacementCalculator;
import net.minecraft.world.gen.noise.NoiseConfig;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.stream.Stream;

public class PlannerChunkGenerator extends ChunkGenerator {
    public static final Codec<PlannerChunkGenerator> CODEC = RecordCodecBuilder.create(instance ->
            instance.group(
                    BiomeSource.CODEC.fieldOf("biome_source").forGetter(ChunkGenerator::getBiomeSource),
                    Codec.STRING.listOf().optionalFieldOf("structure_paths", List.of()).forGetter(g -> g.structurePaths),
                    Codec.INT.listOf().optionalFieldOf("weights", List.of()).forGetter(g -> g.weights),
                    PlannerTemplate.CODEC.listOf().optionalFieldOf("templates", List.of()).forGetter(g -> g.templates),
                    Codec.INT.optionalFieldOf("region_size", 8).forGetter(g -> g.regionSize),
                    Codec.LONG.optionalFieldOf("salt", 0L).forGetter(g -> g.salt),
                    Codec.INT.optionalFieldOf("placement_y", 0).forGetter(g -> g.placementY),
                    Codec.INT.optionalFieldOf("minimum_y", 0).forGetter(g -> g.minimumY),
                    Codec.INT.optionalFieldOf("world_height", 256).forGetter(g -> g.worldHeight),
                    Codec.INT.optionalFieldOf("variant_count", 0).forGetter(g -> g.variantCount)
            ).apply(instance, PlannerChunkGenerator::new)
    );

    private final List<String> structurePaths;
    private final List<Integer> weights;
    private final List<PlannerTemplate> templates;
    private final int regionSize;
    private final long salt;
    private final int placementY;
    private final int minimumY;
    private final int worldHeight;
    private final MacroChunkPlanner planner;
    private final int variantCount;
    private volatile RuntimeIndex runtime;

    public PlannerChunkGenerator(BiomeSource biomeSource, List<String> structurePaths, List<Integer> weights,
                                 List<PlannerTemplate> templates, int regionSize, long salt, int placementY,
                                 int minimumY, int worldHeight) {
        this(biomeSource, structurePaths, weights, templates, regionSize, salt, placementY, minimumY, worldHeight, 0);
    }

    private PlannerChunkGenerator(BiomeSource biomeSource, List<String> structurePaths, List<Integer> weights,
                                  List<PlannerTemplate> templates, int regionSize, long salt, int placementY,
                                  int minimumY, int worldHeight, int variantCount) {
        super(biomeSource);
        this.structurePaths = List.copyOf(structurePaths);
        this.weights = List.copyOf(weights);
        this.templates = templates.isEmpty() ? legacyTemplates(structurePaths, weights) : List.copyOf(templates);
        this.regionSize = regionSize;
        this.salt = salt;
        this.placementY = placementY;
        this.minimumY = minimumY;
        this.worldHeight = worldHeight;
        this.variantCount = variantCount;
        this.planner = new MacroChunkPlanner(regionSize, variantCount > 0 ? variantCount : Math.max(1, this.templates.size()), salt);
    }

    public PlannerChunkGenerator(BiomeSource biomeSource, List<String> structurePaths, List<Integer> weights,
                                 int regionSize, long salt, int placementY) {
        this(biomeSource, structurePaths, weights, List.of(), regionSize, salt, placementY, 0, 256);
    }

    public static int ownerChunk(int chunk, int footprint) {
        return Math.floorDiv(chunk, footprint) * footprint;
    }

    @Override
    protected Codec<? extends ChunkGenerator> getCodec() {
        return CODEC;
    }

    @Override
    public StructurePlacementCalculator createStructurePlacementCalculator(RegistryWrapper<StructureSet> structureSetRegistry,
                                                                              NoiseConfig noiseConfig, long seed) {
        return StructurePlacementCalculator.create(noiseConfig, seed, this.biomeSource, Stream.empty());
    }

    @Override
    public void carve(ChunkRegion chunkRegion, long seed, NoiseConfig noiseConfig, BiomeAccess biomeAccess,
                      StructureAccessor structureAccessor, Chunk chunk, GenerationStep.Carver carverStep) {
        if (carverStep != GenerationStep.Carver.AIR) {
            return;
        }
        generate(chunkRegion, chunk, seed, biomeAccess, PlannerTemplate.Stage.CARVE);
    }

    static final class RuntimeIndex {
        final ResourceManager resources;
        final Map<PlannerTemplate.Stage, PlannerIndex> stages = new ConcurrentHashMap<>();
        final ChunkSlices slices = new ChunkSlices();
        private final Function<Identifier, Optional<StructureTemplate>> loader;
        private final Map<String, Optional<StructureTemplate>> loaded = new ConcurrentHashMap<>();

        RuntimeIndex(ResourceManager resources, Function<Identifier, Optional<StructureTemplate>> loader) {
            this.resources = resources;
            this.loader = loader;
        }

        Optional<StructureTemplate> template(PlannerTemplate config) {
            return loaded.computeIfAbsent(config.path(), path -> loader.apply(new Identifier(path)));
        }
    }

    private RuntimeIndex index(ResourceManager resources, StructureTemplateManager manager) {
        var current = runtime;
        if (current != null && current.resources == resources) return current;
        synchronized (this) {
            if (runtime == null || runtime.resources != resources) runtime = new RuntimeIndex(resources, manager::getTemplate);
            return runtime;
        }
    }

    private void generate(StructureWorldAccess region, Chunk chunk, long seed, BiomeAccess biomes, PlannerTemplate.Stage stage) {
        var world = region.toServerWorld();
        var manager = world.getStructureTemplateManager();
        var index = index(world.getServer().getResourceManager(), manager);
        var layout = index.stages.computeIfAbsent(stage, key -> new PlannerIndex(
                templates.stream().filter(t -> t.stage() == key).toList(), regionSize,
                t -> index.template(t).map(StructureTemplate::getSize).orElse(Vec3i.ZERO)));
        List<Site> sites = new ArrayList<>();
        layout.forChunk(chunk.getPos(), (hit, x, z) -> {
            var candidates = hit.choices().stream().filter(t -> matchesBiome(t, biomes, x, z)).toList();
            if (candidates.isEmpty()) return;
            var choice = chooseTemplate(candidates, planner.plan(x, z, seed), seed, x, z);
            if (choice == null) return;
            if (hit.sequence()) {
                for (var part : hit.parts()) {
                    if (matchesBiome(part, biomes, x, z)) sites.add(site(part, x, z));
                }
            } else if (hit.parts().contains(choice)) {
                sites.add(site(choice, x, z));
            }
        });
        sites.sort(Comparator.comparingInt((Site site) -> site.template().layer())
                .thenComparingInt(Site::anchorX).thenComparingInt(Site::anchorZ));
        for (Site site : sites) placeSite(region, chunk, index, site, seed);
    }

    private boolean matchesBiome(PlannerTemplate template, BiomeAccess biomeAccess, int anchorX, int anchorZ) {
        return template.profile().biomes().isEmpty()
                || biomeAccess.getBiome(new BlockPos(anchorX * 16 + 8, placementY, anchorZ * 16 + 8))
                .getKey().map(key -> template.profile().biomes().contains(key.getValue().toString())).orElse(false);
    }

    private Site site(PlannerTemplate template, int anchorX, int anchorZ) {
        BlockPos origin = new BlockPos(anchorX * 16 + template.offsetX(),
                placementY + template.offsetY(), anchorZ * 16 + template.offsetZ());
        return new Site(template, origin, anchorX, anchorZ);
    }

    private PlannerTemplate chooseTemplate(List<PlannerTemplate> candidates, MacroChunkPlanner.Plan plan,
                                           long seed, int anchorX, int anchorZ) {
        List<PlannerTemplate> preferred;
        if (candidates.get(0).anchor() == PlannerTemplate.Anchor.REGION) {
            preferred = candidates.stream().filter(template -> template.role() == PlannerTemplate.Role.LANDMARK).toList();
            if (preferred.isEmpty()) {
                preferred = candidates;
            }
        } else {
            PlannerTemplate.Role preferredRole = plan.crossroad() ? PlannerTemplate.Role.CROSSROAD
                    : plan.eastWest() ? PlannerTemplate.Role.EAST_WEST
                    : plan.northSouth() ? PlannerTemplate.Role.NORTH_SOUTH
                    : PlannerTemplate.Role.ROOM;
            preferred = candidates.stream()
                    .filter(template -> template.role() == preferredRole).toList();
            if (preferred.isEmpty() && preferredRole != PlannerTemplate.Role.ROOM) {
                preferred = candidates.stream().filter(template -> template.role() == PlannerTemplate.Role.ROOM).toList();
            }
            if (preferred.isEmpty()) {
                preferred = candidates;
            }
        }
        if (preferred.isEmpty()) {
            return null;
        }

        long totalWeight = preferred.stream().mapToLong(PlannerTemplate::weight).sum();
        if (totalWeight == 0) {
            return null;
        }
        long roll = Math.floorMod(mix(seed ^ salt ^ plan.regionVariant(), anchorX, anchorZ), totalWeight);
        PlannerTemplate selected = preferred.get(preferred.size() - 1);
        for (PlannerTemplate template : preferred) {
            roll -= template.weight();
            if (roll < 0) {
                selected = template;
                break;
            }
        }
        long chanceRoll = Math.floorMod(mix(seed ^ salt ^ plan.variant(), anchorX, anchorZ), 1_000_000L);
        return chanceRoll < selected.chance() * 1_000_000L ? selected : null;
    }

    private void placeSite(StructureWorldAccess region, Chunk chunk, RuntimeIndex index, Site site, long seed) {
        PlannerTemplate config = site.template();
        var template = index.template(config).orElse(null);
        if (template == null) return;
        if (!config.profile().extent().equals(Vec3i.ZERO) && !config.profile().extent().equals(template.getSize())) {
            throw new IllegalArgumentException("Wrong profile.extent for " + config.path() + ": expected " + template.getSize());
        }
        StructurePlacementData placement = index.slices.placement(site.origin(), chunk.getPos())
                .setRotation(config.rotation())
                .setMirror(config.mirror())
                .setPlaceFluids(config.profile().keepFluids())
                .setIgnoreEntities(!config.placeEntities())
                .setUpdateNeighbors(false);
        if (config.ignoreAir()) {
            placement.addProcessor(BlockIgnoreStructureProcessor.IGNORE_AIR);
        }

        BlockBox chunkBox = new BlockBox(chunk.getPos().getStartX(), minimumY, chunk.getPos().getStartZ(),
                chunk.getPos().getStartX() + 15, minimumY + worldHeight - 1, chunk.getPos().getStartZ() + 15);
        if (!template.calculateBoundingBox(placement, site.origin()).intersects(chunkBox)) {
            return;
        }
        placement.setBoundingBox(chunkBox);
        Random random = Random.create(mix(seed ^ salt, site.anchorX(), site.anchorZ()) ^ config.path().hashCode());
        template.place(region, site.origin(), site.origin(), placement, random, 0);
    }

    private static List<PlannerTemplate> legacyTemplates(List<String> paths, List<Integer> weights) {
        List<PlannerTemplate> result = new ArrayList<>();
        for (int i = 0; i < paths.size(); i++) {
            PlannerTemplate.Role role = paths.size() == 3 ? switch (i) {
                case 0 -> PlannerTemplate.Role.CROSSROAD;
                case 1 -> PlannerTemplate.Role.EAST_WEST;
                case 2 -> PlannerTemplate.Role.NORTH_SOUTH;
                default -> PlannerTemplate.Role.ROOM;
            } : PlannerTemplate.Role.ROOM;
            int weight = i < weights.size() ? Math.max(0, weights.get(i)) : 1;
            result.add(new PlannerTemplate(paths.get(i), role, weight, PlannerTemplate.Anchor.CHUNK,
                    1, 1, Vec3i.ZERO, BlockRotation.NONE, BlockMirror.NONE,
                    "main", PlannerProfile.DEFAULT, PlannerTemplate.Stage.CARVE, 0, true, false, 1.0));
        }
        return result;
    }

    private static long mix(long seed, int x, int z) {
        long value = seed + x * 341873128712L + z * 132897987541L;
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }

    @Override
    public void buildSurface(ChunkRegion region, StructureAccessor structures, NoiseConfig noiseConfig, Chunk chunk) {
        generate(region, chunk, region.getSeed(), region.getBiomeAccess(), PlannerTemplate.Stage.SURFACE);
    }

    @Override
    public void generateFeatures(StructureWorldAccess region, Chunk chunk, StructureAccessor structures) {
        super.generateFeatures(region, chunk, structures);
        generate(region, chunk, region.getSeed(), region.getBiomeAccess(), PlannerTemplate.Stage.FEATURES);
    }

    @Override
    public void populateEntities(ChunkRegion region) {
    }

    @Override
    public int getHeight(int x, int z, Heightmap.Type heightmap, HeightLimitView world, NoiseConfig noiseConfig) {
        return placementY;
    }

    @Override
    public VerticalBlockSample getColumnSample(int x, int z, HeightLimitView world, NoiseConfig noiseConfig) {
        BlockState[] states = new BlockState[world.getHeight()];
        for (int i = 0; i < states.length; i++) {
            states[i] = Blocks.AIR.getDefaultState();
        }
        return new VerticalBlockSample(world.getBottomY(), states);
    }

    @Override
    public void getDebugHudText(List<String> text, NoiseConfig noiseConfig, BlockPos pos) {
    }

    @Override
    public int getWorldHeight() {
        return worldHeight;
    }

    @Override
    public CompletableFuture<Chunk> populateNoise(Executor executor, Blender blender, NoiseConfig noiseConfig,
                                                   StructureAccessor structureAccessor, Chunk chunk) {
        return CompletableFuture.completedFuture(chunk);
    }

    @Override
    public int getSeaLevel() {
        return placementY;
    }

    @Override
    public int getMinimumY() {
        return minimumY;
    }

    private record Site(PlannerTemplate template, BlockPos origin, int anchorX, int anchorZ) {
    }
}
