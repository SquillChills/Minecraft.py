# Hello! Every NPC script has a global `npc` object.
x, y, z = npc.pos()
print("I am standing at", x, y, z)
npc.say("Hello from Python!")

# Walk a little square. Actions block until the NPC has finished them.
for dx, dz in [(4, 0), (4, 4), (0, 4), (0, 0)]:
    npc.move_to(x + dx, y, z + dz)
print("Done walking.")
