"""Writes the resources of the warp core and the breach monsters: textures, models, blockstates, the item, loot, the recipe, the pickaxe tag and lang entries.

The core is in src/main/java/com/nullandkale/nullspace/gameplay/warpcore/WarpCores.java. The breach slime and blaze textures are the violet stowaways'
in grey, tinted in a core's colour when drawn. Run from the repository root:
python scripts/art/build-warp-core-art.py
"""
from pathlib import Path
import json
import random
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
RES = ROOT / 'src/main/resources'
ASSETS = RES / 'assets/nullspace'
DATA = RES / 'data'

FRAME, FRAME_DARK, FRAME_LIGHT = (38, 32, 52), (22, 18, 32), (70, 62, 90)
GLASS = (150, 190, 205)
CORE, CORE_LIGHT, CORE_WHITE = (150, 70, 210), (205, 140, 255), (245, 225, 255)
ASH, ASH_DARK, ASH_LIGHT = (62, 58, 66), (36, 34, 40), (92, 88, 96)


def write_json(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n', encoding='utf-8', newline='\n')


def put(image, x, y, color):
    if 0 <= x < 16 and 0 <= y < 16:
        image.putpixel((x, y), tuple(color) + (255,))


def frame(seed):
    """Obsidian-dark plating with a bevelled edge: the core's casing."""
    random.seed(seed)
    image = Image.new('RGBA', (16, 16), FRAME + (255,))
    for y in range(16):
        for x in range(16):
            if random.random() < 0.2:
                put(image, x, y, random.choice((FRAME_DARK, FRAME_LIGHT)))
    for i in range(16):
        put(image, i, 0, FRAME_LIGHT)
        put(image, 0, i, FRAME_LIGHT)
        put(image, i, 15, FRAME_DARK)
        put(image, 15, i, FRAME_DARK)
    return image


def side(lit):
    """A tall glass window in the casing, with the star's light behind it, or the ash of a dead one with a crack across the glass."""
    image = frame(71 if lit else 72)
    random.seed(73)
    for y in range(3, 13):
        for x in range(4, 12):
            edge = x in (4, 11) or y in (3, 12)
            if edge:
                put(image, x, y, GLASS if lit else ASH_LIGHT)
                continue
            d = abs(x - 7.5) + abs(y - 7.5) * .6
            if lit:
                put(image, x, y, CORE_WHITE if d < 1.2 else CORE_LIGHT if d < 2.6 else CORE)
            else:
                put(image, x, y, ASH_DARK if random.random() < .35 else ASH)
    if not lit:
        for x, y in ((5, 4), (6, 5), (6, 6), (7, 7), (8, 7), (9, 8), (9, 9), (10, 10)):
            put(image, x, y, ASH_LIGHT)
    return image


def top(lit):
    """The beam's opening: a round glass port, bright when lit, dark when burnt out."""
    image = frame(81 if lit else 82)
    for y in range(16):
        for x in range(16):
            d = ((x - 7.5) ** 2 + (y - 7.5) ** 2) ** .5
            if d <= 5.5:
                if d > 4.6:
                    put(image, x, y, GLASS if lit else ASH_LIGHT)
                elif lit:
                    put(image, x, y, CORE_WHITE if d < 1.6 else CORE_LIGHT if d < 3.2 else CORE)
                else:
                    put(image, x, y, ASH_DARK if d < 2.2 else ASH)
    return image


def bottom():
    return frame(91)


def grey(source, target):
    """The violet texture in grey with its light and shade kept, scaled so that the brightest is near white: a tint then gives it any colour."""
    image = Image.open(source).convert('RGBA')
    pixels = image.load()
    width, height = image.size
    brightest = 1
    for y in range(height):
        for x in range(width):
            r, g, b, a = pixels[x, y]
            if a:
                brightest = max(brightest, int(.3 * r + .59 * g + .11 * b))
    for y in range(height):
        for x in range(width):
            r, g, b, a = pixels[x, y]
            v = min(255, int((.3 * r + .59 * g + .11 * b) * 235 / brightest))
            pixels[x, y] = (v, v, v, a)
    image.save(target)


def main():
    textures = ASSETS / 'textures/block'
    for name, make in (('warp_core_side', lambda: side(True)), ('warp_core_top', lambda: top(True)), ('warp_core_bottom', bottom), ('warp_core_burnt_side', lambda: side(False)), ('warp_core_burnt_top', lambda: top(False))):
        make().save(textures / f'{name}.png')
    entity = ASSETS / 'textures/entity'
    grey(entity / 'violet_slime.png', entity / 'breach_slime.png')
    grey(entity / 'violet_blaze.png', entity / 'breach_blaze.png')
    for model, prefix in (('warp_core', 'warp_core'), ('warp_core_burnt', 'warp_core_burnt')):
        write_json(ASSETS / f'models/block/{model}.json', {'parent': 'minecraft:block/cube_bottom_top', 'textures': {'top': f'nullspace:block/{prefix}_top', 'bottom': 'nullspace:block/warp_core_bottom', 'side': f'nullspace:block/{prefix}_side'}})
    write_json(ASSETS / 'blockstates/warp_core.json', {'variants': {'lit=true': {'model': 'nullspace:block/warp_core'}, 'lit=false': {'model': 'nullspace:block/warp_core_burnt'}}})
    write_json(ASSETS / 'items/warp_core.json', {'model': {
        'type': 'minecraft:select', 'property': 'minecraft:block_state', 'block_state_property': 'lit',
        'cases': [{'when': 'false', 'model': {'type': 'minecraft:model', 'model': 'nullspace:block/warp_core_burnt'}}],
        'fallback': {'type': 'minecraft:model', 'model': 'nullspace:block/warp_core'}}})
    # Broken out, a core keeps whether it is lit: a lit one keeps its nether star.
    write_json(DATA / 'nullspace/loot_table/blocks/warp_core.json', {
        'type': 'minecraft:block',
        'pools': [{'rolls': 1, 'entries': [{'type': 'minecraft:item', 'name': 'nullspace:warp_core', 'functions': [{'function': 'minecraft:copy_state', 'block': 'nullspace:warp_core', 'properties': ['lit']}]}]}]})
    # Crafted as a beacon is: glass over a nether star between machine casings, on obsidian.
    write_json(DATA / 'nullspace/recipe/warp_core.json', {
        'type': 'minecraft:crafting_shaped', 'category': 'misc', 'pattern': ['GGG', 'CNC', 'OOO'],
        'key': {'G': 'minecraft:glass', 'C': 'nullspace:machine_casing', 'N': 'minecraft:nether_star', 'O': 'minecraft:obsidian'},
        'result': {'id': 'nullspace:warp_core', 'count': 1}})
    tag_path = DATA / 'minecraft/tags/block/mineable/pickaxe.json'
    tag = json.loads(tag_path.read_text(encoding='utf-8'))
    if 'nullspace:warp_core' not in tag['values']:
        tag['values'].append('nullspace:warp_core')
        tag_path.write_text(json.dumps(tag, indent=4, ensure_ascii=False) + '\n', encoding='utf-8', newline='\n')
    lang_path = ASSETS / 'lang/en_us.json'
    lang = json.loads(lang_path.read_text(encoding='utf-8'))
    lang.update({'block.nullspace.warp_core': 'Warp Core', 'block.nullspace.warp_core.burnt': 'Burnt-out Warp Core'})
    lang_path.write_text(json.dumps(lang, indent=2, ensure_ascii=False) + '\n', encoding='utf-8', newline='\n')
    print('warp core resources written')


main()
