#!/usr/bin/env python3
"""Generates the Minecraft.py advancement tab (data/minecraft_py/advancement/**).

Every advancement is "get this item", so a worker earns it just by mining, crafting, smelting or hunting it - the mod fires the
vanilla inventory_changed trigger for the admin player when a worker carries a new item. Credits (see Progress.java):
task = 1, goal = 3, challenge = 5.
Run:  python tools/gen_advancements.py
"""
import json, os, shutil

OUT = os.path.join(os.path.dirname(__file__), '..', 'src', 'main', 'resources', 'data', 'minecraft_py', 'advancement')

# (path, parent path or None, item or #tag, title, description, icon item, frame)
A = [
 # ---- woodwork
 ('wood/timber', 'root', '#minecraft:logs', 'Timber!', 'Chop down a tree: mine a log and pickup() the drop.', 'oak_log', 'task'),
 ('wood/dirt', 'root', 'dirt', 'Dirty Business', 'Dig up a block of dirt.', 'dirt', 'task'),
 ('wood/sapling', 'wood/timber', '#minecraft:saplings', 'Future Forest', 'Break leaves until a sapling drops.', 'oak_sapling', 'task'),
 ('wood/planks', 'wood/timber', '#minecraft:planks', 'Plank You Very Much', 'Craft planks from a log.', 'oak_planks', 'task'),
 ('wood/sticks', 'wood/planks', 'stick', 'Sticks and Stones', 'Craft some sticks.', 'stick', 'task'),
 ('wood/table', 'wood/planks', 'crafting_table', 'Workbench', 'Craft a crafting table. Bigger recipes need one within 6 blocks.', 'crafting_table', 'task'),
 ('wood/wooden_pickaxe', 'wood/table', 'wooden_pickaxe', 'Tooling Up', 'Craft a wooden pickaxe: it is the key to stone.', 'wooden_pickaxe', 'task'),
 ('wood/wooden_sword', 'wood/table', 'wooden_sword', 'Splinter Blade', 'Craft a wooden sword.', 'wooden_sword', 'task'),
 ('wood/chest', 'wood/table', 'chest', 'Storage Solutions', 'Craft a chest to store things in.', 'chest', 'task'),
 ('wood/ladder', 'wood/sticks', 'ladder', 'Climb Every Mountain', 'Craft a ladder.', 'ladder', 'task'),
 ('wood/door', 'wood/planks', '#minecraft:wooden_doors', 'Open Door Policy', 'Craft a wooden door.', 'oak_door', 'task'),
 # ---- stonework
 ('stone/cobble', 'wood/wooden_pickaxe', 'cobblestone', 'Cobble Collector', 'Mine stone with a pickaxe to get cobblestone.', 'cobblestone', 'task'),
 ('stone/furnace', 'stone/cobble', 'furnace', 'Kiln Time', 'Craft a furnace from 8 cobblestone.', 'furnace', 'task'),
 ('stone/coal', 'stone/cobble', 'coal', 'Black Gold', 'Mine coal ore.', 'coal', 'task'),
 ('stone/torch', 'stone/coal', 'torch', 'Let There Be Light', 'Craft torches from coal and sticks.', 'torch', 'task'),
 ('stone/stone_axe', 'stone/cobble', 'stone_axe', 'Axe to Grind', 'Craft a stone axe.', 'stone_axe', 'task'),
 ('stone/stone_sword', 'stone/cobble', 'stone_sword', 'Rock Solid', 'Craft a stone sword.', 'stone_sword', 'task'),
 ('stone/andesite', 'stone/cobble', 'andesite', 'Rock Collector', 'Mine some andesite.', 'andesite', 'task'),
 ('stone/granite', 'stone/cobble', 'granite', 'Granite Gazer', 'Mine some granite.', 'granite', 'task'),
 ('stone/diorite', 'stone/cobble', 'diorite', 'Diorite Dreams', 'Mine some diorite.', 'diorite', 'task'),
 ('stone/gravel', 'wood/dirt', 'gravel', 'Gravel Pit', 'Dig up some gravel.', 'gravel', 'task'),
 ('stone/flint', 'stone/gravel', 'flint', 'Flint Knapper', 'Dig gravel until it drops flint.', 'flint', 'task'),
 ('stone/sand', 'wood/dirt', 'sand', 'Sandbox', 'Dig up some sand.', 'sand', 'task'),
 ('stone/glass', 'stone/sand', 'glass', 'Clear View', 'Smelt sand in a furnace to get glass.', 'glass', 'task'),
 ('stone/smooth_stone', 'stone/furnace', 'smooth_stone', 'Smooth Operator', 'Smelt cobblestone into stone, then stone into smooth stone.', 'smooth_stone', 'task'),
 ('stone/stone_bricks', 'stone/furnace', 'stone_bricks', 'Brick by Brick', 'Craft stone bricks from stone.', 'stone_bricks', 'task'),
 ('stone/clay', 'stone/sand', 'clay_ball', 'Clay Pit', 'Dig up clay.', 'clay_ball', 'task'),
 ('stone/brick', 'stone/clay', 'brick', 'Brickwork', 'Smelt a clay ball into a brick.', 'brick', 'task'),
 # ---- ore & metal
 ('ore/raw_copper', 'stone/furnace', 'raw_copper', 'Copper Top', 'Mine copper ore.', 'raw_copper', 'task'),
 ('ore/copper_ingot', 'ore/raw_copper', 'copper_ingot', 'Copper Age', 'Smelt raw copper into an ingot.', 'copper_ingot', 'task'),
 ('ore/raw_iron', 'stone/furnace', 'raw_iron', 'Iron in the Rough', 'Mine iron ore with a stone pickaxe.', 'raw_iron', 'task'),
 ('ore/bucket', 'ore/raw_iron', 'bucket', 'Bucket Brigade', 'Craft a bucket from 3 iron ingots.', 'bucket', 'task'),
 ('ore/shield', 'ore/raw_iron', 'shield', 'Shields Up', 'Craft a shield from planks and an iron ingot.', 'shield', 'task'),
 ('ore/shears', 'ore/raw_iron', 'shears', 'Snip Snip', 'Craft shears.', 'shears', 'task'),
 ('ore/iron_sword', 'ore/raw_iron', 'iron_sword', 'Iron Edge', 'Craft an iron sword.', 'iron_sword', 'task'),
 ('ore/iron_axe', 'ore/raw_iron', 'iron_axe', 'Iron Lumberjack', 'Craft an iron axe.', 'iron_axe', 'task'),
 ('ore/iron_hoe', 'ore/raw_iron', 'iron_hoe', 'Iron Farmer', 'Craft an iron hoe.', 'iron_hoe', 'task'),
 ('ore/iron_helmet', 'ore/raw_iron', 'iron_helmet', 'Iron Hat', 'Craft an iron helmet.', 'iron_helmet', 'task'),
 ('ore/iron_chestplate', 'ore/raw_iron', 'iron_chestplate', 'Iron Chest', 'Craft an iron chestplate.', 'iron_chestplate', 'task'),
 ('ore/iron_leggings', 'ore/raw_iron', 'iron_leggings', 'Iron Pants', 'Craft iron leggings.', 'iron_leggings', 'task'),
 ('ore/iron_boots', 'ore/raw_iron', 'iron_boots', 'Iron Steps', 'Craft iron boots.', 'iron_boots', 'task'),
 ('ore/iron_block', 'ore/raw_iron', 'iron_block', 'Block of Iron', 'Craft a block of iron from 9 ingots.', 'iron_block', 'goal'),
 ('ore/raw_gold', 'ore/raw_iron', 'raw_gold', 'Fool\'s Gold?', 'Mine gold ore with an iron pickaxe.', 'raw_gold', 'task'),
 ('ore/gold_ingot', 'ore/raw_gold', 'gold_ingot', 'Golden Touch', 'Smelt raw gold into an ingot.', 'gold_ingot', 'task'),
 ('ore/redstone', 'ore/raw_iron', 'redstone', 'Dust Bowl', 'Mine redstone ore with an iron pickaxe.', 'redstone', 'task'),
 ('ore/lapis', 'ore/raw_iron', 'lapis_lazuli', 'Blue Gold', 'Mine lapis lazuli ore.', 'lapis_lazuli', 'task'),
 ('ore/compass', 'ore/redstone', 'compass', 'True North', 'Craft a compass from iron and redstone.', 'compass', 'task'),
 ('ore/piston', 'ore/redstone', 'piston', 'Push It', 'Craft a piston.', 'piston', 'task'),
 ('ore/hopper', 'ore/redstone', 'hopper', 'Hop To It', 'Craft a hopper.', 'hopper', 'task'),
 ('ore/emerald', 'ore/raw_iron', 'emerald', 'Emerald City', 'Mine an emerald from a mountain biome.', 'emerald', 'goal'),
 ('ore/diamond_pickaxe', 'ore/raw_iron', 'diamond_pickaxe', 'Diamond Pickaxe', 'Craft a diamond pickaxe.', 'diamond_pickaxe', 'goal'),
 ('ore/diamond_sword', 'ore/raw_iron', 'diamond_sword', 'Diamond Edge', 'Craft a diamond sword.', 'diamond_sword', 'goal'),
 ('ore/diamond_axe', 'ore/raw_iron', 'diamond_axe', 'Diamond Lumberjack', 'Craft a diamond axe.', 'diamond_axe', 'goal'),
 ('ore/diamond_hoe', 'ore/raw_iron', 'diamond_hoe', 'Diamond Farmer', 'Craft a diamond hoe.', 'diamond_hoe', 'goal'),
 ('ore/diamond_helmet', 'ore/raw_iron', 'diamond_helmet', 'Diamond Hat', 'Craft a diamond helmet.', 'diamond_helmet', 'goal'),
 ('ore/diamond_chestplate', 'ore/raw_iron', 'diamond_chestplate', 'Diamond Chest', 'Craft a diamond chestplate.', 'diamond_chestplate', 'goal'),
 ('ore/diamond_leggings', 'ore/raw_iron', 'diamond_leggings', 'Diamond Pants', 'Craft diamond leggings.', 'diamond_leggings', 'goal'),
 ('ore/diamond_boots', 'ore/raw_iron', 'diamond_boots', 'Diamond Steps', 'Craft diamond boots.', 'diamond_boots', 'goal'),
 ('ore/diamond_block', 'ore/diamond_pickaxe', 'diamond_block', 'Block of Diamonds', 'Craft a block of diamond from 9 diamonds.', 'diamond_block', 'challenge'),
 ('ore/enchanting_table', 'ore/diamond_pickaxe', 'enchanting_table', 'Enchanter', 'Craft an enchanting table: it needs obsidian, a book and diamonds.', 'enchanting_table', 'challenge'),
 # ---- farming
 ('farm/wooden_hoe', 'wood/table', 'wooden_hoe', 'Tilling Tool', 'Craft a hoe so a worker can till() soil.', 'wooden_hoe', 'task'),
 ('farm/seeds', 'wood/dirt', 'wheat_seeds', 'Seed Collector', 'Break tall grass until seeds drop.', 'wheat_seeds', 'task'),
 ('farm/apple', 'wood/timber', 'apple', 'An Apple a Day', 'Break oak leaves until an apple drops.', 'apple', 'task'),
 ('farm/wheat', 'farm/seeds', 'wheat', 'Golden Grain', 'Plant seeds on tilled soil and harvest ripe wheat.', 'wheat', 'task'),
 ('farm/bread', 'farm/wheat', 'bread', 'Daily Bread', 'Craft bread from 3 wheat.', 'bread', 'task'),
 ('farm/hay_block', 'farm/wheat', 'hay_block', 'Hay There', 'Craft a hay bale from 9 wheat.', 'hay_block', 'goal'),
 ('farm/sugar_cane', 'farm/wheat', 'sugar_cane', 'Sweet Reeds', 'Harvest sugar cane near water.', 'sugar_cane', 'task'),
 ('farm/paper', 'farm/sugar_cane', 'paper', 'Paper Trail', 'Craft paper from sugar cane.', 'paper', 'task'),
 ('farm/book', 'farm/paper', 'book', 'Bookworm', 'Craft a book from paper and leather.', 'book', 'task'),
 ('farm/bookshelf', 'farm/book', 'bookshelf', 'Library Card', 'Craft a bookshelf.', 'bookshelf', 'goal'),
 # ---- hunting
 ('hunt/beef', 'stone/stone_sword', 'beef', 'Cow Tipper', 'Attack a cow, then pickup() the beef.', 'beef', 'task'),
 ('hunt/cooked_beef', 'hunt/beef', 'cooked_beef', 'Steak Night', 'Smelt raw beef in a furnace.', 'cooked_beef', 'task'),
 ('hunt/leather', 'hunt/beef', 'leather', 'Hide and Seek', 'Collect leather from a cow.', 'leather', 'task'),
 ('hunt/leather_chestplate', 'hunt/leather', 'leather_chestplate', 'Leather Jacket', 'Craft a leather tunic.', 'leather_chestplate', 'task'),
 ('hunt/porkchop', 'stone/stone_sword', 'porkchop', 'This Little Piggy', 'Hunt a pig.', 'porkchop', 'task'),
 ('hunt/chicken', 'stone/stone_sword', 'chicken', 'Winner Winner', 'Hunt a chicken.', 'chicken', 'task'),
 ('hunt/feather', 'hunt/chicken', 'feather', 'Light as a Feather', 'Collect a feather from a chicken.', 'feather', 'task'),
 ('hunt/wool', 'ore/shears', '#minecraft:wool', 'Shear Luck', 'Collect wool from a sheep.', 'white_wool', 'task'),
 ('hunt/string', 'stone/stone_sword', 'string', 'String Theory', 'Collect string from a spider.', 'string', 'task'),
 ('hunt/bone', 'stone/stone_sword', 'bone', 'Bone Collector', 'Collect a bone from a skeleton.', 'bone', 'task'),
 ('hunt/gunpowder', 'stone/stone_sword', 'gunpowder', 'Boom Material', 'Collect gunpowder from a creeper.', 'gunpowder', 'task'),
 ('hunt/bow', 'hunt/string', 'bow', 'Archer', 'Craft a bow from sticks and string.', 'bow', 'task'),
]

