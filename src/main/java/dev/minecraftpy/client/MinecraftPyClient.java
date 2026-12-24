package dev.minecraftpy.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.minecraftpy.MinecraftPyMod;
import dev.minecraftpy.entity.ModEntities;
import dev.minecraftpy.entity.NpcEntity;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import dev.minecraftpy.net.S2CPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.core.registries.BuiltInClientRegistries;
import net.minecraft.core.Registry;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

public class MinecraftPyClient implements ClientModInitializer {
    public static KeyMapping TOGGLE;

    @Override
    public void onInitializeClient() {
        if (Boolean.getBoolean("minecraft_py.audit")) { // dev aid: force-load every mixin target to surface apply errors
            Thread t = new Thread(() -> {
                try { Thread.sleep(20000); org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment().audit(); Object[] vals = net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.SelectedGameMode.values(); MinecraftPyMod.LOG.info("MINECRAFT_PY-AUDIT-OK modes = {} dev = {}", java.util.Arrays.toString(vals), DevMode.PROGRESSION); }
                catch (Throwable e) { MinecraftPyMod.LOG.error("MINECRAFT_PY-AUDIT-FAILED", e); }
            });
            t.setDaemon(true); t.start();
        }
        if (Boolean.getBoolean("minecraft_py.selftest")) SelfTest.install();
        EntityRendererProvider<NpcEntity> provider = NpcRenderer::new;
        Registry.register(BuiltInClientRegistries.ENTITY_RENDERER, ModEntities.ID, provider);

        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MinecraftPyMod.MODID, "main"));
        TOGGLE = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.minecraft_py.toggle", InputConstants.KEY_K, category));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (TOGGLE.consumeClick()) {
                if (mc.level != null && mc.player != null && mc.gui.screen() == null) AdminState.enter(mc);
            }
            // Developer worlds: no vanilla tutorial popups ("Move with W, A, S and D" ...)
            if (AdminState.developer && mc.options.tutorialStep != net.minecraft.client.tutorial.TutorialSteps.NONE) {
                mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            }
            if (mc.level != null && mc.level.getGameTime() % 10 == 0) ChunkSweep.tick(mc);
            if (AdminState.active) RenderCompat.apply(mc); else RenderCompat.restore(mc);
            // Developer worlds: always show the admin UI (e.g. on join, or after closing the pause menu)
            if (AdminState.developer && mc.level != null && mc.player != null && mc.gui.screen() == null) AdminState.enter(mc);
        });

        ClientPlayNetworking.registerGlobalReceiver(S2CPayload.ID, (payload, ctx) -> ClientData.handle(payload.json()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
            RenderCompat.restore(mc);
            AdminState.developer = false;
            AdminState.reset(mc);
            ClientData.reset();
        });
    }
}
