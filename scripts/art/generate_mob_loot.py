"""Write the loot tables of our mobs (docs/design/planet-resources.md, mobs).

Usage: python scripts/art/generate_mob_loot.py <minecraft-common jar>

Each of our mobs drops what its vanilla kin drops, plus, when a player kills it, a chance at one raw item: raw iron, raw copper, redstone dust, sand
or a stick, never anything finished. The chance is RAW_CHANCE; the repair bot, made of the very parts a ship needs, always drops one. A mob's drops
belong to the mob, wherever it dies. Writes src/main/resources/data/nullspace/loot_table/entities/<mob>.json; the repair bot keeps its own pools.
"""

import json
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "src", "main", "resources", "data", "nullspace", "loot_table", "entities")

# Placeholder for playtests: the chance of one raw item per player kill.
RAW_CHANCE = 0.5
RAW = ["minecraft:raw_iron", "minecraft:raw_copper", "minecraft:redstone", "minecraft:sand", "minecraft:stick"]

# Our mob: the vanilla mob whose drops it shares.
MOBS = {
    "suited_zombie": "zombie",
    "suited_zombie_villager": "zombie_villager",
    "suited_skeleton": "skeleton",
    "suited_stray": "stray",
    "suited_wither_skeleton": "wither_skeleton",
    "ghost_creeper": "creeper",
    "pale_spider": "spider",
    "pale_cave_spider": "cave_spider",
    "pale_silverfish": "silverfish",
    "violet_slime": "slime",
    "violet_blaze": "blaze",
}


def raw_pool(chance):
    terms = [{"type": "minecraft:killed_by_player"}]
    if chance < 1:
        terms.append({"type": "minecraft:random_chance", "chance": chance})
    return {"condition": {"type": "minecraft:all_of", "terms": terms},
            "entries": [{"type": "minecraft:item", "name": name} for name in RAW],
            "rolls": 1}


def is_raw_pool(pool):
    return sorted(e.get("name", "") for e in pool.get("entries", [])) == sorted(RAW)


def write(name, table):
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, name + ".json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump(table, f, indent=2)
        f.write("\n")


def main(jar):
    z = zipfile.ZipFile(jar)
    for mob, vanilla in MOBS.items():
        table = json.loads(z.read(f"data/minecraft/loot_table/entities/{vanilla}.json").decode("utf-8"))
        table["pools"] = table.get("pools", []) + [raw_pool(RAW_CHANCE)]
        table["random_sequence"] = f"nullspace:entities/{mob}"
        write(mob, table)
    path = os.path.join(OUT, "repair_bot.json")
    with open(path, encoding="utf-8") as f:
        bot = json.load(f)
    bot["pools"] = [p for p in bot.get("pools", []) if not is_raw_pool(p)] + [raw_pool(1.0)]
    write("repair_bot", bot)
    print("mob loot written")


if __name__ == "__main__":
    main(sys.argv[1])
