# Planned world-generation framework

`infinity:planned` is the reusable structure-driven chunk generator for dimensions that need deterministic macro planning instead of one random template per chunk.

## Configuration

The old `structure_paths` and `weights` fields remain supported. New dimensions should use `templates`:

```json
{
  "type": "infinity:planned",
  "biome_source": { "type": "minecraft:fixed", "biome": "minecraft:plains" },
  "region_size": 8,
  "salt": 370037,
  "placement_y": 64,
  "minimum_y": 0,
  "world_height": 256,
  "templates": [
    {
      "path": "example:rooms/plain",
      "role": "room",
      "anchor": "chunk",
      "size_x": 1,
      "size_z": 1,
      "stage": "carve",
      "weight": 8,
      "family": "main"
    },
    {
      "path": "example:rooms/east_west",
      "role": "east_west",
      "anchor": "chunk",
      "size_x": 1,
      "size_z": 1,
      "stage": "carve",
      "weight": 1,
      "family": "main"
    },
    {
      "path": "example:landmarks/hall",
      "role": "landmark",
      "anchor": "region",
      "size_x": 4,
      "size_z": 3,
      "offset": [0, 0, 0],
      "rotation": "clockwise_90",
      "mirror": "none",
      "stage": "features",
      "layer": 2,
      "chance": 0.25,
      "family": "landmarks"
    }
  ]
}
```

A template supports:

- `role`: `room`, `east_west`, `north_south`, `crossroad`, or `landmark`.
- `anchor`: `chunk` for a tiled site, or `region` for one site per macro region.
- `size_x`/`size_z`: ownership footprint in chunks. Negative coordinates use floor division, so all chunks in a footprint resolve to the same owner.
- `offset`: `[x, y, z]` block offset from the anchor.
- `rotation` and `mirror`: vanilla structure-template transforms.
- `stage`: `carve`, `surface`, or `features`.
- `layer`: order inside the same generation stage; higher layers are placed later.
- `family`: templates in the same family, anchor type, footprint, and stage form one selection group. Use different families for independent overlays such as landmarks or decoration.
- `profile.biomes`: optional biome IDs that restrict this template to the matching biome at the planned anchor. This preserves dimension-specific room pools without cloning the generator.
- `profile.sequence`: optional `group/index` value. Index `0` is selected once; all templates in the same sequence group are then placed at their own offsets, which supports deterministic multi-part corridors and descents.
- `profile.extent`: optional exact unrotated NBT size `[x, y, z]` in blocks. With this hint only a selected template is loaded. Without it the first query of the stage reads the template size from the vanilla manager. Regenerate the hint after resizing. This is not the ownership grid.
- `profile.keep_fluids`: defaults to `true` for existing templates. Use `false` for self-contained pools with explicit water and dry stairs. It prevents vanilla from bringing old water into the new stairs; it does not drain positions omitted from the NBT.
- `ignore_air`: defaults to `true`, preserving blocks already written by lower layers.
- `place_entities`: defaults to `false`; enable only when the structure's entities are intended to be generated with the sliced template.
- `chance`: deterministic placement probability from `0.0` to `1.0`.

## Planning and placement rules

`MacroChunkPlanner` derives all decisions from the world seed, salt, macro coordinates, and chunk coordinates. It exposes both a stable `regionVariant` and a local `variant`. Macro boundaries provide continuous east-west and north-south route signals, with a deterministic crossroad at their intersection.

The generator resolves a site before writing blocks:

1. Each stage builds a repeating spatial index once. The period is `region_size` for region anchors, `size_x`/`size_z` for tiled anchors. The index maps a chunk to the owners whose transformed footprints touch it, including non-aligned offsets and negative coordinates.
2. Selection still uses the entire choice pool at the owner, not just the variants that touch the current chunk. For sequences the root governs all parts. Only intersecting parts become sites, ordered by layer and anchor coordinates.
3. Each generator loads a path once per server resource manager, including concurrent requests. The first placement groups the selected palette's original block records by chunk, using the local origin as pivot. Cache keys include palette, rotation, mirror and alignment inside a chunk, never absolute world coordinates.
4. Vanilla processes only the selected block list and still applies transforms, processors, block entity data and the chunk bounding box. Entity placement follows the vanilla entity path, not the block index. Resource reload replaces the cache on the next generation request. Changing a dimension definition requires a new world or appropriate migration; existing chunks are not rewritten.

Template generation is currently driven through the normal generator stages. `features` runs after the base generator feature pass; this keeps a dimension profile reusable without making every dimension implement a custom generator.

## Whole-building example

With `region_size: 16` and `placement_y: 64`, this entry reads one structure, placing its base at Y=43. Keep the NBT sparse outside the volume to be replaced. Include explicit air where lower layers must be cleared.

```json
{
  "path": "sublimity:meridian/halo", "family": "halo", "role": "landmark",
  "anchor": "region", "size_x": 7, "size_z": 7, "offset": [0, -21, 0],
  "stage": "features", "layer": 1, "ignore_air": false,
  "profile": {"extent": [112, 89, 112], "keep_fluids": false}
}
```

When merging existing templates, set generator-level `variant_count` to the old list length to preserve deterministic rolls (252 for the Crystal37 migration). Omitted or zero uses the template count as before. Old sequence and path-list configurations remain supported. Large structures still cost one full NBT decode on first use; the slice index stores references, not a second copy of every block. Very large or independently selected wings may still use separate templates.
