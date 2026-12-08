"""Generate the P9 planet surface pool from the vanilla game data.

Usage: python scripts/art/generate_planet_surfaces.py <minecraft-common jar>

Writes, under src/main/resources/data/nullspace:
  worldgen/biome/planet/<type>_<biome>.json   NullSpace copies of vanilla biomes. Vanilla
                                               structures only spawn in vanilla biomes, so
                                               planets get no villages or temples.
  worldgen/material_rule/planet/<type>.json   Surface blocks for each planet type.
  worldgen/noise_settings/planet_<type>.json  Vanilla overworld terrain with that type's sea
                                               level, fluid and surface blocks.
  worldgen/feature/signature/<ore>.json       Signature ores: a vanilla ore vein grown by the
  worldgen/placed_feature/signature/<ore>.json planet's difficulty score (SignatureOreFeature.java).
  dimension/surface_<type>_<slot>.json        The pool slots, plus Sol's Luna and Ares.

It also copies those dimensions into the game-test world preset
(src/gametest/resources/.../flat_all_dimensions.json), which lists every dimension explicitly.

The pool sizes must match GalaxyPlan.SURFACE_POOL; a unit test checks the files.
"""

import json
import os
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from generate_alien_plants import placed_features  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "src", "main", "resources", "data", "nullspace")

# type: (pool size, breathable, sea level, fluid, biomes as (vanilla id, share of temperature range))
TYPES = {
    "desert": (4, False, -63, "minecraft:water",
               [("desert", 4), ("badlands", 2), ("eroded_badlands", 1), ("wooded_badlands", 1)]),
    # Frozen seas: packed ice fills everything below sea level and never melts.
    "ice": (4, False, 63, "minecraft:packed_ice",
            [("ice_spikes", 2), ("frozen_peaks", 2), ("snowy_slopes", 2), ("frozen_ocean", 1)]),
    "lava": (3, False, 40, "minecraft:lava", [("basalt_deltas", 1), ("soul_sand_valley", 1)]),
    "ocean": (3, True, 96, "minecraft:water",
              [("deep_ocean", 5), ("warm_ocean", 3), ("mushroom_fields", 1)]),
    # A low sea keeps the jungle world mostly land.
    "jungle": (2, True, 46, "minecraft:water", [("jungle", 2), ("bamboo_jungle", 1), ("swamp", 1)]),
    "barren": (6, False, -63, "minecraft:water", [("stony_peaks", 1), ("stony_shore", 1)]),
    # A wet, rotten world: swamp and mangrove terrain with every plant gone, murky water, dripstone below.
    "toxic": (1, False, 60, "minecraft:water", [("swamp", 1), ("mangrove_swamp", 1)]),
}

# Each type's signature ores (docs/design/planet-resources.md): the vanilla placed ores whose veins grow with the planet's score. Names a
# type's biomes do not list are ignored.
SIGNATURE = {
    "desert": ["ore_gold", "ore_gold_lower", "ore_gold_extra", "ore_copper", "ore_copper_large"],
    "ice": ["ore_diamond", "ore_diamond_medium", "ore_diamond_large", "ore_diamond_buried", "ore_lapis", "ore_lapis_buried"],
    "lava": ["ore_debris_small", "ore_ancient_debris_large", "ore_quartz_deltas", "ore_quartz_nether", "ore_gold_deltas", "ore_gold_nether",
             "ore_gold", "ore_gold_lower"],
    "ocean": ["ore_copper", "ore_copper_large"],
    "jungle": ["ore_iron_upper", "ore_iron_middle", "ore_iron_small"],
    "barren": ["ore_redstone", "ore_redstone_lower", "ore_emerald"],
    # Toxic's dripstone caves already carry vanilla's sixteen large copper veins a chunk, so only its ordinary copper grows.
    "toxic": ["ore_copper", "ore_lapis", "ore_lapis_buried"],
}

# Words in a feature's name that make it a plant, removed from every step of an airless world (the vegetal step is cleared outright).
PLANT_WORDS = ["roots", "fungus", "fungi", "vines", "sprouts", "mushroom", "lichen", "flower", "grass", "tree", "bamboo", "cactus", "cane",
               "pumpkin", "melon", "berr", "bush", "kelp", "seagrass", "pickle", "lily", "moss", "spore", "azalea", "dripleaf", "firefly",
               "leaf_litter", "cocoa"]

# The jungle's shore: dry ground below this height (its sea is at 46), two blocks above the water, is sand.
JUNGLE_SHORE = 48

