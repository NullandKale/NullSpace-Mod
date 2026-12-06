"""Writes the resources of the farm blocks, the Cargo Scoop, the drone and the Pad Package: textures, models, blockstates, items, loot, recipes, recipe unlocks and lang entries.

The blocks are in src/main/java/com/nullandkale/nullspace/gameplay/farms/FarmBlocks.java and the design in docs/design/planet-farms.md. The farm recipes
unlock when the player first picks up a green gem (a charcoal block's when they pick up charcoal), as vanilla recipes appear with an ingredient. Run from the
repository root:
python scripts/art/build-farm-art.py
"""
from pathlib import Path
import json
import random
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / 'src/main/resources'
ASSETS = RES / 'assets/nullspace'
DATA = RES / 'data'

STEEL, STEEL_DARK, STEEL_LIGHT, PLATE = (112, 118, 128), (72, 77, 86), (156, 162, 172), (46, 50, 58)
WARN, WARN_DARK = (214, 168, 42), (36, 34, 30)
BEAM, BEAM_LIGHT, BEAM_DARK = (255, 92, 60), (255, 196, 150), (150, 32, 24)
LEAF, LEAF_DARK, LEAF_LIGHT, BARK = (86, 160, 62), (46, 98, 40), (150, 210, 110), (104, 76, 46)
ROCK, ROCK_DARK, COPPER = (138, 122, 108), (82, 72, 64), (196, 112, 72)


def write_json(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2) + '\n', encoding='utf-8', newline='\n')


def put(image, x, y, color):
    if 0 <= x < 16 and 0 <= y < 16:
        image.putpixel((x, y), tuple(color) + (255,))


def save(image, name):
    path = ASSETS / f'textures/block/{name}.png'
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path)


def plated(seed):
    """Brushed steel with a bevelled edge and a rivet in each corner (the defence blocks' plate)."""
    random.seed(seed)
    image = Image.new('RGBA', (16, 16), STEEL + (255,))
    for y in range(16):
        for x in range(16):
            if random.random() < 0.18:
                put(image, x, y, random.choice((STEEL_DARK, STEEL_LIGHT)))
    for i in range(16):
        put(image, i, 0, STEEL_LIGHT)
        put(image, 0, i, STEEL_LIGHT)
        put(image, i, 15, PLATE)
        put(image, 15, i, PLATE)
    for x, y in ((2, 2), (13, 2), (2, 13), (13, 13)):
        put(image, x, y, PLATE)
    return image


def charcoal_block():
    """Packed charcoal: a dark, slightly brown grain with the lumps' edges catching the light, unlike coal's flat black."""
    random.seed(9)
    base, dark, light, brown = (40, 37, 34), (24, 22, 20), (70, 64, 58), (58, 46, 36)
    image = Image.new('RGBA', (16, 16), base + (255,))
    for y in range(16):
        for x in range(16):
            roll = random.random()
            put(image, x, y, dark if roll < .3 else brown if roll < .45 else light if roll < .55 else base)
    # Lumps: short bright strokes along their upper edges, the grain of split wood.
    for _ in range(9):
        x, y = random.randrange(16), random.randrange(16)
        for i in range(random.randrange(2, 5)):
            put(image, (x + i) % 16, y, light)
            put(image, (x + i) % 16, (y + 1) % 16, dark)
    return image


def laser_side():
    """The housing: plate with a black and yellow warning band round the middle and a vent above it."""
    image = plated(61)
    for y in range(9, 12):
        for x in range(16):
            put(image, x, y, WARN if (x + y) % 4 < 2 else WARN_DARK)
    for x in range(3, 13):
        put(image, x, 4, PLATE)
        put(image, x, 6, PLATE)
    for x in range(3, 13, 2):
        put(image, x, 5, STEEL_DARK)
    return image


def laser_top():
    """The top, where the output chest stands: a hatch framed by plate, with a lamp in one corner."""
    image = plated(63)
    for y in range(3, 13):
        for x in range(3, 13):
            put(image, x, y, STEEL_DARK if x in (3, 12) or y in (3, 12) else STEEL)
    for x in range(4, 12):
        put(image, x, 8, PLATE)
    put(image, 13, 13, BEAM)
    return image


def laser_bottom():
    """The emitter: a lens ringed in plate, glowing at its centre."""
    image = plated(67)
    for y in range(16):
        for x in range(16):
            d = ((x - 7.5) ** 2 + (y - 7.5) ** 2) ** .5
            if d <= 6:
                put(image, x, y, PLATE if d > 5 else STEEL_DARK if d > 3.6 else BEAM_DARK if d > 2.4 else BEAM if d > 1.2 else BEAM_LIGHT)
    return image


