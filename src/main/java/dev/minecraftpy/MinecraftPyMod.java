package dev.minecraftpy;

import dev.minecraftpy.entity.ModEntities;
import dev.minecraftpy.entity.NpcEntity;
import dev.minecraftpy.net.AdminHandler;
import dev.minecraftpy.net.C2SPayload;
import dev.minecraftpy.net.S2CPayload;
import dev.minecraftpy.script.ScriptSession;
import dev.minecraftpy.script.ScriptStore;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MinecraftPyMod implements ModInitializer {
    public static final String MODID = "minecraft_py";
    public static final Logger LOG = LoggerFactory.getLogger(MODID);

    @Override
    public void onInitialize() {
        ModEntities.init();

        PayloadTypeRegistry.serverboundPlay().register(C2SPayload.ID, C2SPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(S2CPayload.ID, S2CPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(C2SPayload.ID,
                (payload, ctx) -> AdminHandler.handle(ctx.server(), ctx.player(), payload.json()));

        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof NpcEntity npc) NpcEntity.REGISTRY.add(npc);
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            if (entity instanceof NpcEntity npc) {
                NpcEntity.REGISTRY.remove(npc);
                ScriptSession.stopFor(npc, "NPC left the world");
            }
        });

        // STARTING (not STARTED): the integrated client joins before STARTED fires, and the Developer marker and the chunk
        // lock must already be in place when the first chunks are sent.
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            AdminHandler.server = server;
            ScriptStore.init(server);
            dev.minecraftpy.script.ScriptSync.reset();
            if (DevWorld.pendingNew == DevWorld.Mode.NONE && !DevWorld.isDeveloper(server)) { // dedicated servers: -Dminecraft_py.mode=progression|sandbox
                String m = System.getProperty("minecraft_py.mode", "");
                if (m.equalsIgnoreCase("progression")) DevWorld.pendingNew = DevWorld.Mode.PROGRESSION;
                else if (m.equalsIgnoreCase("sandbox")) DevWorld.pendingNew = DevWorld.Mode.SANDBOX;
            }
            dev.minecraftpy.script.ShareStore.load(server);
            if (DevWorld.pendingNew != DevWorld.Mode.NONE) DevWorld.mark(server, DevWorld.pendingNew);
            DevWorld.pendingNew = DevWorld.Mode.NONE;
            ChunkLock.load(server);
            Progress.load(server);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (DevWorld.isDeveloper(server)) {
                AdminHandler.send(handler.getPlayer(), AdminHandler.devMessage());
                if (ChunkLock.active()) ChunkLock.ensureInitial(handler.getPlayer(), true);
                if (ChunkLock.active() && !ChunkLock.isUnlocked(handler.getPlayer().getX(), handler.getPlayer().getZ())) { // late joiners start inside the unlocked land
                    var to = ChunkLock.clamp(handler.getPlayer().position(), 4);
                    handler.getPlayer().connection.teleport(to.x, to.y, to.z, handler.getPlayer().getYRot(), handler.getPlayer().getXRot());
                }
                AdminHandler.send(handler.getPlayer(), ChunkLock.message());
                AdminHandler.send(handler.getPlayer(), Progress.message());
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            ScriptSession.stopAll();
            dev.minecraftpy.script.ShareStore.unload();
            ChunkLock.unload();
            Progress.unload();
        });
        ServerTickEvents.END_SERVER_TICK.register(AdminHandler::tick);
        ServerTickEvents.END_SERVER_TICK.register(Progress::tick);
        ServerTickEvents.END_SERVER_TICK.register(dev.minecraftpy.script.Triggers::sweep);
        ServerTickEvents.END_SERVER_TICK.register(dev.minecraftpy.script.ShareStore::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> AdminHandler.onDisconnect(handler.getPlayer()));
    }
}