# Cave biomes under a type's surface: (vanilla biome, depth range). Toxic has dripstone caves below its swamps, as vanilla places them.
CAVES = {"toxic": [("dripstone_caves", [0.2, 0.9])]}

TOXIC_SKY = "#3d4426"
TOXIC_FOG = "#5a6236"
TOXIC_WATER = "#4f5a2a"

# Sol's fixed surfaces use the same terrain as their type.
FIXED = {"sol_luna": "barren", "sol_ares": "desert"}

AIRLESS_SKY = "#101420"
AIRLESS_FOG = "#2a2f3a"
OVERWORLD_CARVERS = ["minecraft:cave", "minecraft:cave_extra_underground", "minecraft:canyon"]


def block(name):
    return {"type": "minecraft:block", "result_state": name}


def when(condition, then):
    return {"type": "minecraft:condition", "if_true": condition, "then_run": then}


def noise(low, high, then):
    return when({"type": "minecraft:noise_threshold", "noise": "minecraft:surface",
                 "min_threshold": low, "max_threshold": high}, then)


def biome_is(*names):
    return {"type": "minecraft:biome", "biome_is": [f"nullspace:planet/{n}" for n in names]}


def seq(*rules):
    return {"type": "minecraft:sequence", "sequence": list(rules)}


def surface_rule(kind):
    """Blocks above the preliminary surface for each planet type."""
    if kind == "desert":
        bad = biome_is("desert_badlands", "desert_eroded_badlands", "desert_wooded_badlands")
        return seq(
            when(bad, seq(
                when("minecraft:on_floor", block("minecraft:red_sand")),
                when("minecraft:under_floor", {"type": "minecraft:bandlands"}),
                {"type": "minecraft:bandlands"})),
            when("minecraft:on_floor", block("minecraft:sand")),
            when("minecraft:under_floor", block("minecraft:sandstone")),
            when("minecraft:deep_under_floor", block("minecraft:sandstone")))
    if kind == "ice":
        return seq(
            when("minecraft:on_floor", seq(
                when("minecraft:not_underwater", seq(
                    noise(-0.2, 0.2, block("minecraft:packed_ice")),
                    block("minecraft:snow_block"))),
                block("minecraft:gravel"))),
            when("minecraft:under_floor", block("minecraft:packed_ice")))
    if kind == "lava":
        return seq(
            when("minecraft:on_floor", seq(
                noise(-0.15, 0.15, block("minecraft:magma_block")),
                noise(0.45, 10, block("minecraft:blackstone")),
                block("minecraft:basalt"))),
            when("minecraft:under_floor", block("minecraft:blackstone")),
            when("minecraft:deep_under_floor", block("minecraft:basalt")))
    if kind == "ocean":
        return seq(
            when(biome_is("ocean_mushroom_fields"), seq(
                when("minecraft:on_floor", seq(
                    when("minecraft:not_underwater", block("minecraft:mycelium")),
                    block("minecraft:dirt"))),
                when("minecraft:under_floor", block("minecraft:dirt")))),
            when("minecraft:on_floor", seq(
                when("minecraft:not_underwater", block("minecraft:sand")),
                noise(0.3, 10, block("minecraft:gravel")),
                noise(-10, -0.6, block("minecraft:clay")),
                block("minecraft:sand"))),
            when("minecraft:under_floor", block("minecraft:sandstone")))
    if kind == "jungle":
        shore = {"type": "minecraft:not", "invert": {"type": "minecraft:y_above", "anchor": {"absolute": JUNGLE_SHORE},
                                                      "surface_depth_multiplier": 0, "add_stone_depth": False}}
        return seq(
            when("minecraft:on_floor", seq(
                when("minecraft:not_underwater", seq(
                    when(shore, block("minecraft:sand")),
                    block("minecraft:grass_block"))),
                block("minecraft:sand"))),
            when("minecraft:under_floor", seq(
                when(shore, block("minecraft:sand")),
                block("minecraft:dirt"))))
    if kind == "barren":
        return seq(
            when("minecraft:on_floor", seq(
                noise(-0.25, 0.1, block("minecraft:andesite")),
                noise(0.5, 10, block("minecraft:tuff")),
                block("minecraft:gravel"))),
            when("minecraft:under_floor", block("minecraft:gravel")))
    if kind == "toxic":
        return seq(
            when("minecraft:on_floor", seq(
                noise(0.25, 0.4, block("minecraft:clay")),
                noise(0.7, 10, block("minecraft:coarse_dirt")),
                block("minecraft:mud"))),
            when("minecraft:under_floor", block("minecraft:mud")),
            when("minecraft:deep_under_floor", block("minecraft:packed_mud")))
    raise ValueError(kind)


