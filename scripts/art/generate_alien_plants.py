"""Writes the alien plants of the airless worlds (AlienPlants.java, docs/design/planet-resources.md#plants) from the vanilla game files.

Usage: python scripts/art/generate_alien_plants.py <minecraft-client.jar> <minecraft-common.jar> [contact-sheet.png]

Every texture is a vanilla plant's, recoloured, never repainted: the leaves and grasses vanilla tints from grey get their own colour, the rest have their
greens (and a bush's berries) moved to a new hue. A log's cut end has the colour of the planks it makes, its rim the bark's. It writes, under
src/main/resources:
  assets/nullspace/textures/block/<id>.png (and item/<berries>.png), blockstates, block and item models, and the lang entries;
  data/nullspace/loot_table/blocks/<id>.json   the vanilla relative's loot with the alien block where the relative drops itself: a bush its own
                                               berries, a cap itself; grass and ferns only themselves, with shears (no wheat seeds);
  data/nullspace/loot_table/harvest/<bush>.json   the berries picked from a bush;
  data/minecraft/tags/...                      the logs into the log tag of the wood whose planks match them (WOOD), leaves, saplings, the wart,
                                               the caps into the mushrooms (so they make mushroom stew);
  data/nullspace/recipe/                       planks from a log whose wood has no log tag (blightwood's bamboo planks);
  data/nullspace/worldgen/feature/alien/ and placed_feature/alien/   the trees, the fungus and the patches.
generate_planet_surfaces.py lists each type's placed features (ALIEN) in its airless biomes. A contact sheet of vanilla against alien is written when a
path is given.
"""
import colorsys
import copy
import io
import json
import os
import sys
import zipfile

from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from recolor_mobs import shift  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
RES = os.path.join(ROOT, "src", "main", "resources")
ASSETS = os.path.join(RES, "assets", "nullspace")
DATA = os.path.join(RES, "data")

# A recolour: ("tint", (r, g, b)) multiplies a grey texture, as vanilla's foliage tint does; ("shift", {...}) is recolor_mobs.shift;
# ("greens", hue, saturation, value, berries) moves the green pixels (and, with berries, the red ones) to new hues and leaves stems and spots alone.


def tint(rgb):
    return ("tint", rgb)


def hue(**job):
    return ("shift", job)


def greens(to, saturation=1.0, value=1.0, berries=None):
    return ("greens", to, saturation, value, berries)


def end(planks, bark):
    """A log's cut end: the rings in the colour of `planks` (a vanilla planks texture), the one-pixel rim recoloured as the bark is."""
    return ("end", planks, bark)


