package net.lerariemann.infinity.dimensions.features;

import net.lerariemann.infinity.dimensions.RandomFeaturesList;
import net.minecraft.nbt.NbtCompound;

import java.util.Arrays;

public class RandomFungus extends RandomisedFeature {
    NbtCompound mainsurfaceblock;

    public RandomFungus(RandomFeaturesList parent) {
        super(parent, "fungus");
        id = "huge_fungus";
        mainsurfaceblock = parent.surface_block;
        save_with_placement();
    }

    void placement() {
        NbtCompound predicate = matchingBlocks(mainsurfaceblock.getString("Name"));
        predicate.put("offset", offsetToNbt(Arrays.asList(0, -1, 0)));
        addBlockPredicateFilter(predicate);
    }

    NbtCompound feature() {
        NbtCompound config = new NbtCompound();
        addRandomBlock(config, "hat_state", "full_blocks_worldgen");
        addRandomBlock(config, "decor_state", "blocks_features");
        addRandomBlock(config, "stem_state", "full_blocks_worldgen");
        NbtCompound replaceableBlocks = new NbtCompound();
        replaceableBlocks.putString("type", "minecraft:matching_block_tag");
        replaceableBlocks.putString("tag", PROVIDER.randomName(random, "tags"));
        config.put("replaceable_blocks", replaceableBlocks);
        config.put("valid_base_block", mainsurfaceblock);
        return feature(config);
    }
}