def material_rule(kind):
    return seq(
        "minecraft:bedrock_floor",
        "minecraft:overworld/copper_ore_vein",
        "minecraft:overworld/iron_ore_vein",
        when({"type": "minecraft:above_preliminary_surface"}, surface_rule(kind)),
        "minecraft:overworld/underground")


def full():
    return [-1.0, 1.0]


def write(path, data):
    path = os.path.join(OUT, *path.split("/"))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(data, f, indent=2)
        f.write("\n")


AIRLESS_SPAWNS = {"modifier": "overlay", "argument": {"spawn_costs": {}, "spawns_by_category": {"monster": [
    {"type": "nullspace:suited_zombie", "count": {"type": "minecraft:uniform", "min_inclusive": 2, "max_inclusive": 3}, "weight": 100},
    {"type": "nullspace:suited_skeleton", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 2}, "weight": 50},
    {"type": "nullspace:suited_stray", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 2}, "weight": 30},
    {"type": "nullspace:suited_zombie_villager", "count": 1, "weight": 8},
    {"type": "nullspace:suited_wither_skeleton", "count": 1, "weight": 10},
    {"type": "nullspace:ghost_creeper", "count": 1, "weight": 30},
    {"type": "nullspace:pale_spider", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 3}, "weight": 40},
    {"type": "nullspace:pale_cave_spider", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 2}, "weight": 10},
    {"type": "nullspace:pale_silverfish", "count": {"type": "minecraft:uniform", "min_inclusive": 2, "max_inclusive": 3}, "weight": 20},
    {"type": "nullspace:violet_slime", "count": 1, "weight": 20},
    {"type": "nullspace:violet_blaze", "count": 1, "weight": 6},
    {"type": "nullspace:repair_bot", "count": 1, "weight": 15}
]}}}


# Our mobs on the worlds with air, mixed in at a small share (about a tenth of vanilla's monster weight; a placeholder for playtests). The blaze and
# the cave spider stay underground and in derelicts.
BREATHABLE_OURS = [
    {"type": "nullspace:suited_zombie", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 2}, "weight": 12},
    {"type": "nullspace:suited_skeleton", "count": 1, "weight": 12},
    {"type": "nullspace:ghost_creeper", "count": 1, "weight": 10},
    {"type": "nullspace:pale_spider", "count": 1, "weight": 10},
    {"type": "nullspace:pale_silverfish", "count": {"type": "minecraft:uniform", "min_inclusive": 1, "max_inclusive": 2}, "weight": 4},
    {"type": "nullspace:violet_slime", "count": 1, "weight": 4},
    {"type": "nullspace:repair_bot", "count": 1, "weight": 6},
]


# The metal and gem ores whose amount grows with a world's distance from Terra: each is copied into the mod's namespace with the
# "nullspace:richness" placement modifier (OreRichness.java), and the planets list the copies. Dirt, gravel and the stones stay vanilla.
SCALED_ORES = ["ore_coal_upper", "ore_coal_lower", "ore_iron_upper", "ore_iron_middle", "ore_iron_small", "ore_copper",
               "ore_copper_large", "ore_gold", "ore_gold_lower", "ore_gold_extra", "ore_redstone", "ore_redstone_lower", "ore_diamond",
               "ore_diamond_medium", "ore_diamond_large", "ore_diamond_buried", "ore_lapis", "ore_lapis_buried", "ore_emerald"]

# What a lava world, whose biomes are the Nether's, gets besides its own: the overworld's ores (its debris and quartz are its own).
LAVA_OVERWORLD_ORES = ["ore_coal_upper", "ore_coal_lower", "ore_iron_upper", "ore_iron_middle", "ore_iron_small", "ore_gold",
                       "ore_gold_lower", "ore_redstone", "ore_redstone_lower", "ore_diamond", "ore_diamond_medium",
                       "ore_diamond_large", "ore_diamond_buried", "ore_lapis", "ore_lapis_buried", "ore_copper"]

UNDERGROUND_STRUCTURES, UNDERGROUND_ORES, UNDERGROUND_DECORATION, VEGETAL_DECORATION, DECORATION_STEPS = 3, 6, 7, 9, 11


