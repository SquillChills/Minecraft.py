# Miner: dig a shaft down, tunnel east underground, then fetch any ores we can see.
# (Mining air does nothing, so on open ground you have to dig *into* the terrain first.)
# Tip: a pickaxe in the inventory makes stone much faster - try craft("wooden_pickaxe") first.
DEPTH = 3
LENGTH = 8

x, y, z = pos()
say("Digging down %d blocks" % DEPTH)

for d in range(1, DEPTH + 1):
    mine(x, y - d, z)         # the block under our feet
    goto(x, y - d, z)         # drop into the hole

y = y - DEPTH
say("Tunnelling east")
for i in range(1, LENGTH + 1):
    try:
        mine(x + i, y, z)         # feet level
        mine(x + i, y + 1, z)     # head level
        pickup()                  # mined blocks drop on the ground
        goto(x + i, y, z)         # step into the gap
    except NpcError as e:
        print("tunnel stopped:", e)
        break

# Now look for ores within 16 blocks and fetch them.
for (ox, oy, oz) in blocks("*_ore", radius=16):
    try:
        goto(ox, oy, oz)  # paths up to the ore
        got = mine(ox, oy, oz)
        pickup()
        if got:
            print("mined", got, "at", (ox, oy, oz))
    except NpcError as e:
        print("skipping ore at", (ox, oy, oz), "-", e)

print("Inventory:", inventory())
