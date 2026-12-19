package net.lerariemann.infinity.util.teleport;

import com.google.gson.JsonElement;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.lerariemann.infinity.InfinityMod;
import net.lerariemann.infinity.access.MinecraftServerAccess;
import net.lerariemann.infinity.block.custom.Boopable;
import net.lerariemann.infinity.block.custom.InfinityPortalBlock;
import net.lerariemann.infinity.block.entity.InfinityPortalBlockEntity;
import net.lerariemann.infinity.compat.CreateCompat;
import net.lerariemann.infinity.compat.kubejs.Events;
import net.lerariemann.infinity.dimensions.RandomDimension;
import net.lerariemann.infinity.options.InfinityOptions;
import net.lerariemann.infinity.options.PortalColorApplier;
import net.lerariemann.infinity.options.SeedWorldgen;
import net.lerariemann.infinity.registry.core.ModBlocks;
import net.lerariemann.infinity.registry.var.ModCriteria;
import net.lerariemann.infinity.registry.var.ModPayloads;
import net.lerariemann.infinity.registry.var.ModSounds;
import net.lerariemann.infinity.registry.var.ModStats;
import net.lerariemann.infinity.util.BackportMethods;
import net.lerariemann.infinity.util.InfinityMethods;
import net.lerariemann.infinity.util.PlatformMethods;
import net.lerariemann.infinity.util.core.CommonIO;
import net.lerariemann.infinity.util.core.RandomProvider;
import net.lerariemann.infinity.util.loading.DimensionGrabber;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.NetherPortalBlock;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.RegistryOps;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockLocating;
import net.minecraft.world.TeleportTarget;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.dimension.DimensionOptions;
import net.minecraft.world.gen.chunk.ChunkGeneratorSettings;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static net.lerariemann.infinity.util.InfinityMethods.isCreateLoaded;

public interface PortalCreator {
    static String seedNoiseSettings(MinecraftServer server, boolean islands) {
        var registries = server.getRegistryManager();
        var key = islands ? ChunkGeneratorSettings.FLOATING_ISLANDS : ChunkGeneratorSettings.OVERWORLD;
        var settings = registries.get(RegistryKeys.CHUNK_GENERATOR_SETTINGS).getOrThrow(key);
        return ChunkGeneratorSettings.CODEC.encodeStart(RegistryOps.of(JsonOps.INSTANCE, registries), settings)
                .getOrThrow(false, InfinityMod.LOGGER::error).toString();
    }

    static String seedNoiseSettings(MinecraftServer server, boolean islands, @Nullable String body, @Nullable String surface,
                                     int seaLevel, boolean naturalOres, int islandScale, int islandDensity,
                                     int islandThickness, int islandSpread) {
        JsonObject settings = JsonParser.parseString(seedNoiseSettings(server, islands)).getAsJsonObject();
        settings.addProperty("ore_veins_enabled", !islands && naturalOres);
        if (islands) {
            settings.add("default_fluid", blockState("minecraft:air"));
            settings.addProperty("sea_level", 0);
            settings.addProperty("aquifers_enabled", false);
            JsonObject router = settings.getAsJsonObject("noise_router");
            router.add("final_density", islandDensity(islandScale, islandDensity, islandThickness, islandSpread));
        } else if (seaLevel != 0) {
            settings.addProperty("sea_level", seaLevel);
        }
        if (body != null) {
            settings.add("default_block", blockState(body));
            replaceRock(settings.get("surface_rule"), body);
        }
        if (surface != null) {
            JsonObject top = surfaceRule(surface);
            JsonArray sequence = new JsonArray();
            if (!islands) {
                JsonObject above = new JsonObject();
                above.addProperty("type", "minecraft:condition");
                above.add("if_true", new JsonObject());
                above.getAsJsonObject("if_true").addProperty("type", "minecraft:above_preliminary_surface");
                above.add("then_run", top);
                sequence.add(above);
            } else {
                sequence.add(top);
            }
            sequence.add(settings.get("surface_rule"));
            JsonObject replacement = new JsonObject();
            replacement.addProperty("type", "minecraft:sequence");
            replacement.add("sequence", sequence);
            settings.add("surface_rule", replacement);
        }
        return settings.toString();
    }

    private static JsonObject blockState(String id) {
        JsonObject result = new JsonObject();
        result.addProperty("Name", id);
        return result;
    }

