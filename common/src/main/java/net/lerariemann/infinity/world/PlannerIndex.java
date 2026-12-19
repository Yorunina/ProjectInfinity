package net.lerariemann.infinity.world;

import net.minecraft.structure.StructureTemplate;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3i;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

final class PlannerIndex {
    private record Group(String family, String sequence, PlannerTemplate.Anchor anchor, int width, int depth) {}
    private record Grid(int x, int z) {}
    record Hit(ChunkPos offset, List<PlannerTemplate> choices, List<PlannerTemplate> parts, boolean sequence) {}
    interface Visitor {
        void accept(Hit hit, int x, int z);
    }

    private final Map<Grid, Map<Long, List<Hit>>> grids = new LinkedHashMap<>();

    PlannerIndex(List<PlannerTemplate> templates, int regionSize, Function<PlannerTemplate, Vec3i> sizeOf) {
        Map<Group, List<PlannerTemplate>> groups = new LinkedHashMap<>();
        for (var t : templates) {
            var key = new Group(t.family(), t.profile().sequenceGroup(), t.anchor(), t.sizeX(), t.sizeZ());
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(t);
        }
        groups.forEach((group, members) -> {
            Grid grid = group.anchor() == PlannerTemplate.Anchor.REGION
                    ? new Grid(regionSize, regionSize) : new Grid(group.width(), group.depth());
            var cells = grids.computeIfAbsent(grid, ignored -> new HashMap<>());
            boolean sequence = !group.sequence().isEmpty();
            var choices = sequence ? members.stream().filter(t -> t.profile().sequenceIndex() == 0).toList() : members;
            Map<ChunkPos, List<PlannerTemplate>> parts = new LinkedHashMap<>();
            for (var t : members) {
                Vec3i size = t.profile().extent();
                if (size.equals(Vec3i.ZERO)) size = sizeOf.apply(t);
                if (size.getX() < 1 || size.getZ() < 1) continue;
                var end = StructureTemplate.transformAround(new BlockPos(size.getX() - 1, 0, size.getZ() - 1),
                        t.mirror(), t.rotation(), BlockPos.ORIGIN);
                int x0 = t.offsetX() >> 4, x1 = (t.offsetX() + end.getX()) >> 4;
                int z0 = t.offsetZ() >> 4, z1 = (t.offsetZ() + end.getZ()) >> 4;
                for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) {
                    for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++) {
                        parts.computeIfAbsent(new ChunkPos(x, z), ignored -> new ArrayList<>()).add(t);
                    }
                }
            }
            parts.forEach((offset, local) -> {
                long slot = ChunkPos.toLong(Math.floorMod(offset.x, grid.x), Math.floorMod(offset.z, grid.z));
                cells.computeIfAbsent(slot, ignored -> new ArrayList<>()).add(new Hit(offset, choices, local, sequence));
            });
        });
    }

    void forChunk(ChunkPos current, Visitor visitor) {
        grids.forEach((grid, cells) -> {
            long slot = ChunkPos.toLong(Math.floorMod(current.x, grid.x), Math.floorMod(current.z, grid.z));
            for (var hit : cells.getOrDefault(slot, List.of())) {
                visitor.accept(hit, current.x - hit.offset.x, current.z - hit.offset.z);
            }
        });
    }
}
