# Miner: dig a 1x2 tunnel eastwards, then grab every ore we can see nearby.
LENGTH = 24

x, y, z = npc.pos()
npc.say("Digging a %d block tunnel!" % LENGTH)

for i in range(1, LENGTH + 1):
    npc.mine(x + i, y, z)        # feet level
    npc.mine(x + i, y + 1, z)    # head level
    npc.move_to(x + i, y, z)     # step into the gap

# Now look for ores within 16 blocks and fetch them.
for (ox, oy, oz) in npc.find("*_ore", radius=16):
    try:
        npc.move_to(ox, oy, oz)  # paths up to the ore
        npc.mine(ox, oy, oz)
        print("mined", npc.block_at(ox, oy, oz), "at", (ox, oy, oz))
    except NpcError as e:
        print("skipping ore at", (ox, oy, oz), "-", e)

print("Inventory:", npc.inventory())
