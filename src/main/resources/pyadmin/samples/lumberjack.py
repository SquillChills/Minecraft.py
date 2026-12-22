# Lumberjack: chop nearby logs and drop them in the nearest chest (if there is one).
while True:
    logs = npc.find("*_log", radius=20, limit=1)
    if not logs:
        npc.say("No more trees in range.")
        break
    lx, ly, lz = logs[0]
    try:
        npc.move_to(lx, ly, lz)
        npc.mine(lx, ly, lz)
    except NpcError as e:
        print("can't reach log:", e)
        npc.wait(1)

chests = npc.find("minecraft:chest", radius=24, limit=1)
if chests:
    cx, cy, cz = chests[0]
    npc.move_to(cx, cy, cz)
    n = npc.deposit(cx, cy, cz)
    print("deposited", n, "items")
else:
    print("Carrying:", npc.inventory())