# Each block: (id, name, kind, vanilla relative, textures as (vanilla texture, our texture suffix, recolour)).
#   kind: log, leaves, sapling, bush, fungus, small, cap, wart.
# The colours: Desert rust, Ice frost blue, Lava ember and char, Barren grey-violet, Toxic sickly yellow-green.
PLANTS = [
    # Desert
    ("rustwood_log", "Rustwood Log", "log", "acacia_log",
     [("acacia_log", "", hue(tint=(16, .45), value=.95)), ("acacia_log_top", "_top", end("acacia_planks", hue(tint=(16, .45), value=.95)))]),
    ("rustwood_leaves", "Rustwood Leaves", "leaves", "acacia_leaves", [("acacia_leaves", "", tint((178, 76, 42)))]),
    ("rustwood_sapling", "Rustwood Sapling", "sapling", "acacia_sapling", [("acacia_sapling", "", greens(14, 1.1, 1.0))]),
    ("rust_berry_bush", "Rust Berry Bush", "bush", "sweet_berry_bush",
     [("sweet_berry_bush_stage%d" % i, "_stage%d" % i, greens(14, 1.0, 1.0, berries=46)) for i in range(4)]),
    ("rust_bramble", "Rust Bramble", "small", "dead_bush", [("dead_bush", "", hue(tint=(10, .6)))]),
    # Ice
    ("frostpine_log", "Frostpine Log", "log", "spruce_log",
     [("spruce_log", "", hue(tint=(210, .1), saturation=.35, value=1.7)), ("spruce_log_top", "_top", end("pale_oak_planks", hue(tint=(210, .1), saturation=.35, value=1.7)))]),
    ("frostpine_leaves", "Frostpine Leaves", "leaves", "spruce_leaves", [("spruce_leaves", "", tint((150, 196, 224)))]),
    ("frostpine_sapling", "Frostpine Sapling", "sapling", "spruce_sapling", [("spruce_sapling", "", greens(200, .55, 1.25))]),
    ("frost_berry_bush", "Frost Berry Bush", "bush", "sweet_berry_bush",
     [("sweet_berry_bush_stage%d" % i, "_stage%d" % i, greens(195, .5, 1.15, berries=280)) for i in range(4)]),
    ("frost_fern", "Frost Fern", "small", "fern", [("fern", "", tint((156, 200, 220)))]),
    # Lava
    ("cinder_stem", "Cinder Stem", "log", "crimson_stem",
     [("crimson_stem", "", hue(tint=(18, .4), value=.6)), ("crimson_stem_top", "_top", end("dark_oak_planks", hue(tint=(18, .4), value=.6)))]),
    ("cinder_wart_block", "Cinder Wart Block", "wart", "nether_wart_block", [("nether_wart_block", "", hue(tint=(28, .85), value=1.15))]),
    ("cinder_fungus", "Cinder Fungus", "fungus", "crimson_fungus", [("crimson_fungus", "", hue(hue=28, value=1.05))]),
    ("cinder_roots", "Cinder Roots", "small", "crimson_roots", [("crimson_roots", "", hue(tint=(24, .7), value=1.1))]),
    ("ember_cap", "Ember Cap", "cap", "red_mushroom", [("red_mushroom", "", greens(None, 1.0, 1.0, berries=34))]),
    ("ash_cap", "Ash Cap", "cap", "brown_mushroom", [("brown_mushroom", "", hue(grey=True, value=1.15))]),
    # Barren
    ("ghostbirch_log", "Ghostbirch Log", "log", "birch_log",
     [("birch_log", "", hue(tint=(265, .12), value=.92)), ("birch_log_top", "_top", end("birch_planks", hue(tint=(265, .12), value=.92)))]),
    ("ghostbirch_leaves", "Ghostbirch Leaves", "leaves", "birch_leaves", [("birch_leaves", "", tint((152, 134, 176)))]),
    ("ghostbirch_sapling", "Ghostbirch Sapling", "sapling", "birch_sapling", [("birch_sapling", "", greens(270, .4, 1.1))]),
    ("dusk_berry_bush", "Dusk Berry Bush", "bush", "sweet_berry_bush",
     [("sweet_berry_bush_stage%d" % i, "_stage%d" % i, greens(268, .38, 1.1, berries=185)) for i in range(4)]),
    ("dusk_grass", "Dusk Grass", "small", "short_grass", [("short_grass", "", tint((142, 126, 160)))]),
    # Toxic
    ("blightwood_log", "Blightwood Log", "log", "oak_log",
     [("oak_log", "", hue(tint=(62, .45), value=.85)), ("oak_log_top", "_top", end("bamboo_planks", hue(tint=(62, .45), value=.85)))]),
    ("blightwood_leaves", "Blightwood Leaves", "leaves", "oak_leaves", [("oak_leaves", "", tint((172, 190, 58)))]),
    ("blightwood_sapling", "Blightwood Sapling", "sapling", "oak_sapling", [("oak_sapling", "", greens(66, 1.1, 1.1))]),
    ("blight_cap", "Blight Cap", "cap", "red_mushroom", [("red_mushroom", "", greens(None, 1.0, 1.0, berries=78))]),
    ("murk_cap", "Murk Cap", "cap", "brown_mushroom", [("brown_mushroom", "", hue(tint=(300, .25), value=.8))]),
    ("blight_grass", "Blight Grass", "small", "short_grass", [("short_grass", "", tint((162, 176, 72)))]),
]

