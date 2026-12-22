# Miner: dig a 1x2 tunnel eastwards, then grab every ore we can see nearby.
LENGTH = 24

x, y, z = pos()
say("Digging a %d block tunnel!" % LENGTH)

for i in range(1, LENGTH + 1):
    mine(x + i, y, z)        # feet level
    mine(x + i, y + 1, z)    # head level
    move_to(x + i, y, z)     # step into the gap

# Now look for ores within 16 blocks and fetch them.
for (ox, oy, oz) in find("*_ore", radius=16):
    try:
        move_to(ox, oy, oz)  # paths up to the ore
        mine(ox, oy, oz)
        print("mined", block_at(ox, oy, oz), "at", (ox, oy, oz))
    except NpcError as e:
        print("skipping ore at", (ox, oy, oz), "-", e)

print("Inventory:", inventory())