def features(b, kind, breathable):
    """The biome's feature steps: scaled ores, the type's signature ores, ores for the lava worlds, and for the airless worlds the surface geodes,
    none of vanilla's plants (keeping only their springs) and the type's own alien plants (generate_alien_plants.py)."""
    steps = [list(step) for step in b["features"]]
    steps += [[] for _ in range(DECORATION_STEPS - len(steps))]
    scaled = {f"minecraft:{name}": f"nullspace:{name}" for name in SCALED_ORES}
    steps = [[scaled.get(feature, feature) for feature in step] for step in steps]
    if kind == "lava":
        steps[UNDERGROUND_ORES] += [f"nullspace:{name}" for name in LAVA_OVERWORLD_ORES if f"nullspace:{name}" not in steps[UNDERGROUND_ORES]]
    signature = {}
    for name in SIGNATURE[kind]:
        signature[f"minecraft:{name}"] = signature[f"nullspace:{name}"] = f"nullspace:signature/{name}"
    steps = [[signature.get(feature, feature) for feature in step] for step in steps]
    if kind == "jungle":
        steps[UNDERGROUND_STRUCTURES] += ["nullspace:monster_room_jungle", "nullspace:monster_room_deep_jungle"]
    if not breathable:
        steps = [[feature for feature in step if feature != "minecraft:amethyst_geode"] for step in steps]
        steps[UNDERGROUND_STRUCTURES] += ["nullspace:amethyst_geode_surface", "nullspace:green_geode"]
        steps[VEGETAL_DECORATION] = [feature for feature in steps[VEGETAL_DECORATION] if "spring" in feature]
        steps = [[feature for feature in step if not any(word in feature for word in PLANT_WORDS)] for step in steps]
        steps[VEGETAL_DECORATION] += placed_features(kind)
    return steps


def biome(vanilla, breathable, kind):
    b = json.loads(vanilla)
    b["features"] = features(b, kind, breathable)
    attributes = b.setdefault("attributes", {})
    # Nether biome carvers only suit the nether's shape.
    b["carvers"] = OVERWORLD_CARVERS
    if not breathable:
        # Nothing native lives on an airless world, but the lost crews of wrecked ships walk it: only our mobs (the suited crews, the stowaways and
        # the repair bots), whose drops are their own loot tables'.
        attributes["minecraft:gameplay/natural_mob_spawns"] = AIRLESS_SPAWNS
    else:
        spawns = attributes.get("minecraft:gameplay/natural_mob_spawns", {}).get("argument", {}).get("spawns_by_category", {})
        if "monster" in spawns:
            spawns["monster"] = spawns["monster"] + [dict(entry) for entry in BREATHABLE_OURS]
        attributes["minecraft:visual/sky_color"] = TOXIC_SKY if kind == "toxic" else AIRLESS_SKY
        attributes["minecraft:visual/fog_color"] = TOXIC_FOG if kind == "toxic" else AIRLESS_FOG
    if kind == "toxic":
        b.setdefault("effects", {})["water_color"] = TOXIC_WATER
    attributes.pop("minecraft:gameplay/can_pillager_patrol_spawn", None)
    return b


def dimension(kind):
    _, _, _, _, biomes = TYPES[kind]
    total = sum(w for _, w in biomes)
    entries, start = [], -1.0
    for name, weight in biomes:
        end = start + 2.0 * weight / total
        entries.append({
            "biome": f"nullspace:planet/{kind}_{name}",
            "parameters": {"temperature": [round(start, 4), round(end, 4)], "humidity": full(),
                           "continentalness": full(), "erosion": full(), "depth": 0.0,
                           "weirdness": full(), "offset": 0.0}})
        start = end
    for name, depth in CAVES.get(kind, []):
        entries.append({
            "biome": f"nullspace:planet/{kind}_{name}",
            "parameters": {"temperature": full(), "humidity": full(), "continentalness": full(), "erosion": full(),
                           "depth": depth, "weirdness": full(), "offset": 0.0}})
    return {"type": "minecraft:overworld",
            "generator": {"type": "minecraft:noise", "settings": f"nullspace:planet_{kind}",
                          "biome_source": {"type": "minecraft:multi_noise", "biomes": entries}}}