    private static JsonObject surfaceRule(String surface) {
        JsonObject depth = new JsonObject();
        depth.addProperty("type", "minecraft:stone_depth");
        depth.addProperty("surface_type", "floor");
        depth.addProperty("offset", 0);
        depth.addProperty("add_surface_depth", false);
        depth.addProperty("secondary_depth_range", 0);
        JsonObject resultState = new JsonObject();
        resultState.addProperty("Name", surface);
        JsonObject block = new JsonObject();
        block.addProperty("type", "minecraft:block");
        block.add("result_state", resultState);
        JsonObject condition = new JsonObject();
        condition.addProperty("type", "minecraft:condition");
        condition.add("if_true", depth);
        condition.add("then_run", block);
        return condition;
    }

    private static void replaceRock(JsonElement element, String body) {
        if (!element.isJsonObject()) return;
        JsonObject rule = element.getAsJsonObject();
        String type = rule.has("type") ? rule.get("type").getAsString() : "";
        if ("minecraft:sequence".equals(type)) {
            for (JsonElement child : rule.getAsJsonArray("sequence")) replaceRock(child, body);
        } else if ("minecraft:condition".equals(type)) {
            replaceRock(rule.get("then_run"), body);
        } else if ("minecraft:block".equals(type)) {
            JsonObject result = rule.getAsJsonObject("result_state");
            if (result != null && ("minecraft:stone".equals(result.get("Name").getAsString())
                    || "minecraft:deepslate".equals(result.get("Name").getAsString()))) {
                result.addProperty("Name", body);
            }
        }
    }

    private static JsonObject islandDensity(int scaleStep, int densityStep, int thicknessStep, int spreadStep) {
        double scale = 256.0 / (96.0 * Math.pow(2.0, scaleStep / 4.0));
        double threshold = 0.16 - 0.032 * densityStep;
        double thickness = 13.0 + 2.0 * thicknessStep;
        double spread = 10.0 * (4.0 + spreadStep);
        JsonElement footprint = clamp(mul(3, add(-threshold, horizontal("minecraft:pillar_rareness", scale))), 1);
        JsonElement shift = mul(spread, clamp(horizontal("minecraft:cave_layer", scale / 3.0), 0.65));
        JsonObject height = new JsonObject();
        height.addProperty("type", "minecraft:y_clamped_gradient");
        height.addProperty("from_y", 0);
        height.addProperty("to_y", 256);
        height.addProperty("from_value", -112);
        height.addProperty("to_value", 144);
        JsonObject halfNegative = new JsonObject();
        halfNegative.addProperty("type", "minecraft:half_negative");
        halfNegative.add("argument", add(height, shift));
        JsonObject distance = new JsonObject();
        distance.addProperty("type", "minecraft:abs");
        distance.add("argument", halfNegative);
        JsonElement detail = clamp(mul(0.45, primitive("minecraft:end/base_3d_noise")), 0.22);
        JsonElement shape = add(add(footprint, detail), mul(-1.0 / thickness, distance));
        JsonObject interpolated = new JsonObject();
        interpolated.addProperty("type", "minecraft:interpolated");
        JsonObject blend = new JsonObject();
        blend.addProperty("type", "minecraft:blend_density");
        blend.add("argument", shape);
        interpolated.add("argument", blend);
        JsonObject squeeze = new JsonObject();
        squeeze.addProperty("type", "minecraft:squeeze");
        squeeze.add("argument", mul(0.64, interpolated));
        return squeeze;
    }

    private static JsonPrimitive primitive(String value) {
        return new JsonPrimitive(value);
    }

    private static JsonObject add(JsonElement first, JsonElement second) {
        JsonObject result = new JsonObject();
        result.addProperty("type", "minecraft:add");
        result.add("argument1", first);
        result.add("argument2", second);
        return result;
    }

    private static JsonObject add(double first, JsonElement second) {
        return add(new JsonPrimitive(first), second);
    }

    private static JsonObject mul(double factor, JsonElement field) {
        JsonObject result = new JsonObject();
        result.addProperty("type", "minecraft:mul");
        result.addProperty("argument1", factor);
        result.add("argument2", field);
        return result;
    }

    private static JsonObject clamp(JsonElement field, double limit) {
        JsonObject result = new JsonObject();
        result.addProperty("type", "minecraft:clamp");
        result.add("input", field);
        result.addProperty("min", -limit);
        result.addProperty("max", limit);
        return result;
    }

