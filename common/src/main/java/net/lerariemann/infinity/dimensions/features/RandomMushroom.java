package net.lerariemann.infinity.dimensions.features;

import net.lerariemann.infinity.dimensions.RandomFeaturesList;
import net.minecraft.nbt.NbtCompound;

import java.util.Arrays;

public class RandomMushroom extends RandomisedFeature {
    public RandomMushroom(RandomFeaturesList parent) {
        super(parent, "mushroom");
        id = random.nextBoolean() ? "infinity:random_flat_mushroom" : "infinity:random_round_mushroom";
        save_with_placement();
    }

    void placement() {
        NbtCompound predicate = matchingBlocks(parent.surface_block.getString("Name"));
        predicate.put("offset", offsetToNbt(Arrays.asList(0, -1, 0)));
        addBlockPredicateFilter(predicate);
    }

    NbtCompound feature() {
        NbtCompound config = new NbtCompound();
        addRandomBlockProvider(config, "cap_provider", "full_blocks_worldgen");
        addRandomBlockProvider(config, "stem_provider", "full_blocks_worldgen");
        config.put("valid_base_block", parent.surface_block);
        config.putInt("foliage_radius", random.nextBoolean() ? 2 : 1 + (int)Math.floor(random.nextExponential()*2));
        config.putInt("height", random.nextBoolean() ? 5 : random.nextInt(3, 7));
        return feature(config);
    }
}