def tree_farm_side():
    """The housing: the laser's plate with a green band where the laser has its warning stripes, and a hatch the drones leave by."""
    image = plated(71)
    for y in range(9, 12):
        for x in range(16):
            put(image, x, y, LEAF if (x + y) % 4 < 2 else LEAF_DARK)
    for y in range(3, 8):
        for x in range(5, 11):
            put(image, x, y, PLATE if x in (5, 10) or y in (3, 7) else STEEL_DARK)
    return image


def tree_farm_top():
    """The top: a sapling under glass, the farm's mark, framed by plate."""
    image = plated(73)
    for y in range(3, 13):
        for x in range(3, 13):
            put(image, x, y, PLATE if x in (3, 12) or y in (3, 12) else (40, 62, 52))
    for y in range(8, 12):
        put(image, 7, y, BARK)
        put(image, 8, y, BARK)
    for x, y in ((6, 5), (7, 4), (8, 4), (9, 5), (5, 6), (6, 6), (7, 5), (8, 5), (9, 6), (10, 6), (6, 7), (7, 6), (8, 6), (9, 7), (7, 7), (8, 7)):
        put(image, x, y, LEAF_LIGHT if y < 6 else LEAF)
    return image


def scoop_side():
    """The housing: plate with a copper band, the colour of its hopper, and a gauge of the hold's fill above it."""
    image = plated(79)
    for y in range(9, 12):
        for x in range(16):
            put(image, x, y, COPPER if (x + y) % 4 < 2 else ROCK_DARK)
    for x in range(3, 13):
        put(image, x, 4, PLATE)
        put(image, x, 6, PLATE)
        put(image, x, 5, ROCK if x < 9 else STEEL_DARK)
    return image


def scoop_top():
    """The mouth: a funnel of rings narrowing to a dark throat, a rock fragment falling in."""
    image = plated(83)
    for y in range(16):
        for x in range(16):
            d = max(abs(x - 7.5), abs(y - 7.5))
            if d <= 6:
                put(image, x, y, PLATE if d > 5 else STEEL_DARK if d > 3.5 else COPPER if d > 2.5 else (24, 24, 28))
    for x, y in ((6, 6), (7, 6), (6, 7), (8, 8)):
        put(image, x, y, ROCK)
    return image


def drone_item():
    """The drone as an item: the repair bot's boxy hull and antenna, white and green, with its green eye."""
    image = Image.new('RGBA', (16, 16), (0, 0, 0, 0))
    hull, hull_dark, hull_light = (214, 220, 206), (150, 158, 146), (240, 244, 234)
    for y in range(5, 13):
        for x in range(4, 12):
            put(image, x, y, hull_light if y == 5 or x == 4 else hull_dark if y == 12 or x == 11 else hull)
    for x in range(5, 11):
        put(image, x, 10, LEAF_DARK if x in (5, 10) else LEAF)
    for x in range(6, 10):
        put(image, x, 8, (28, 30, 32))
    put(image, 7, 8, LEAF_LIGHT)
    put(image, 8, 8, LEAF_LIGHT)
    for y in range(2, 5):
        put(image, 8, y, hull_dark)
    put(image, 8, 1, LEAF_LIGHT)
    for y in (8, 9):
        put(image, 2, y, hull_dark)
        put(image, 3, y, hull)
        put(image, 12, y, hull)
        put(image, 13, y, hull_dark)
    return image


def pad_package_item():
    """The Pad Package: a crate of steel plate with warning-striped corners and a landing pad's ring, cobblestone grey round a dirt floor, on its face."""
    image = Image.new('RGBA', (16, 16), (0, 0, 0, 0))
    for y in range(3, 15):
        for x in range(1, 15):
            put(image, x, y, STEEL_LIGHT if y == 3 or x == 1 else PLATE if y == 14 or x == 14 else STEEL)
    for x, y in ((1, 3), (2, 3), (1, 4), (14, 3), (13, 3), (14, 4), (1, 14), (2, 14), (1, 13), (14, 14), (13, 14), (14, 13)):
        put(image, x, y, WARN if (x + y) % 2 == 0 else WARN_DARK)
    for y in range(5, 13):
        for x in range(4, 12):
            ring = x in (4, 11) or y in (5, 12)
            put(image, x, y, (128, 128, 128) if ring else (134, 96, 67))
    put(image, 4, 8, (52, 54, 60))
    for x in range(5, 11):
        put(image, x, 1, STEEL_DARK)
        put(image, x, 2, STEEL)
    put(image, 4, 2, STEEL_DARK)
    put(image, 11, 2, STEEL_DARK)
    return image


