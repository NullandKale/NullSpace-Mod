"""Writes the resources of the farm blocks: textures, models, blockstates, items, loot, recipes, recipe unlocks, the pickaxe tag and lang entries.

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
    for name in ('charcoal_block', 'mining_laser'):
        write_json(ASSETS / f'blockstates/{name}.json', {'variants': {'': {'model': f'nullspace:block/{name}'}}})
        write_json(ASSETS / f'items/{name}.json', {'model': {'type': 'minecraft:model', 'model': f'nullspace:block/{name}'}})
        loot(name)

    pickaxe_path = DATA / 'minecraft/tags/block/mineable/pickaxe.json'
    pickaxe = json.loads(pickaxe_path.read_text(encoding='utf-8'))
    for name in ('charcoal_block', 'mining_laser'):
        if f'nullspace:{name}' not in pickaxe['values']:
            pickaxe['values'].append(f'nullspace:{name}')
    pickaxe_path.write_text(json.dumps(pickaxe, indent=4) + '\n', encoding='utf-8', newline='\n')

    lang_path = ASSETS / 'lang/en_us.json'
    lang = json.loads(lang_path.read_text(encoding='utf-8'))
    lang.update({
        'block.nullspace.charcoal_block': 'Block of Charcoal',
        'block.nullspace.mining_laser': 'Mining Laser',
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
    print('farm resources written')


main()
