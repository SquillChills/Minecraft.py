package dev.pyadmin;

import dev.pyadmin.entity.ModEntities;
import dev.pyadmin.entity.NpcEntity;
import dev.pyadmin.net.AdminHandler;
import dev.pyadmin.net.C2SPayload;
import dev.pyadmin.net.S2CPayload;
import dev.pyadmin.script.ScriptSession;
import dev.pyadmin.script.ScriptStore;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PyAdminMod implements ModInitializer {
    public static final String MODID = "pyadmin";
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
            ScriptStore.init();
            if (DevWorld.pendingNew) DevWorld.mark(server);
            DevWorld.pendingNew = false;
            ChunkLock.load(server);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (DevWorld.isDeveloper(server)) {
                AdminHandler.send(handler.getPlayer(), AdminHandler.devMessage());
                if (ChunkLock.active()) ChunkLock.ensureInitial(handler.getPlayer(), true);
                AdminHandler.send(handler.getPlayer(), ChunkLock.message());
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            ScriptSession.stopAll();
            ChunkLock.unload();
        });
        ServerTickEvents.END_SERVER_TICK.register(AdminHandler::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> AdminHandler.onDisconnect(handler.getPlayer()));
    }
}
