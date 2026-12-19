package net.lerariemann.infinity.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.Vec3i;

public record PlannerTemplate(String path, Role role, int weight, Anchor anchor,
                              int sizeX, int sizeZ, Vec3i offset,
                              BlockRotation rotation, BlockMirror mirror, String family, PlannerProfile profile, Stage stage,
                              int layer, boolean ignoreAir, boolean placeEntities, double chance) {
    public static final Codec<PlannerTemplate> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("path").forGetter(PlannerTemplate::path),
            Role.CODEC.optionalFieldOf("role", Role.ROOM).forGetter(PlannerTemplate::role),
            Codec.INT.optionalFieldOf("weight", 1).forGetter(PlannerTemplate::weight),
            Anchor.CODEC.optionalFieldOf("anchor", Anchor.CHUNK).forGetter(PlannerTemplate::anchor),
            Codec.INT.optionalFieldOf("size_x", 1).forGetter(PlannerTemplate::sizeX),
            Codec.INT.optionalFieldOf("size_z", 1).forGetter(PlannerTemplate::sizeZ),
            Vec3i.CODEC.optionalFieldOf("offset", Vec3i.ZERO).forGetter(PlannerTemplate::offset),
            BlockRotation.CODEC.optionalFieldOf("rotation", BlockRotation.NONE).forGetter(PlannerTemplate::rotation),
            BlockMirror.CODEC.optionalFieldOf("mirror", BlockMirror.NONE).forGetter(PlannerTemplate::mirror),
            Codec.STRING.optionalFieldOf("family", "main").forGetter(PlannerTemplate::family),
            PlannerProfile.CODEC.optionalFieldOf("profile", PlannerProfile.DEFAULT).forGetter(PlannerTemplate::profile),
            Stage.CODEC.optionalFieldOf("stage", Stage.CARVE).forGetter(PlannerTemplate::stage),
            Codec.INT.optionalFieldOf("layer", 0).forGetter(PlannerTemplate::layer),
            Codec.BOOL.optionalFieldOf("ignore_air", true).forGetter(PlannerTemplate::ignoreAir),
            Codec.BOOL.optionalFieldOf("place_entities", false).forGetter(PlannerTemplate::placeEntities),
            Codec.DOUBLE.optionalFieldOf("chance", 1.0).forGetter(PlannerTemplate::chance)
    ).apply(instance, PlannerTemplate::new));

    public PlannerTemplate {
        if (weight < 0 || sizeX < 1 || sizeZ < 1 || chance < 0.0 || chance > 1.0) {
            throw new IllegalArgumentException("Invalid planner template");
        }
    }

    public int offsetX() {
        return offset.getX();
    }

    public int offsetY() {
        return offset.getY();
    }

    public int offsetZ() {
        return offset.getZ();
    }

    public enum Role {
        ROOM("room"), EAST_WEST("east_west"), NORTH_SOUTH("north_south"), CROSSROAD("crossroad"), LANDMARK("landmark");

        public static final Codec<Role> CODEC = Codec.STRING.xmap(Role::fromId, Role::id);

        private final String id;

        Role(String id) {
            this.id = id;
        }

        private String id() {
            return id;
        }

        private static Role fromId(String id) {
            for (Role role : values()) {
                if (role.id.equals(id)) {
                    return role;
                }
            }
            throw new IllegalArgumentException("Unknown planner role: " + id);
        }
    }

    public enum Anchor {
        CHUNK("chunk"), REGION("region");

        public static final Codec<Anchor> CODEC = Codec.STRING.xmap(Anchor::fromId, Anchor::id);

        private final String id;

        Anchor(String id) {
            this.id = id;
        }

        private String id() {
            return id;
        }

        private static Anchor fromId(String id) {
            for (Anchor anchor : values()) {
                if (anchor.id.equals(id)) {
                    return anchor;
                }
            }
            throw new IllegalArgumentException("Unknown planner anchor: " + id);
        }
    }

    public enum Stage {
        CARVE("carve"), SURFACE("surface"), FEATURES("features");

        public static final Codec<Stage> CODEC = Codec.STRING.xmap(Stage::fromId, Stage::id);

        private final String id;

        Stage(String id) {
            this.id = id;
        }

        private String id() {
            return id;
        }

        private static Stage fromId(String id) {
            for (Stage stage : values()) {
                if (stage.id.equals(id)) {
                    return stage;
                }
            }
            throw new IllegalArgumentException("Unknown planner stage: " + id);
        }
    }
}
