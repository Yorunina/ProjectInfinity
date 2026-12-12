package net.lerariemann.infinity.options;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.ChunkRandom;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.Heightmap;
import net.minecraft.world.chunk.Chunk;
import org.jetbrains.annotations.Nullable;

/** Bounded, chunk-local deposits, independent of the biome decoration RNG. */
public final class SeedFeatureOre {
    private static final long ORE_SALT = 0x4e0f495bfc52348aL;
    private static final int COVER_DEPTH = 4;
    private static final Direction[] DIRECTIONS = Direction.values();

    private SeedFeatureOre() {
    }

    public static void place(Chunk chunk, BlockState base, @Nullable BlockState ore, int attempts, int size, long seed) {
        if (ore == null || ore == base || base.isAir() || base.hasBlockEntity() || !base.getFluidState().isEmpty()
                || attempts <= 0 || size <= 0) return;

        int startX = chunk.getPos().getStartX();
        int startZ = chunk.getPos().getStartZ();
        int minY = chunk.getBottomY() + 1;
        ChunkRandom random = new ChunkRandom(Random.create(0L));
        random.setPopulationSeed(seed ^ ORE_SALT, startX, startZ);
        var cursor = new BlockPos.Mutable();
        var neighbor = new BlockPos.Mutable();
        var vein = new long[size];

        for (int attempt = 0; attempt < attempts; attempt++) {
            int offsetX = 1 + random.nextInt(14);
            int offsetZ = 1 + random.nextInt(14);
            // FEATURES already primed OCEAN_FLOOR from the carved terrain.
            int high = chunk.sampleHeightmap(Heightmap.Type.OCEAN_FLOOR, offsetX, offsetZ) - COVER_DEPTH;
            if (high < minY) continue;
            int x = startX + offsetX;
            int z = startZ + offsetZ;

            // Try the whole height first; a bounded surface-relative fallback hits suspended terrain.
            if (!replace(chunk, base, ore, cursor.set(x, random.nextBetween(minY, high), z), neighbor)
                    && !replace(chunk, base, ore, cursor.set(x, random.nextBetween(Math.max(minY, high - 20), high), z), neighbor)
                    && !replace(chunk, base, ore, cursor.set(x, random.nextBetween(Math.max(minY, high - 6), high), z), neighbor)) {
                continue;
            }

            vein[0] = cursor.asLong();
            int placed = 1;
            // Extend only from a successful placement, preserving a connected deposit and a strict size cap.
            for (int probe = 0; probe < size * 4 && placed < size; probe++) {
                cursor.set(vein[random.nextInt(placed)]).move(DIRECTIONS[random.nextInt(DIRECTIONS.length)]);
                int localX = cursor.getX() - startX;
                int localZ = cursor.getZ() - startZ;
                if (localX < 1 || localX > 14 || localZ < 1 || localZ > 14 || cursor.getY() < minY
                        || cursor.getY() > chunk.sampleHeightmap(Heightmap.Type.OCEAN_FLOOR, localX, localZ) - COVER_DEPTH) {
                    continue;
                }
                if (replace(chunk, base, ore, cursor, neighbor)) vein[placed++] = cursor.asLong();
            }
        }
    }

    private static boolean replace(Chunk chunk, BlockState base, BlockState ore, BlockPos pos, BlockPos.Mutable neighbor) {
        if (chunk.getBlockState(pos) != base) return false;
        for (Direction direction : DIRECTIONS) {
            BlockState adjacent = chunk.getBlockState(neighbor.set(pos, direction));
            if (adjacent.isAir() || !adjacent.getFluidState().isEmpty()) return false;
        }
        // Both reads and writes stay inside this chunk, independent of neighbors' feature status.
        chunk.setBlockState(pos, ore, false);
        return true;
    }
}