    private static JsonObject horizontal(String id, double scale) {
        JsonObject noise = new JsonObject();
        noise.addProperty("type", "minecraft:noise");
        noise.addProperty("noise", id);
        noise.addProperty("xz_scale", scale);
        noise.addProperty("y_scale", 0);
        JsonObject cache = new JsonObject();
        cache.addProperty("type", "minecraft:cache_2d");
        cache.add("argument", noise);
        return cache;
    }


    static boolean tryCreatePortalById(String dimString, ServerWorld world, BlockPos pos) {
        MinecraftServer server = world.getServer();
        Identifier dimName = new Identifier(dimString);
        PlayerEntity nearestPlayer = world.getClosestPlayer(pos.getX(), pos.getY(), pos.getZ(), 5, false);

        if (dimName.getPath().equals("random")) {
            dimName = InfinityMethods.getRandomId(world.random);
        }
        if (((MinecraftServerAccess) server).infinity$needsInvocation()) {
            onInvocationNeedDetected(nearestPlayer);
            return false;
        }

        boolean dimensionExistsAlready = isWorldRegistered(server, RegistryKey.of(RegistryKeys.WORLD, dimName));
        // 为了保证下界传送门方块一定变成 InfinityPortalBlock
        BlockState blockState = world.getBlockState(pos);
        if (blockState.getBlock() instanceof NetherPortalBlock) {
            modifyPortalRecursive(world, pos, forInitialSetupping(world, pos, dimName, dimensionExistsAlready));
        }

        if (dimensionExistsAlready) {
            if (nearestPlayer != null) {
                nearestPlayer.increaseStat(ModStats.PORTALS_OPENED_STAT, 1);
            }
            runAfterEffects(world, pos, false, true);
        } else {
            boolean isDimensionNew = tryAddInfinityDimension(server, dimName);
            runAfterEffects(world, pos, isDimensionNew, true);

            if (nearestPlayer != null) {
                if (isDimensionNew) {
                    nearestPlayer.increaseStat(ModStats.DIMS_OPENED_STAT, 1);
                    ModCriteria.DIMS_OPENED.trigger((ServerPlayerEntity) nearestPlayer);
                }
                nearestPlayer.increaseStat(ModStats.PORTALS_OPENED_STAT, 1);
            }
        }
        return true;
    }

    static void addInfinityDimensionIfNotExists(MinecraftServer server, Identifier dimName) {
        if (!isWorldRegistered(server, RegistryKey.of(RegistryKeys.WORLD, dimName))) {
            tryAddInfinityDimension(server, dimName);
        }
    }

    /* Calls to open the portal and attributes the relevant statistics to a player provided. */
    static void openWithStatIncrease(PlayerEntity player, MinecraftServer s, ServerWorld world, BlockPos pos) {
        if (((MinecraftServerAccess) s).infinity$needsInvocation()) {
            onInvocationNeedDetected(player);
            return;
        }
        boolean isDimensionNew = false;

        BlockEntity blockEntity = world.getBlockEntity(pos);
        if (blockEntity instanceof InfinityPortalBlockEntity infinityPortalBlockEntity) {
            Identifier i = infinityPortalBlockEntity.getDimension();
            if (i.getNamespace().equals(InfinityMod.MOD_ID)) {
                isDimensionNew = tryAddInfinityDimension(s, i);
            }
            modifyPortalRecursive(world, pos, be -> {
                be.setOpen(true);
                be.markDirty();
            });
            runAfterEffects(world, pos, isDimensionNew, true);
        }

        if (player != null) {
            if (isDimensionNew) {
                player.increaseStat(ModStats.DIMS_OPENED_STAT, 1);
                ModCriteria.DIMS_OPENED.trigger((ServerPlayerEntity) player);
            }
            player.increaseStat(ModStats.PORTALS_OPENED_STAT, 1);
        }
    }

    static void onInvocationNeedDetected(PlayerEntity player) {
        if (player != null) player.sendMessage(Text.translatable("error.infinity.invocation_needed"));
    }

    /**
     * Updates this and all neighbouring portal blocks with a new dimension and open status.
     */
    static void modifyPortalRecursive(ServerWorld world, BlockPos pos, Identifier id, boolean open) {
        modifyPortalRecursive(world, pos, forInitialSetupping(world, pos, id, open));
    }