def drone_entity():
    """The drone's skin: the repair bot's texture with its grey hull whitened and its orange tools, lamp and blue lens turned the farm's green."""
    source = Image.open(ASSETS / 'textures/entity/repair_bot.png').convert('RGBA')
    image = Image.new('RGBA', source.size, (0, 0, 0, 0))
    for y in range(source.height):
        for x in range(source.width):
            r, g, b, a = source.getpixel((x, y))
            if a == 0:
                continue
            light = (r + g + b) / 3
            if r > g + 50 or b > r + 40:
                t = min(1, light / 160)
                color = tuple(int(LEAF_DARK[i] + (LEAF_LIGHT[i] - LEAF_DARK[i]) * t) for i in range(3))
            else:
                t = light / 255
                color = (int(60 + 180 * t), int(64 + 184 * t), int(58 + 170 * t))
            image.putpixel((x, y), color + (a,))
    return image


def loot(name):
    write_json(DATA / f'nullspace/loot_table/blocks/{name}.json', {
        'type': 'minecraft:block',
        'pools': [{'rolls': 1, 'entries': [{'type': 'minecraft:item', 'name': f'nullspace:{name}'}], 'conditions': [{'condition': 'minecraft:survives_explosion'}]}]})


def unlock(name, item):
    """The recipe appears in the book when the player first holds the item, as with the ship's recipes."""
    write_json(DATA / f'nullspace/advancement/recipes/farm/{name}.json', {
        'parent': 'minecraft:recipes/root',
        'criteria': {
            'has_ingredient': {'trigger': 'minecraft:inventory_changed', 'conditions': {'items': [{'items': item}]}},
            'has_the_recipe': {'trigger': 'minecraft:recipe_unlocked', 'conditions': {'recipes': f'nullspace:{name}'}}},
        'requirements': [['has_ingredient', 'has_the_recipe']],
        'rewards': {'recipes': [f'nullspace:{name}']}})