def main(jar):
    z = zipfile.ZipFile(jar)
    read = lambda p: z.read(f"data/minecraft/{p}").decode("utf-8")
    overworld = json.loads(read("worldgen/noise_settings/overworld.json"))
    for kind, (pool, breathable, sea, fluid, biomes) in TYPES.items():
        for name in [n for n, _ in biomes] + [n for n, _ in CAVES.get(kind, [])]:
            write(f"worldgen/biome/planet/{kind}_{name}.json",
                  biome(read(f"worldgen/biome/{name}.json"), breathable, kind))
        write(f"worldgen/material_rule/planet/{kind}.json", material_rule(kind))
        settings = dict(overworld)
        settings["material_rule"] = f"nullspace:planet/{kind}"
        settings["sea_level"] = sea
        settings["default_fluid"] = fluid
        write(f"worldgen/noise_settings/planet_{kind}.json", settings)
        for slot in range(pool):
            write(f"dimension/surface_{kind}_{chr(ord('a') + slot)}.json", dimension(kind))
    for address, kind in FIXED.items():
        write(f"dimension/{address}.json", dimension(kind))
    for name in sorted(set(SCALED_ORES)):
        placed = json.loads(read(f"worldgen/placed_feature/{name}.json"))
        # Before the final biome filter, after the height is chosen.
        placed["placement"].insert(len(placed["placement"]) - 1, {"type": "nullspace:richness"})
        write(f"worldgen/placed_feature/{name}.json", placed)
    for name in sorted({n for names in SIGNATURE.values() for n in names}):
        try:
            placed = json.loads(read(f"worldgen/placed_feature/{name}.json"))
        except KeyError:
            continue
        ore = placed["feature"].split(":", 1)[1]
        write(f"worldgen/feature/signature/{ore}.json", {"type": "nullspace:signature_ore", "ore": placed["feature"]})
        placed["feature"] = f"nullspace:signature/{ore}"
        placed["placement"].insert(len(placed["placement"]) - 1, {"type": "nullspace:richness"})
        write(f"worldgen/placed_feature/signature/{name}.json", placed)
    # Jungle worlds' ruins (the owner, after the playtest of November 26): their own jungle temple structure and set, four times as common as the
    # overworld's (every 16 chunks, not 32), only in the planet jungle biomes; and extra dungeons, twice vanilla's count again.
    jungle_biomes = [f"nullspace:planet/jungle_{name}" for name, _ in TYPES["jungle"][4] if name != "swamp"]
    write("tags/worldgen/biome/has_structure/planet_jungle_temple.json", {"replace": False, "values": jungle_biomes})
    temple = json.loads(read("worldgen/structure/jungle_pyramid.json"))
    temple["biomes"] = "#nullspace:has_structure/planet_jungle_temple"
    write("worldgen/structure/planet_jungle_temple.json", temple)
    temples = json.loads(read("worldgen/structure_set/jungle_temples.json"))
    temples["placement"]["spacing"] = 16
    temples["placement"]["separation"] = 4
    temples["placement"]["salt"] = temples["placement"]["salt"] + 1
    temples["structures"] = [{"structure": "nullspace:planet_jungle_temple", "weight": 1}]
    write("worldgen/structure_set/planet_jungle_temples.json", temples)
    for name in ["monster_room", "monster_room_deep"]:
        placed = json.loads(read(f"worldgen/placed_feature/{name}.json"))
        for step in placed["placement"]:
            if step["type"] == "minecraft:count":
                step["count"] = step["count"] * 2
        write(f"worldgen/placed_feature/{name}_jungle.json", placed)
    # Vanilla's clock tells the time only in the overworld and spins elsewhere; the planets have days too (their sky follows the same sun angle).
    clock_path = os.path.join(ROOT, "src", "client", "resources", "assets", "minecraft", "items", "clock.json")
    with open(clock_path, encoding="utf-8") as f:
        clock = json.load(f)
    planets = sorted("nullspace:" + n[:-5] for n in os.listdir(os.path.join(OUT, "dimension")) if n.endswith(".json") and n != "space.json")
    clock["model"]["cases"][0]["when"] = ["minecraft:overworld"] + planets
    with open(clock_path, "w", encoding="utf-8", newline="\n") as f:
        f.write(json.dumps(clock, indent=2) + "\n")
    preset_path = os.path.join(ROOT, "src", "gametest", "resources", "data", "minecraft", "worldgen",
                               "world_preset", "flat_all_dimensions.json")
    with open(preset_path, encoding="utf-8") as f:
        preset = json.load(f)
    dims = {k: v for k, v in preset["dimensions"].items()
            if not k.startswith("nullspace:") or k == "nullspace:space"}
    folder = os.path.join(OUT, "dimension")
    for name in sorted(os.listdir(folder)):
        if name.endswith(".json") and name != "space.json":
            with open(os.path.join(folder, name), encoding="utf-8") as f:
                dims["nullspace:" + name[:-5]] = json.load(f)
    preset["dimensions"] = dims
    with open(preset_path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(preset, f, indent=2)
        f.write("\n")
    print("planet surfaces written")


if __name__ == "__main__":
    main(sys.argv[1])