    /**
     * Recursively creates a queue of neighbouring portal blocks and for each of them executes an action.
     */
    static void modifyPortalRecursive(ServerWorld world, BlockPos pos, Consumer<InfinityPortalBlockEntity> consumer) {
        modifyPortalRecursive(world, pos, new PortalModifier(consumer));
    }

    static void modifyPortalRecursive(ServerWorld world, BlockPos pos, BiConsumer<World, BlockPos> modifier) {
        Direction.Axis axis = world.getBlockState(pos).get(NetherPortalBlock.AXIS);
        BlockLocating.Rectangle rect = BlockLocating.getLargestRectangle(pos, axis, 21, Direction.Axis.Y, 21, posx -> world.getBlockState(posx).getBlock() instanceof NetherPortalBlock);
        for (int i = 0; i < rect.width; i++) {
            for (int j = 0; j < rect.height; j++) {
                BlockPos blockPos = rect.lowerLeft.up(j).offset(axis, i);
                modifier.accept(world, blockPos);
            }
        }
    }

    static Consumer<BlockPos> infPortalSetupper(ServerWorld world, BlockPos pos) {
        BlockState originalState = world.getBlockState(pos);
        BlockState state = ModBlocks.PORTAL.get().getDefaultState()
                .with(NetherPortalBlock.AXIS, originalState.get(NetherPortalBlock.AXIS))
                .with(InfinityPortalBlock.BOOP, !Boopable.getBoop(world.getBlockState(pos)));
        return p -> world.setBlockState(p, state, 3, 1);
    }

    static PortalModifierUnion forInitialSetupping(ServerWorld world, BlockPos pos, Identifier id, boolean open) {
        return forInitialSetupping(world, pos, id, open, PortalColorApplier.of(id, world.getServer()));
    }

    private static PortalModifierUnion forInitialSetupping(ServerWorld world, BlockPos pos, Identifier id, boolean open, PortalColorApplier applier) {
        PortalModifierUnion union = new PortalModifierUnion()
                .addSetupper(infPortalSetupper(world, pos))
                .addModifier(nbpe -> nbpe.setDimension(id))
                .addModifier(npbe -> npbe.setColor(applier.apply(npbe.getPos())))
                .addModifier(npbe -> npbe.setOpen(open))
                .addModifier(BlockEntity::markDirty);
        if (isCreateLoaded()) {
            union.addModifier(CreateCompat::tryModifyRails);
        }
        return union;
    }


    /**
     * Calls to create the dimension based on its ID. Returns true if the dimension being opened is indeed brand new.
     */
    static boolean tryAddInfinityDimension(MinecraftServer server, Identifier id) {
        /* checks if the dimension requested is valid and does not already exist */
        if (!id.getNamespace().equals(InfinityMod.MOD_ID)) return false;
        RegistryKey<World> key = RegistryKey.of(RegistryKeys.WORLD, id);
        if (((MinecraftServerAccess) (server)).infinity$hasToAdd(key)) return false;
        ServerWorld w = server.getWorld(key);
        if (w != null) return false;

        /* creates the dimension datapack */
        RandomDimension d = Events.postInfinityDimAdded(server, id);

        if (!RandomProvider.rule("runtimeGenerationEnabled")) return false;
        ((MinecraftServerAccess) (server)).infinity$addWorld(key, (new DimensionGrabber(server.getRegistryManager())).grab_all(d));
        server.getPlayerManager().getPlayerList().forEach(a -> sendNewWorld(a, id, d));
        return true;
    }

    /**
     * Adds an already-instantiated DimensionOptions JSON string with optional InfinityOptions JSON string.
     * Decodes and validates everything in memory before writing minimal datapack files for restart recovery.
     */
    static boolean tryAddCustomDimension(MinecraftServer server, Identifier id, String dimensionJson, @Nullable String optionsJson) {
        if (server == null || id == null) return false;
        JsonObject dimensionData = parseJsonObject(dimensionJson, "dimension", id);
        if (dimensionData == null) return false;

        JsonObject optionsData = null;
        if (optionsJson != null && !optionsJson.isBlank()) {
            optionsData = parseJsonObject(optionsJson, "options", id);
            if (optionsData == null) return false;
        }
        return addCustomDimensionInternal(server, id, dimensionData, optionsData) != null;
    }

