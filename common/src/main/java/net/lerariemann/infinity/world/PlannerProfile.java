package net.lerariemann.infinity.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.math.Vec3i;

import java.util.List;

public record PlannerProfile(List<String> biomes, String sequence, Vec3i extent, boolean keepFluids) {
    public static final PlannerProfile DEFAULT = new PlannerProfile(List.of(), "");
    public static final Codec<PlannerProfile> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.listOf().optionalFieldOf("biomes", List.of()).forGetter(PlannerProfile::biomes),
            Codec.STRING.optionalFieldOf("sequence", "").forGetter(PlannerProfile::sequence),
            Vec3i.CODEC.optionalFieldOf("extent", Vec3i.ZERO).forGetter(PlannerProfile::extent),
            Codec.BOOL.optionalFieldOf("keep_fluids", true).forGetter(PlannerProfile::keepFluids)
    ).apply(instance, PlannerProfile::new));

    public PlannerProfile {
        biomes = List.copyOf(biomes);
    }

    public PlannerProfile(List<String> biomes, String sequence) {
        this(biomes, sequence, Vec3i.ZERO, true);
    }

    public String sequenceGroup() {
        int separator = sequence.lastIndexOf('/');
        return separator > 0 ? sequence.substring(0, separator) : "";
    }

    public int sequenceIndex() {
        int separator = sequence.lastIndexOf('/');
        return separator > 0 ? Integer.parseInt(sequence.substring(separator + 1)) : -1;
    }
}
