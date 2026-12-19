package net.lerariemann.infinity.world;

public final class MacroChunkPlanner {
    public record Plan(int macroX, int macroZ, int localX, int localZ,
                       boolean eastWest, boolean northSouth, int regionVariant, int variant) {
        public boolean crossroad() {
            return eastWest && northSouth;
        }
    }

    private final int regionSize;
    private final int variantCount;
    private final long salt;

    public MacroChunkPlanner(int regionSize, int variantCount, long salt) {
        if (regionSize < 2 || variantCount < 1) {
            throw new IllegalArgumentException();
        }
        this.regionSize = regionSize;
        this.variantCount = variantCount;
        this.salt = salt;
    }

    public Plan plan(int chunkX, int chunkZ, long seed) {
        int macroX = Math.floorDiv(chunkX, regionSize);
        int macroZ = Math.floorDiv(chunkZ, regionSize);
        int localX = Math.floorMod(chunkX, regionSize);
        int localZ = Math.floorMod(chunkZ, regionSize);
        long regionHash = mix(seed ^ salt, macroX, macroZ);
        long localHash = mix(regionHash ^ 0x9e3779b97f4a7c15L, chunkX, chunkZ);
        return new Plan(macroX, macroZ, localX, localZ,
                localZ == 0, localX == 0,
                Math.floorMod(regionHash, variantCount), Math.floorMod(localHash, variantCount));
    }

    public int regionSize() {
        return regionSize;
    }

    private static long mix(long seed, int x, int z) {
        long value = seed + x * 341873128712L + z * 132897987541L;
        value = (value ^ (value >>> 30)) * 0xbf58476d1ce4e5b9L;
        value = (value ^ (value >>> 27)) * 0x94d049bb133111ebL;
        return value ^ (value >>> 31);
    }
}
