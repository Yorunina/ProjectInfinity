package net.lerariemann.infinity.world;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.structure.StructureTemplate;
import net.minecraft.structure.StructureTemplate.PalettedBlockInfoList;
import net.minecraft.structure.StructureTemplate.StructureBlockInfo;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3i;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

public final class PlannerIndexTest {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    public static void run() {
        var sequence = new ArrayList<PlannerTemplate>();
        for (int i = 0; i < 98; i++) {
            var json = JsonParser.parseString("""
                    {"path":"test:s%d","anchor":"region","offset":[%d,0,%d],
                     "profile":{"sequence":"halo/%d"}}
                    """.formatted(i, i / 14 * 16, i / 2 % 7 * 16, i));
            sequence.add(PlannerTemplate.CODEC.parse(JsonOps.INSTANCE, json).result().orElseThrow());
        }
        var index = new PlannerIndex(sequence, 16, t -> new Vec3i(16, 40, 16));
        int[] count = {0};
        index.forChunk(new ChunkPos(-10, 6), (hit, x, z) -> {
            check(x == -16 && z == 0 && hit.choices().equals(List.of(sequence.get(0))));
            check(hit.parts().equals(sequence.subList(96, 98)));
            count[0]++;
        });
        index.forChunk(new ChunkPos(7, 1), (hit, x, z) -> { throw new AssertionError(); });
        check(count[0] == 1);
        var large = PlannerTemplate.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("""
                {"path":"test:whole","anchor":"region","offset":[-17,0,512],
                 "profile":{"extent":[112,89,112],"keep_fluids":false}}
                """)).result().orElseThrow();
        check(!large.profile().keepFluids());
        var whole = new PlannerIndex(List.of(large), 16, t -> { throw new AssertionError(); });
        whole.forChunk(new ChunkPos(-2, 32), (hit, x, z) -> {
            check(x == 0 && z == 0 && hit.parts().equals(List.of(large)));
            count[0]++;
        });
        check(count[0] == 2);
        var loads = new AtomicInteger();
        var runtime = new PlannerChunkGenerator.RuntimeIndex(null, id -> {
            loads.incrementAndGet();
            return Optional.of(new StructureTemplate());
        });
        var results = IntStream.range(0, 49).parallel().mapToObj(i -> runtime.template(large)).toList();
        check(loads.get() == 1 && results.stream().allMatch(t -> t.orElseThrow() == results.get(0).orElseThrow()));
        var fresh = new PlannerChunkGenerator.RuntimeIndex(null, id -> Optional.of(new StructureTemplate()));
        check(fresh.template(large).orElseThrow() != results.get(0).orElseThrow());
        System.out.println("49 parallel requests, template loads: " + loads.get());
        var nbt = new NbtCompound();
        nbt.putString("id", "minecraft:chest");
        var blocks = List.of(new StructureBlockInfo(BlockPos.ORIGIN, Blocks.AIR.getDefaultState(), null),
                new StructureBlockInfo(new BlockPos(1, 2, 3), Blocks.CHEST.getDefaultState(), nbt),
                new StructureBlockInfo(new BlockPos(32, 4, 23), Blocks.STONE.getDefaultState(), null));
        var palette = new PalettedBlockInfoList(blocks);
        var origin = new BlockPos(-17, 64, 15);
        for (var mirror : BlockMirror.values()) for (var rotation : BlockRotation.values()) {
            var cache = new ChunkSlices();
            for (var block : blocks) {
                var cell = new ChunkPos(StructureTemplate.transformAround(block.pos(), mirror, rotation, BlockPos.ORIGIN).add(origin));
                var slices = IntStream.range(0, 16).parallel().mapToObj(i -> cache.placement(origin, cell)
                        .setMirror(mirror).setRotation(rotation).getRandomBlockInfos(List.of(palette), origin)).toList();
                check(slices.stream().allMatch(s -> s == slices.get(0)));
                var expected = blocks.stream().filter(b -> new ChunkPos(StructureTemplate.transformAround(
                        b.pos(), mirror, rotation, BlockPos.ORIGIN).add(origin)).equals(cell)).toList();
                check(expected.equals(slices.get(0).getAll()));
            }
        }
        System.out.println("Planner index: 98 parts -> 2 hits, empty cell -> 0; transformed palettes passed");
    }
}