# The planks each log makes, chosen by colour (the log's cut end is recoloured to match), and the vanilla log tag that makes them; None where that
# wood's planks come from no log tag (bamboo), so a recipe of our own makes them and the log goes into logs_that_burn itself.
WOOD = {"rustwood_log": ("acacia_planks", "acacia_logs"), "frostpine_log": ("pale_oak_planks", "pale_oak_logs"),
        "cinder_stem": ("dark_oak_planks", "dark_oak_logs"), "ghostbirch_log": ("birch_planks", "birch_logs"), "blightwood_log": ("bamboo_planks", None)}

# Vanilla tag files under data/minecraft/tags that hold only our logs; each run rewrites them, and removes one no log uses any more.
OWNED_LOG_TAGS = ["acacia_logs", "birch_logs", "crimson_stems", "dark_oak_logs", "oak_logs", "pale_oak_logs", "spruce_logs", "logs_that_burn"]

# Each berry bush's berries: (item id, name), recoloured from vanilla's sweet berries as the bush's berries are. They are food as sweet berries are,
# and plant their bush.
BERRIES = {"rust_berry_bush": ("rust_berries", "Rust Berries"), "frost_berry_bush": ("frost_berries", "Frost Berries"),
           "dusk_berry_bush": ("dusk_berries", "Dusk Berries")}

# The trees: (feature name, vanilla tree feature, log, leaves, sapling).
TREES = [("rustwood_tree", "acacia", "rustwood_log", "rustwood_leaves", "rustwood_sapling"),
         ("frostpine_tree", "spruce", "frostpine_log", "frostpine_leaves", "frostpine_sapling"),
         ("ghostbirch_tree", "birch", "ghostbirch_log", "ghostbirch_leaves", "ghostbirch_sapling"),
         ("blightwood_tree", "oak", "blightwood_log", "blightwood_leaves", "blightwood_sapling")]

# Each airless type's placed features, as generate_planet_surfaces.py lists them, with how they are spread:
#   ("tree", feature, sapling, rarity, count): one try in `rarity` chunks, `count` tries a chunk;
#   ("fungus", feature, tries); ("patch", block, rarity, patches, blocks a patch).
ALIEN = {
    "desert": [("tree", "rustwood_tree", "rustwood_sapling", 3, 1), ("patch", "rust_berry_bush", 12, 1, 32), ("patch", "rust_bramble", 1, 2, 4)],
    "ice": [("tree", "frostpine_tree", "frostpine_sapling", 1, 1), ("patch", "frost_berry_bush", 12, 1, 32), ("patch", "frost_fern", 1, 2, 24)],
    "lava": [("fungus", "cinder_fungus", 3), ("patch", "cinder_roots", 1, 2, 24), ("patch", "ember_cap", 4, 1, 12), ("patch", "ash_cap", 4, 1, 12)],
    "barren": [("tree", "ghostbirch_tree", "ghostbirch_sapling", 3, 1), ("patch", "dusk_berry_bush", 12, 1, 32), ("patch", "dusk_grass", 1, 2, 24)],
    "toxic": [("tree", "blightwood_tree", "blightwood_sapling", 1, 1), ("patch", "blight_cap", 4, 1, 12), ("patch", "murk_cap", 4, 1, 12),
              ("patch", "blight_grass", 1, 2, 24)],
}


def placed_name(entry):
    """The placed feature's id, as a biome lists it."""
    return "nullspace:alien/" + entry[1]


def placed_features(kind):
    return [placed_name(entry) for entry in ALIEN[kind]]


def write_json(path, value):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(value, f, indent=2)
        f.write("\n")