    /**
     * Validates a custom dimension JSON payload, allocates an unused infinity:pregen_<random> ID,
     * registers the dimension, and converts the vanilla nether portal at pos into an open Infinity portal
     * colored from the in-memory options NBT. Returns the allocated dimension ID, or null on failure.
     */
    static @Nullable Identifier tryCreateCustomPortal(ServerWorld world, BlockPos pos, String dimensionJson, @Nullable String optionsJson) {
        if (world == null || pos == null) return null;
        if (!world.getBlockState(pos).isOf(Blocks.NETHER_PORTAL)) return null;

        MinecraftServer server = world.getServer();
        if (server == null) return null;

        PlayerEntity nearestPlayer = world.getClosestPlayer(pos.getX(), pos.getY(), pos.getZ(), 5, false);
        if (((MinecraftServerAccess) server).infinity$needsInvocation()) {
            onInvocationNeedDetected(nearestPlayer);
            return null;
        }
        if (!RandomProvider.rule("runtimeGenerationEnabled")) return null;

        JsonObject dimensionData = parseJsonObject(dimensionJson, "dimension", null);
        if (dimensionData == null) return null;

        JsonObject optionsData = null;
        if (optionsJson != null && !optionsJson.isBlank()) {
            optionsData = parseJsonObject(optionsJson, "options", null);
            if (optionsData == null) return null;
        }

        Identifier id = allocatePregenDimensionId(server, world);
        if (id == null) return null;

        NbtCompound optionsNbt = addCustomDimensionInternal(server, id, dimensionData, optionsData);
        if (optionsNbt == null) return null;

        PortalColorApplier applier = PortalColorApplier.of(id, optionsNbt);
        if (world.getBlockState(pos).isOf(Blocks.NETHER_PORTAL)) {
            modifyPortalRecursive(world, pos, forInitialSetupping(world, pos, id, true, applier));
        }
        runAfterEffects(world, pos, true, true);
        if (nearestPlayer instanceof ServerPlayerEntity sp) {
            sp.increaseStat(ModStats.DIMS_OPENED_STAT, 1);
            ModCriteria.DIMS_OPENED.trigger(sp);
            sp.increaseStat(ModStats.PORTALS_OPENED_STAT, 1);
        }
        return id;
    }