def main():
    save(charcoal_block(), 'charcoal_block')
    write_json(ASSETS / 'models/block/charcoal_block.json', {'parent': 'minecraft:block/cube_all', 'textures': {'all': 'nullspace:block/charcoal_block'}})
    save(laser_side(), 'mining_laser_side')
    save(laser_top(), 'mining_laser_top')
    save(laser_bottom(), 'mining_laser_bottom')
    write_json(ASSETS / 'models/block/mining_laser.json', {'parent': 'minecraft:block/cube_bottom_top', 'textures': {
        'top': 'nullspace:block/mining_laser_top', 'bottom': 'nullspace:block/mining_laser_bottom', 'side': 'nullspace:block/mining_laser_side'}})
    save(tree_farm_side(), 'tree_farm_side')
    save(tree_farm_top(), 'tree_farm_top')
    write_json(ASSETS / 'models/block/tree_farm.json', {'parent': 'minecraft:block/cube_bottom_top', 'textures': {
        'top': 'nullspace:block/tree_farm_top', 'bottom': 'nullspace:block/mining_laser_top', 'side': 'nullspace:block/tree_farm_side'}})
    save(scoop_side(), 'cargo_scoop_side')
    save(scoop_top(), 'cargo_scoop_top')
    write_json(ASSETS / 'models/block/cargo_scoop.json', {'parent': 'minecraft:block/cube_bottom_top', 'textures': {
        'top': 'nullspace:block/cargo_scoop_top', 'bottom': 'nullspace:block/mining_laser_top', 'side': 'nullspace:block/cargo_scoop_side'}})
    for name in ('charcoal_block', 'mining_laser', 'tree_farm', 'cargo_scoop'):
        write_json(ASSETS / f'blockstates/{name}.json', {'variants': {'': {'model': f'nullspace:block/{name}'}}})
        write_json(ASSETS / f'items/{name}.json', {'model': {'type': 'minecraft:model', 'model': f'nullspace:block/{name}'}})
        loot(name)

    # Their pickaxe tag entries are generated with the rest of the tag (gradle/content-assets.gradle).

    item_path = ASSETS / 'textures/item/drone.png'
    drone_item().save(item_path)
    drone_entity().save(ASSETS / 'textures/entity/drone.png')
    write_json(ASSETS / 'models/item/drone.json', {'parent': 'minecraft:item/generated', 'textures': {'layer0': 'nullspace:item/drone'}})
    write_json(ASSETS / 'items/drone.json', {'model': {'type': 'minecraft:model', 'model': 'nullspace:item/drone'}})
    pad_package_item().save(ASSETS / 'textures/item/pad_package.png')
    write_json(ASSETS / 'models/item/pad_package.json', {'parent': 'minecraft:item/generated', 'textures': {'layer0': 'nullspace:item/pad_package'}})
    write_json(ASSETS / 'items/pad_package.json', {'model': {'type': 'minecraft:model', 'model': 'nullspace:item/pad_package'}})

    lang_path = ASSETS / 'lang/en_us.json'
    lang = json.loads(lang_path.read_text(encoding='utf-8'))
    lang.update({
        'block.nullspace.charcoal_block': 'Block of Charcoal',
        'block.nullspace.mining_laser': 'Mining Laser',
        'block.nullspace.tree_farm': 'Tree Farm',
        'block.nullspace.cargo_scoop': 'Cargo Scoop',
        'item.nullspace.drone': 'Drone',
        'entity.nullspace.drone': 'Drone',
        'item.nullspace.pad_package': 'Pad Package',
        'gamerule.nullspace.chunk_loaded_machines': 'Chunk-loaded farm machines per player',
        'gamerule.nullspace.chunk_loaded_machines.description': 'How many farm machines each player may keep running with nobody near, on a server. 0 turns machine chunk loading off.'})
    lang_path.write_text(json.dumps(lang, indent=2) + '\n', encoding='utf-8', newline='\n')

    # Nine charcoal make a block and a block makes nine charcoal, as with coal.
    write_json(DATA / 'nullspace/recipe/charcoal_block.json', {
        'type': 'minecraft:crafting_shaped', 'category': 'building', 'pattern': ['###', '###', '###'],
        'key': {'#': 'minecraft:charcoal'}, 'result': {'id': 'nullspace:charcoal_block', 'count': 1}})
    write_json(DATA / 'nullspace/recipe/charcoal_from_block.json', {
        'type': 'minecraft:crafting_shapeless', 'category': 'misc',
        'ingredients': ['nullspace:charcoal_block'], 'result': {'id': 'minecraft:charcoal', 'count': 9}})
    unlock('charcoal_block', 'minecraft:charcoal')
    # The laser is expensive: a green gem block (nine gems) over a dispenser, in an iron block's housing with redstone.
    write_json(DATA / 'nullspace/recipe/mining_laser.json', {
        'type': 'minecraft:crafting_shaped', 'category': 'misc', 'pattern': ['RGR', 'IDI', 'RCR'],
        'key': {'G': 'nullspace:green_gem_block', 'I': 'minecraft:iron_block', 'D': 'minecraft:dispenser', 'R': 'minecraft:redstone', 'C': 'nullspace:circuit_board'},
        'result': {'id': 'nullspace:mining_laser', 'count': 1}})
    unlock('mining_laser', 'nullspace:green_gem')
    # A tree farm takes one gem, in a housing of iron and copper over the hopper its drones unload through.
    write_json(DATA / 'nullspace/recipe/tree_farm.json', {
        'type': 'minecraft:crafting_shaped', 'category': 'misc', 'pattern': ['ICI', 'CGC', 'IHI'],
        'key': {'G': 'nullspace:green_gem', 'I': 'minecraft:iron_ingot', 'C': 'minecraft:copper_ingot', 'H': 'minecraft:hopper'},
        'result': {'id': 'nullspace:tree_farm', 'count': 1}})
    unlock('tree_farm', 'nullspace:green_gem')
    # A scoop takes one gem, under the hopper its mouth is, in a copper body.
    write_json(DATA / 'nullspace/recipe/cargo_scoop.json', {
        'type': 'minecraft:crafting_shaped', 'category': 'misc', 'pattern': ['IHI', 'CGC', 'CCC'],
        'key': {'G': 'nullspace:green_gem', 'I': 'minecraft:iron_ingot', 'C': 'minecraft:copper_ingot', 'H': 'minecraft:hopper'},
        'result': {'id': 'nullspace:cargo_scoop', 'count': 1}})
    unlock('cargo_scoop', 'nullspace:green_gem')
    # A drone takes no gem: copper round a glass eye, with redstone for its mind.
    write_json(DATA / 'nullspace/recipe/drone.json', {
        'type': 'minecraft:crafting_shaped', 'category': 'misc', 'pattern': ['CGC', 'CRC'],
        'key': {'G': 'minecraft:glass', 'C': 'minecraft:copper_ingot', 'R': 'minecraft:redstone'},
        'result': {'id': 'nullspace:drone', 'count': 1}})
    unlock('drone', 'nullspace:green_gem')
    print('farm resources written')


main()
