package net.lerariemann.infinity.world;

import net.minecraft.structure.StructurePlacementData;
import net.minecraft.structure.StructureTemplate;
import net.minecraft.structure.StructureTemplate.PalettedBlockInfoList;
import net.minecraft.structure.StructureTemplate.StructureBlockInfo;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class ChunkSlices {
    private record Key(PalettedBlockInfoList palette, BlockMirror mirror, BlockRotation rotation, int x, int z) {}

    private static final PalettedBlockInfoList EMPTY = new PalettedBlockInfoList(List.of());
    private final Map<Key, Map<Long, PalettedBlockInfoList>> cache = new ConcurrentHashMap<>();

    StructurePlacementData placement(BlockPos origin, ChunkPos chunk) {
        return new StructurePlacementData() {
            @Override
            public PalettedBlockInfoList getRandomBlockInfos(List<PalettedBlockInfoList> palettes, BlockPos pos) {
                var palette = super.getRandomBlockInfos(palettes, pos);
                var key = new Key(palette, getMirror(), getRotation(), origin.getX() & 15, origin.getZ() & 15);
                long cell = ChunkPos.toLong(chunk.x - (origin.getX() >> 4), chunk.z - (origin.getZ() >> 4));
                return cache.computeIfAbsent(key, ChunkSlices::split).getOrDefault(cell, EMPTY);
            }
        };
    }

    private static Map<Long, PalettedBlockInfoList> split(Key key) {
        Map<Long, List<StructureBlockInfo>> cells = new HashMap<>();
        for (var info : key.palette().getAll()) {
            var p = StructureTemplate.transformAround(info.pos(), key.mirror(), key.rotation(), BlockPos.ORIGIN);
            long cell = ChunkPos.toLong((p.getX() + key.x()) >> 4, (p.getZ() + key.z()) >> 4);
            cells.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(info);
        }
        Map<Long, PalettedBlockInfoList> result = new HashMap<>();
        cells.forEach((cell, blocks) -> result.put(cell, new PalettedBlockInfoList(blocks)));
        return result;
    }
}