    private static @Nullable NbtCompound addCustomDimensionInternal(MinecraftServer server, Identifier id, JsonObject dimensionData, @Nullable JsonObject optionsData) {
        if (server == null || id == null || dimensionData == null) return null;
        if (((MinecraftServerAccess) server).infinity$needsInvocation()) return null;
        if (!RandomProvider.rule("runtimeGenerationEnabled")) return null;
        if (!InfinityMod.MOD_ID.equals(id.getNamespace())) return null;

        String dimPath = id.getPath();
        if (dimPath.isEmpty() || InfinityMod.MOD_ID.equals(dimPath)
                || dimPath.contains("/") || dimPath.contains("\\") || dimPath.contains("..")) {
            InfinityMod.LOGGER.warn("Rejected invalid custom dimension id: {}", id);
            return null;
        }

        RegistryKey<World> key = RegistryKey.of(RegistryKeys.WORLD, id);
        if (isWorldRegistered(server, key)) return null;

        Path datapacksDir = server.getSavePath(WorldSavePath.DATAPACKS);
        Path root = datapacksDir.resolve(dimPath);
        if (Files.exists(root)) {
            InfinityMod.LOGGER.warn("Refused to overwrite existing datapack directory for dimension {}: {}", id, root);
            return null;
        }

        JsonElement typeElement = dimensionData.get("type");
        if (typeElement == null || !typeElement.isJsonPrimitive() || !typeElement.getAsJsonPrimitive().isString()) {
            InfinityMod.LOGGER.warn("Custom dimension {} must reference a registered dimension_type ID string", id);
            return null;
        }

        RegistryOps<JsonElement> registryOps = RegistryOps.of(JsonOps.INSTANCE, server.getRegistryManager());
        DataResult<DimensionOptions> decoded = DimensionOptions.CODEC.parse(registryOps, dimensionData);
        if (decoded.result().isEmpty()) {
            String error = decoded.error().map(DataResult.PartialResult::message).orElse("unknown decode error");
            InfinityMod.LOGGER.warn("Failed to decode DimensionOptions for {}: {}", id, error);
            return null;
        }

        DimensionOptions dimensionOptions = decoded.result().get();
        if (dimensionOptions.dimensionTypeEntry().getKey().isEmpty()) {
            InfinityMod.LOGGER.warn("Custom dimension {} must use a registered DimensionType", id);
            return null;
        }
        for (RegistryEntry<Biome> biome : dimensionOptions.chunkGenerator().getBiomeSource().getBiomes()) {
            if (biome.getKey().isEmpty()) {
                InfinityMod.LOGGER.warn("Custom dimension {} contains an unregistered inline Biome", id);
                return null;
            }
        }

        JsonObject seedWorldgenData = null;
        if (optionsData != null && optionsData.has("seed_worldgen")) {
            try {
                seedWorldgenData = SeedWorldgen.prepare(optionsData.remove("seed_worldgen"),
                        dimensionOptions.chunkGenerator(), server.getRegistryManager());
            } catch (IllegalArgumentException e) {
                InfinityMod.LOGGER.warn("Invalid seed worldgen rules for dimension {}: {}", id, e.getMessage());
                return null;
            }
        }

        String optionsText = null;
        NbtCompound optionsNbt = new NbtCompound();
        if (optionsData != null && optionsData.size() > 0) {
            optionsText = optionsData.toString();
            optionsNbt = validateOptionsJson(optionsData, optionsText, id);
            if (optionsNbt == null) return null;
        }

        Path stagingDir = null;
        try {
            Files.createDirectories(datapacksDir);
            // Seeded packs must not be discovered during staging, even after an interrupted creation.
            Path stagingParent = seedWorldgenData == null ? datapacksDir : datapacksDir.getParent();
            stagingDir = Files.createTempDirectory(stagingParent, ".infinity-tmp-");
            Path dataDir = stagingDir.resolve("data").resolve(InfinityMod.MOD_ID);
            CommonIO.write(dimensionData.toString(), dataDir.resolve("dimension"), dimPath + ".json");
            if (optionsText != null) {
                CommonIO.write(optionsText, dataDir, "options.json");
            }
            if (seedWorldgenData != null) {
                CommonIO.write(seedWorldgenData.toString(), dataDir, SeedWorldgen.FILE_NAME);
            }
            CommonIO.write(buildPackMcmetaJson(id), stagingDir, "pack.mcmeta");

            moveDirectoryAtomically(stagingDir, root);
            stagingDir = null;
        } catch (IOException | RuntimeException e) {
            InfinityMod.LOGGER.error("Failed to write datapack for custom dimension {}", id, e);
            if (stagingDir != null) {
                deleteDirectoryQuietly(stagingDir);
            }
            return null;
        }

        if (!registerCustomDimension(
                id,
                root,
                () -> ((MinecraftServerAccess) server).infinity$addWorld(key, dimensionOptions),
                () -> isWorldRegistered(server, key)
        )) {
            return null;
        }
        return optionsNbt;
    }

    private static @Nullable Identifier allocatePregenDimensionId(MinecraftServer server, ServerWorld world) {
        Path datapacksDir = server.getSavePath(WorldSavePath.DATAPACKS);
        return allocatePregenDimensionId(
                () -> {
                    long rawSeed = InfinityMethods.getRandomSeed(world.random);
                    return InfinityMethods.longArithmeticEnabled()
                            ? (rawSeed & Long.MAX_VALUE)
                            : (rawSeed & Integer.MAX_VALUE);
                },
                candidate -> !isWorldRegistered(server, RegistryKey.of(RegistryKeys.WORLD, candidate))
                        && !Files.exists(datapacksDir.resolve(candidate.getPath())),
                64
        );
    }

