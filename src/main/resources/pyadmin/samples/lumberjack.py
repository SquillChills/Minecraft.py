# Lumberjack: chop nearby logs and drop them in the nearest chest (if there is one).
while True:
    logs = find("*_log", radius=20, limit=1)
    if not logs:
        say("No more trees in range.")
        break
    lx, ly, lz = logs[0]
    try:
        move_to(lx, ly, lz)
        mine(lx, ly, lz)
    except NpcError as e:
        print("can't reach log:", e)
        wait(1)

chests = find("minecraft:chest", radius=24, limit=1)
if chests:
    cx, cy, cz = chests[0]
    move_to(cx, cy, cz)
    n = deposit(cx, cy, cz)
    print("deposited", n, "items")
else:
    print("Carrying:", inventory())
