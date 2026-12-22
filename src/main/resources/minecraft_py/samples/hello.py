# Hello! Workers understand commands like pos(), goto(), mine() and say().
x, y, z = pos()
print("I am standing at", x, y, z)
say("Hello from Python!")

# Walk a little square. Actions block until the NPC has finished them.
for dx, dz in [(4, 0), (4, 4), (0, 4), (0, 0)]:
    goto(x + dx, y, z + dz)
print("Done walking.")