    private static @Nullable Identifier allocatePregenDimensionId(LongSupplier seedSupplier, Predicate<Identifier> isAvailable, int maxAttempts) {
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            long seed = seedSupplier.getAsLong() & Long.MAX_VALUE;
            Identifier candidate = InfinityMethods.getId("pregen_" + seed);
            if (isAvailable.test(candidate)) {
                return candidate;
            }
        }
        InfinityMod.LOGGER.warn("Failed to allocate unique pregen dimension id after {} attempts", maxAttempts);
        return null;
    }

    private static boolean isWorldRegistered(MinecraftServer server, RegistryKey<World> key) {
        return server.getWorld(key) != null || ((MinecraftServerAccess) server).infinity$hasToAdd(key);
    }

    private static boolean registerCustomDimension(Identifier id, Path root, Runnable addWorldAction, BooleanSupplier isRegisteredCheck) {
        try {
            addWorldAction.run();
            return true;
        } catch (Exception e) {
            if (isRegisteredCheck.getAsBoolean()) {
                InfinityMod.LOGGER.error(
                        "Custom dimension {} was already added to server before world load exception; keeping datapack directory {} and returning success",
                        id, root, e);
                return true;
            }
            InfinityMod.LOGGER.error("Failed to register custom dimension {}; cleaning up datapack directory {}", id, root, e);
            deleteDirectoryQuietly(root);
            return false;
        }
    }

    private static void moveDirectoryAtomically(Path source, Path target) throws IOException {
        if (Files.exists(target)) {
            throw new FileAlreadyExistsException(target.toString());
        }
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target);
        }
    }

    private static void deleteDirectoryQuietly(Path dir) {
        if (!Files.exists(dir)) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            InfinityMod.LOGGER.warn("Failed to clean up datapack directory {}: {}", dir, e.getMessage());
        }
    }

    private static @Nullable JsonObject parseJsonObject(@Nullable String json, String label, @Nullable Identifier id) {
        if (json == null || json.isBlank()) {
            InfinityMod.LOGGER.warn("Empty {} JSON for dimension {}", label, id);
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                InfinityMod.LOGGER.warn("Expected {} JSON object for dimension {}", label, id);
                return null;
            }
            return parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            InfinityMod.LOGGER.warn("Malformed {} JSON for dimension {}: {}", label, id, e.getMessage());
            return null;
        }
    }

    private static @Nullable NbtCompound validateOptionsJson(JsonObject optionsData, String optionsText, Identifier id) {
        if (containsJsonNull(optionsData)) {
            InfinityMod.LOGGER.warn("Custom dimension {} options JSON must not contain null values", id);
            return null;
        }
        try {
            NbtCompound optionsNbt = StringNbtReader.parse(optionsText);
            if (optionsNbt.contains("solar_texture", NbtElement.STRING_TYPE)
                    && Identifier.tryParse(optionsNbt.getString("solar_texture")) == null) {
                InfinityMod.LOGGER.warn("Invalid solar_texture in options for dimension {}", id);
                return null;
            }
            if (optionsNbt.contains("moons", NbtElement.LIST_TYPE)) {
                NbtList moons = optionsNbt.getList("moons", NbtElement.COMPOUND_TYPE);
                for (int i = 0; i < moons.size(); i++) {
                    NbtCompound moon = moons.getCompound(i);
                    if (moon.contains("lunar_texture", NbtElement.STRING_TYPE)
                            && Identifier.tryParse(moon.getString("lunar_texture")) == null) {
                        InfinityMod.LOGGER.warn("Invalid lunar_texture in options for dimension {}", id);
                        return null;
                    }
                }
            }
            if (optionsNbt.contains("portal_color", NbtElement.COMPOUND_TYPE)) {
                NbtCompound portalColor = optionsNbt.getCompound("portal_color");
                if ("checker".equals(portalColor.getString("type"))
                        && portalColor.getList("values", NbtElement.INT_TYPE).isEmpty()) {
                    InfinityMod.LOGGER.warn("Empty checker portal_color values in options for dimension {}", id);
                    return null;
                }
            }
            new InfinityOptions(optionsNbt);
            return optionsNbt;
        } catch (CommandSyntaxException | RuntimeException e) {
            InfinityMod.LOGGER.warn("Invalid options JSON for dimension {}: {}", id, e.getMessage());
            return null;
        }
    }

    private static boolean containsJsonNull(JsonElement element) {
        if (element.isJsonNull()) return true;
        if (element.isJsonObject()) {
            for (var entry : element.getAsJsonObject().entrySet()) {
                if (containsJsonNull(entry.getValue())) return true;
            }
        } else if (element.isJsonArray()) {
            for (JsonElement item : element.getAsJsonArray()) {
                if (containsJsonNull(item)) return true;
            }
        }
        return false;
    }

    private static String buildPackMcmetaJson(Identifier id) {
        JsonObject metadata = new JsonObject();
        metadata.addProperty("pack_format", 15);
        metadata.addProperty("description", "Dimension " + id);
        JsonObject pack = new JsonObject();
        pack.add("pack", metadata);
        return pack.toString();
    }

    /**
     * Create and send S2C packets necessary for the client to process a freshly added dimension.
     */
    static void sendNewWorld(ServerPlayerEntity player, Identifier id, RandomDimension d) {
        PlatformMethods.sendToPlayer(player, ModPayloads.WORLD_ADD, buildPacket(id, d));
    }

    /* Create and send S2C packets necessary for the client to process a freshly added dimension. */
    static PacketByteBuf buildPacket(Identifier id, RandomDimension d) {
        PacketByteBuf buf = PlatformMethods.createPacketByteBufs();
        buf.writeIdentifier(id);
        buf.writeNbt(d.type != null ? d.type.data : new NbtCompound());
        buf.writeInt(d.random_biomes.size());
        d.random_biomes.forEach(b -> {
            buf.writeIdentifier(InfinityMethods.getId(b.name));
            buf.writeNbt(b.data);
        });
        return buf;
    }

    /**
     * Jingle signaling if the portal is usable or not.
     */
    static void runAfterEffects(ServerWorld world, BlockPos pos, boolean dimensionIsNew, boolean portalWorks) {
        if (!portalWorks) playSound(world, pos, ModSounds.BACKPORT_VAULT_EVENT);
        else {
            if (dimensionIsNew) playSound(world, pos, ModSounds.BACKPORT_VAULT_EVENT);
            playSound(world, pos, SoundEvents.BLOCK_BEACON_ACTIVATE);
        }
    }

    static void playSound(ServerWorld world, BlockPos pos, SoundEvent soundEvent) {
        world.playSound(null, pos, soundEvent, SoundCategory.BLOCKS, 1f, 1f);
    }

    record PortalModifier(Consumer<InfinityPortalBlockEntity> modifier) implements BiConsumer<World, BlockPos> {
        @Override
        public void accept(World world, BlockPos pos) {
            if (world.getBlockEntity(pos) instanceof InfinityPortalBlockEntity npbe) modifier.accept(npbe);
        }
    }

    record PortalModifierUnion(List<Consumer<BlockPos>> setuppers, List<Consumer<InfinityPortalBlockEntity>> modifiers)
            implements BiConsumer<World, BlockPos> {
        public PortalModifierUnion() {
            this(new ArrayList<>(), new ArrayList<>());
        }

        PortalModifierUnion addSetupper(Consumer<BlockPos> setupper) {
            setuppers.add(setupper);
            return this;
        }

        public PortalModifierUnion addModifier(Consumer<InfinityPortalBlockEntity> modifier) {
            modifiers.add(modifier);
            return this;
        }

        @Override
        public void accept(World world, BlockPos pos) {
            setuppers.forEach(setupper -> setupper.accept(pos));
            BlockEntity blockEntity = world.getBlockEntity(pos);
            if (blockEntity instanceof InfinityPortalBlockEntity npbe)
                modifiers.forEach(modifier -> modifier.accept(npbe));
        }
    }

    static boolean convertReturnPortal(ServerWorld destination, MinecraftServer server, RegistryKey<World> registryKey, TeleportTarget teleportTarget) {
        boolean bl = false;
        if (RandomProvider.rule("returnPortalsEnabled") &&
                (registryKey.getValue().getNamespace().equals(InfinityMod.MOD_ID))) {
            BlockPos pos = BlockPos.ofFloored(teleportTarget.position);
            for (BlockPos pos2 : new BlockPos[]{pos, pos.add(1, 0, 0), pos.add(0, 0, 1),
                    pos.add(-1, 0, 0), pos.add(0, 0, -1)})
                if (destination.getBlockState(pos2).isOf(Blocks.NETHER_PORTAL)) {
                    bl = true;
                    Identifier dimensionName = registryKey.getValue();
                    PortalCreator.modifyPortalRecursive(destination, pos2, dimensionName, true);
                    break;
                }
        }
        return bl;
    }

    static void recordIdTranslation(MinecraftServer server, Identifier id, String value) {
        value = value.replaceAll("\n", "/n");
        Path dir = server.getSavePath(WorldSavePath.DATAPACKS).resolve("infinity");
        String filename = "translation_tables.json";
        NbtCompound comp = CommonIO.read(dir.resolve(filename));
        String key = id.getPath();
        if (comp.contains(key)) {
            NbtList l;
            if (comp.contains(key, NbtElement.STRING_TYPE)) {
                l = new NbtList();
                l.add(comp.get(key));
            } else l = comp.getList(key, NbtElement.STRING_TYPE);
            l.add(NbtString.of(value));
            comp.remove(key);
            comp.put(key, l);
        } else comp.putString(key, value);
        CommonIO.write(comp, dir, filename);
    }
}