def recolour(image, job):
    image = image.convert("RGBA")
    if job[0] == "tint":
        r, g, b = job[1]
        out = Image.new("RGBA", image.size)
        src, dst = image.load(), out.load()
        for y in range(image.height):
            for x in range(image.width):
                pr, pg, pb, a = src[x, y]
                dst[x, y] = (pr * r // 255, pg * g // 255, pb * b // 255, a)
        return out
    if job[0] == "shift":
        return shift(image, **job[1])
    _, to, saturation, value, berries = job
    out = Image.new("RGBA", image.size)
    src, dst = image.load(), out.load()
    for y in range(image.height):
        for x in range(image.width):
            r, g, b, a = src[x, y]
            h, s, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
            degrees = h * 360
            if to is not None and 60 <= degrees <= 180 and s > .15:
                h, s, v = to / 360, min(1.0, s * saturation), min(1.0, v * value)
            elif berries is not None and s > .35 and (degrees < 25 or degrees > 330):
                h = berries / 360
            r, g, b = colorsys.hsv_to_rgb(h, s, v)
            dst[x, y] = (round(r * 255), round(g * 255), round(b * 255), a)
    return out


def luminance(pixel):
    return .299 * pixel[0] + .587 * pixel[1] + .114 * pixel[2]


def log_end(client, before, job):
    """The rings take the planks' average colour, each as bright against it as the vanilla ring was against its own average; the rim is bark."""
    _, planks, bark = job
    plank = Image.open(io.BytesIO(client.read("assets/minecraft/textures/block/%s.png" % planks))).convert("RGBA")
    shown = [p for p in plank.getdata() if p[3] > 0]
    colour = [sum(p[i] for p in shown) / len(shown) for i in range(3)]
    before = before.convert("RGBA")
    out = recolour(before, bark)
    src, dst = before.load(), out.load()
    inner = [src[x, y] for y in range(1, before.height - 1) for x in range(1, before.width - 1)]
    mean = sum(luminance(p) for p in inner) / len(inner)
    for y in range(1, before.height - 1):
        for x in range(1, before.width - 1):
            r, g, b, a = src[x, y]
            k = luminance((r, g, b)) / mean
            dst[x, y] = tuple(max(0, min(255, round(c * k))) for c in colour) + (a,)
    return out


def textures(client, sheet):
    for block, _, _, _, jobs in PLANTS:
        for vanilla, suffix, job in jobs:
            before = Image.open(io.BytesIO(client.read("assets/minecraft/textures/block/%s.png" % vanilla)))
            after = log_end(client, before, job) if job[0] == "end" else recolour(before, job)
            target = os.path.join(ASSETS, "textures", "block", block + suffix + ".png")
            os.makedirs(os.path.dirname(target), exist_ok=True)
            after.save(target)
            sheet.append((before.convert("RGBA"), after))
        if block in BERRIES:
            # The berries take the ripe bush's recolour.
            before = Image.open(io.BytesIO(client.read("assets/minecraft/textures/item/sweet_berries.png")))
            after = recolour(before, jobs[-1][2])
            target = os.path.join(ASSETS, "textures", "item", BERRIES[block][0] + ".png")
            os.makedirs(os.path.dirname(target), exist_ok=True)
            after.save(target)
            sheet.append((before.convert("RGBA"), after))


def models():
    lang = {}
    for block, name, kind, _, jobs in PLANTS:
        tex = "nullspace:block/" + block
        bs = os.path.join(ASSETS, "blockstates", block + ".json")
        model = os.path.join(ASSETS, "models", "block", block + ".json")
        item = os.path.join(ASSETS, "items", block + ".json")
        if kind == "log":
            write_json(model, {"parent": "minecraft:block/cube_column", "textures": {"end": tex + "_top", "side": tex}})
            write_json(os.path.join(ASSETS, "models", "block", block + "_horizontal.json"),
                       {"parent": "minecraft:block/cube_column_horizontal", "textures": {"end": tex + "_top", "side": tex}})
            write_json(bs, {"variants": {"axis=x": {"model": "nullspace:block/%s_horizontal" % block, "x": 90, "y": 90},
                                         "axis=y": {"model": "nullspace:block/" + block},
                                         "axis=z": {"model": "nullspace:block/%s_horizontal" % block, "x": 90}}})
        elif kind == "bush":
            for i in range(4):
                write_json(os.path.join(ASSETS, "models", "block", "%s_stage%d.json" % (block, i)),
                           {"parent": "minecraft:block/cross", "textures": {"cross": "%s_stage%d" % (tex, i)}})
            write_json(bs, {"variants": {"age=%d" % i: {"model": "nullspace:block/%s_stage%d" % (block, i)} for i in range(4)}})
        else:
            parent = {"leaves": "minecraft:block/leaves", "wart": "minecraft:block/cube_all"}.get(kind, "minecraft:block/cross")
            key = {"leaves": "all", "wart": "all"}.get(kind, "cross")
            write_json(model, {"parent": parent, "textures": {key: tex}})
            write_json(bs, {"variants": {"": {"model": "nullspace:block/" + block}}})
        if kind != "bush":
            # Logs, leaves and the wart show their block; the plants are a flat sprite, as vanilla's are.
            if kind in ("log", "leaves", "wart"):
                write_json(item, {"model": {"type": "minecraft:model", "model": "nullspace:block/" + block}})
            else:
                write_json(os.path.join(ASSETS, "models", "item", block + ".json"), {"parent": "minecraft:item/generated", "textures": {"layer0": tex}})
                write_json(item, {"model": {"type": "minecraft:model", "model": "nullspace:item/" + block}})
        lang["block.nullspace." + block] = name
        if block in BERRIES:
            berries, berries_name = BERRIES[block]
            write_json(os.path.join(ASSETS, "models", "item", berries + ".json"), {"parent": "minecraft:item/generated", "textures": {"layer0": "nullspace:item/" + berries}})
            write_json(os.path.join(ASSETS, "items", berries + ".json"), {"model": {"type": "minecraft:model", "model": "nullspace:item/" + berries}})
            lang["item.nullspace." + berries] = berries_name
    path = os.path.join(ASSETS, "lang", "en_us.json")
    with open(path, encoding="utf-8") as f:
        current = json.load(f)
    current.update(lang)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(json.dumps(current, indent=2) + "\n")


def renamed(value, names):
    if isinstance(value, dict):
        return {k: renamed(v, names) for k, v in value.items()}
    if isinstance(value, list):
        return [renamed(v, names) for v in value]
    if isinstance(value, str):
        return names.get(value, value)
    return value


def loot(common):
    saplings = {leaves: sapling for _, _, _, leaves, sapling in TREES}
    vanilla_sapling = {"acacia_leaves": "acacia_sapling", "spruce_leaves": "spruce_sapling", "birch_leaves": "birch_sapling", "oak_leaves": "oak_sapling"}
    for block, _, kind, relative, _ in PLANTS:
        table = json.loads(common.read("data/minecraft/loot_table/blocks/%s.json" % relative))
        # The block itself where the relative drops itself (a cap drops itself); a bush's state condition names its block.
        names = {"minecraft:blocks/" + relative: "nullspace:blocks/" + block, "minecraft:" + relative: "nullspace:" + block}
        if kind == "leaves":
            names["minecraft:" + vanilla_sapling[relative]] = "nullspace:" + saplings[block]
        if block in BERRIES:
            names["minecraft:sweet_berries"] = "nullspace:" + BERRIES[block][0]
            harvest = json.loads(common.read("data/minecraft/loot_table/harvest/sweet_berry_bush.json"))
            picked = dict(names, **{"minecraft:harvest/sweet_berry_bush": "nullspace:harvest/" + block})
            write_json(os.path.join(DATA, "nullspace", "loot_table", "harvest", block + ".json"), renamed(harvest, picked))
        table = renamed(table, names)
        if relative in ("short_grass", "fern"):
            # Wheat seeds would plant wheat, which no airless world grows: grass and ferns drop only themselves, with shears.
            for pool in table["pools"]:
                for entry in pool["entries"]:
                    entry["children"] = [child for child in entry.get("children", []) if child.get("name") != "minecraft:wheat_seeds"]
        write_json(os.path.join(DATA, "nullspace", "loot_table", "blocks", block + ".json"), table)


def add_tag(path, values):
    """Adds to a tag file, keeping what it lists."""
    current = {"values": []}
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            current = json.load(f)
    for value in values:
        if value not in current["values"]:
            current["values"].append(value)
    write_json(path, current)


def tags():
    by_kind = {}
    for block, _, kind, _, _ in PLANTS:
        by_kind.setdefault(kind, []).append("nullspace:" + block)
    logs = {tag: [] for tag in OWNED_LOG_TAGS}
    for log, (planks, tag) in WOOD.items():
        logs[tag or "logs_that_burn"].append("nullspace:" + log)
        if tag is None:
            write_json(os.path.join(DATA, "nullspace", "recipe", "%s_from_%s.json" % (planks, log)),
                       {"type": "minecraft:crafting_shapeless", "category": "building", "group": "planks", "ingredients": ["nullspace:" + log],
                        "result": {"count": 4, "id": "minecraft:" + planks}})
    for tag, values in logs.items():
        for registry in ("block", "item"):
            path = os.path.join(DATA, "minecraft", "tags", registry, tag + ".json")
            if values:
                write_json(path, {"values": values})
            elif os.path.exists(path):
                os.remove(path)
    add_tag(os.path.join(DATA, "minecraft", "tags", "item", "mushrooms.json"), by_kind["cap"])
    for registry in ("block", "item"):
        add_tag(os.path.join(DATA, "minecraft", "tags", registry, "leaves.json"), by_kind["leaves"])
        add_tag(os.path.join(DATA, "minecraft", "tags", registry, "saplings.json"), by_kind["sapling"])
        add_tag(os.path.join(DATA, "minecraft", "tags", registry, "wart_blocks.json"), by_kind["wart"])
    add_tag(os.path.join(DATA, "minecraft", "tags", "block", "mineable", "hoe.json"), by_kind["wart"])
    add_tag(os.path.join(DATA, "minecraft", "tags", "block", "replaceable_by_trees.json"), by_kind["small"] + by_kind["cap"])


NEVER = {"type": "minecraft:not", "predicate": {"type": "minecraft:true"}}


def worldgen(common):
    base = os.path.join(DATA, "nullspace", "worldgen")
    for name, vanilla, log, leaves, _ in TREES:
        tree = json.loads(common.read("data/minecraft/worldgen/feature/%s.json" % vanilla))
        tree["trunk_provider"]["id"] = "nullspace:" + log
        tree["foliage_provider"]["id"] = "nullspace:" + leaves
        # The ground under the trunk stays as it is: an airless world has no dirt to put there.
        tree["below_trunk_provider"] = {"type": "minecraft:rule_based", "rules": [{"if_true": NEVER, "then": {"id": "minecraft:dirt"}}]}
        tree["decorators"] = []
        write_json(os.path.join(base, "feature", "alien", name + ".json"), tree)
    ours = ["nullspace:" + p[0] for p in PLANTS if p[2] in ("sapling", "small", "cap", "fungus", "bush")]
    for planted in (False, True):
        fungus = json.loads(common.read("data/minecraft/worldgen/feature/crimson_fungus%s.json" % ("_planted" if planted else "")))
        fungus.update({"stem_state": "nullspace:cinder_stem", "hat_state": "nullspace:cinder_wart_block",
                       "decor_state": "nullspace:cinder_wart_block", "valid_base_block": "minecraft:basalt"})
        fungus["replaceable_blocks"]["blocks"] = fungus["replaceable_blocks"]["blocks"] + ours
        write_json(os.path.join(base, "feature", "alien", "cinder_fungus%s.json" % ("_planted" if planted else "")), fungus)
    for entries in ALIEN.values():
        for entry in entries:
            placement = []
            if entry[0] == "tree":
                _, name, sapling, rarity, count = entry
                if rarity > 1:
                    placement.append({"type": "minecraft:rarity_filter", "chance": rarity})
                if count > 1:
                    placement.append({"type": "minecraft:count", "count": count})
                placement += [{"type": "minecraft:in_square"}, {"type": "minecraft:surface_water_depth_filter", "max_water_depth": 0},
                              {"type": "minecraft:heightmap", "heightmap": "OCEAN_FLOOR"}, {"type": "minecraft:biome"},
                              {"type": "minecraft:block_predicate_filter", "predicate": {"type": "minecraft:would_survive", "state": "nullspace:" + sapling}}]
                feature = "nullspace:alien/" + name
            elif entry[0] == "fungus":
                _, name, tries = entry
                placement += [{"type": "minecraft:count", "count": tries}, {"type": "minecraft:in_square"},
                              {"type": "minecraft:heightmap", "heightmap": "WORLD_SURFACE_WG"}, {"type": "minecraft:biome"}]
                feature = "nullspace:alien/" + name
            else:
                _, name, rarity, count, blocks = entry
                # A plain string here names a block state provider, not a block: a block is {"id": ...}, as vanilla writes it.
                state = {"id": "nullspace:" + name, "properties": {"age": "3"}} if name.endswith("_berry_bush") else {"id": "nullspace:" + name}
                write_json(os.path.join(base, "feature", "alien", name + ".json"), {"type": "minecraft:simple_block", "to_place": state})
                if rarity > 1:
                    placement.append({"type": "minecraft:rarity_filter", "chance": rarity})
                if count > 1:
                    placement.append({"type": "minecraft:count", "count": count})
                spread = {"type": "minecraft:trapezoid", "max": 7, "min": -7, "plateau": 0}
                placement += [{"type": "minecraft:in_square"}, {"type": "minecraft:heightmap", "heightmap": "WORLD_SURFACE_WG"}, {"type": "minecraft:biome"},
                              {"type": "minecraft:count", "count": blocks},
                              {"type": "minecraft:offset", "x": spread, "y": {"type": "minecraft:trapezoid", "max": 3, "min": -3, "plateau": 0}, "z": copy.deepcopy(spread)},
                              {"type": "minecraft:block_predicate_filter", "predicate": {"type": "minecraft:matching_block_tag", "tag": "minecraft:air"}}]
                feature = "nullspace:alien/" + name
            write_json(os.path.join(base, "placed_feature", "alien", name + ".json"), {"feature": feature, "placement": placement})


def contact_sheet(sheet, path):
    scale = 6
    cell = 16 * scale + 8
    columns = 8
    rows = (len(sheet) + columns - 1) // columns
    out = Image.new("RGBA", (columns * cell * 2, rows * cell), (40, 40, 48, 255))
    for i, (before, after) in enumerate(sheet):
        x, y = (i % columns) * cell * 2, (i // columns) * cell
        out.alpha_composite(before.resize((16 * scale, 16 * scale), Image.NEAREST), (x + 4, y + 4))
        out.alpha_composite(after.resize((16 * scale, 16 * scale), Image.NEAREST), (x + cell + 4, y + 4))
    out.save(path)


def main():
    client = zipfile.ZipFile(sys.argv[1])
    common = zipfile.ZipFile(sys.argv[2])
    sheet = []
    textures(client, sheet)
    models()
    loot(common)
    tags()
    worldgen(common)
    if len(sys.argv) > 3:
        contact_sheet(sheet, sys.argv[3])
    print("alien plants written:", len(PLANTS), "blocks")


if __name__ == "__main__":
    main()