def ref(s): return {'items': s if s.startswith('#') else 'minecraft:' + s}

def main():
    if os.path.isdir(OUT): shutil.rmtree(OUT)
    paths = {a[0] for a in A}
    def write(path, obj):
        f = os.path.join(OUT, path + '.json')
        os.makedirs(os.path.dirname(f), exist_ok=True)
        with open(f, 'w', encoding='utf-8') as fh: json.dump(obj, fh, indent=2)
    write('root', {
        'criteria': {'start': {'trigger': 'minecraft:tick'}},
        'display': {'title': 'Minecraft.py', 'description': 'Your workers earn advancements for you. Credits buy things in the Unlock Tree.',
                    'icon': {'id': 'minecraft:command_block'}, 'background': 'minecraft:gui/advancements/backgrounds/stone',
                    'show_toast': False, 'announce_to_chat': False},
        'requirements': [['start']]})
    for path, parent, item, title, desc, icon, frame in A:
        assert parent == 'root' or parent in paths, (path, parent)
        write(path, {
            'parent': 'minecraft_py:' + parent,
            'criteria': {'get_item': {'trigger': 'minecraft:inventory_changed', 'conditions': {'items': [ref(item)]}}},
            'display': {'title': title, 'description': desc, 'icon': {'id': 'minecraft:' + icon}, 'frame': frame,
                        'show_toast': True, 'announce_to_chat': False},
            'requirements': [['get_item']]})
    print(len(A), 'advancements written to', os.path.normpath(OUT))

main()
