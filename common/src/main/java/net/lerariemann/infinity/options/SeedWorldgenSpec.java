package net.lerariemann.infinity.options;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

/** Canonical on-disk payload for opted-in custom dimensions. The seed never goes through SNBT. */
record SeedWorldgenSpec(long seed, boolean naturalOres, boolean dungeons, Set<Identifier> structures,
                       int density, @Nullable Identifier ore, int attempts, int size, boolean biomeFallback) {
    private static final Set<String> INPUT_KEYS = Set.of(
            "natural_ores", "dungeons", "structures", "density", "ore", "attempts", "size");

    static SeedWorldgenSpec create(JsonElement raw, long seed) {
        return parse(object(raw), seed, false);
    }

    static SeedWorldgenSpec read(JsonElement raw) {
        JsonObject data = object(raw);
        JsonElement seed = data.get("seed");
        if (seed == null || !seed.isJsonPrimitive() || !seed.getAsJsonPrimitive().isString()) {
            throw invalid("seed", "expected a persisted decimal long string");
        }
        try {
            return parse(data, Long.parseLong(seed.getAsString()), true);
        } catch (NumberFormatException e) {
            throw invalid("seed", "expected a persisted decimal long string");
        }
    }

    private static JsonObject object(JsonElement raw) {
        if (raw == null || !raw.isJsonObject()) throw invalid("", "expected an object");
        return raw.getAsJsonObject();
    }

    private static SeedWorldgenSpec parse(JsonObject data, long seed, boolean persisted) {
        for (String key : data.keySet()) {
            if (!INPUT_KEYS.contains(key) && !(persisted && (key.equals("seed") || key.equals("biome_fallback")))) {
                throw invalid(key, "unknown field");
            }
        }
        boolean naturalOres = flag(data, "natural_ores");
        boolean dungeons = flag(data, "dungeons");
        JsonElement structures = data.get("structures");
        if (structures == null || !structures.isJsonArray()) throw invalid("structures", "expected an array of structure IDs");
        Set<Identifier> ids = new HashSet<>();
        for (JsonElement element : structures.getAsJsonArray()) ids.add(id(element, "structures"));
        return new SeedWorldgenSpec(seed, naturalOres, dungeons, Set.copyOf(ids),
                integer(data, "density", 1, 3), data.has("ore") ? id(data.get("ore"), "ore") : null,
                integer(data, "attempts", 8, 32), integer(data, "size", 8, 32),
                !ids.isEmpty() && (!persisted || data.has("biome_fallback") && flag(data, "biome_fallback")));
    }

    JsonObject toJson() {
        JsonObject out = new JsonObject();
        out.addProperty("seed", Long.toString(seed));
        out.addProperty("natural_ores", naturalOres);
        out.addProperty("dungeons", dungeons);
        JsonArray ids = new JsonArray();
        structures.stream().sorted().forEach(id -> ids.add(id.toString()));
        out.add("structures", ids);
        if (biomeFallback) out.addProperty("biome_fallback", true);
        out.addProperty("density", density);
        if (ore != null) out.addProperty("ore", ore.toString());
        out.addProperty("attempts", attempts);
        out.addProperty("size", size);
        return out;
    }

    private static boolean flag(JsonObject data, String key) {
        JsonElement value = data.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw invalid(key, "expected a boolean");
        }
        return value.getAsBoolean();
    }

    private static int integer(JsonObject data, String key, int fallback, int max) {
        JsonElement value = data.get(key);
        if (value == null) return fallback;
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            try {
                int number = value.getAsBigDecimal().intValueExact();
                if (number >= 1 && number <= max) return number;
            } catch (ArithmeticException | NumberFormatException ignored) {
                // Report the field and its accepted range below.
            }
        }
        throw invalid(key, "expected an integer in 1.." + max);
    }

    private static Identifier id(JsonElement value, String key) {
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            String text = value.getAsString();
            Identifier id = Identifier.tryParse(text);
            if (id != null && !id.getPath().isEmpty() && !text.startsWith(":")) return id;
        }
        throw invalid(key, "expected a valid resource ID");
    }

    private static IllegalArgumentException invalid(String key, String message) {
        return new IllegalArgumentException("seed_worldgen" + (key.isEmpty() ? "" : "." + key) + ": " + message);
    }
}
