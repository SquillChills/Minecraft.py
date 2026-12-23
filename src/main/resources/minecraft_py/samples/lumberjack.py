# Lumberjack: chop nearby logs and drop them in the nearest chest (if there is one).
skip = []   # logs we could not reach or break, so we do not retry them forever
while True:
    logs = [p for p in blocks("*_log", radius=20, limit=10) if p not in skip]
    if not logs:
        say("No more trees in range.")
        break
    lx, ly, lz = logs[0]
    try:
        goto(lx, ly, lz)
        mine(lx, ly, lz)
        pickup()                  # drops stay on the ground until picked up
    except NpcError as e:
        print("can't reach log:", e)
    if block_at(lx, ly, lz).endswith("_log"):
        skip.append((lx, ly, lz))   # still standing: leave it alone

chests = blocks("minecraft:chest", radius=24, limit=1)
if chests:
    cx, cy, cz = chests[0]
    goto(cx, cy, cz)
    n = deposit(cx, cy, cz)
    print("deposited", n, "items")
else:
    print("Carrying:", inventory())
