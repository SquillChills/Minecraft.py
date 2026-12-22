package dev.minecraftpy.client;

import dev.minecraftpy.entity.NpcEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.HashMap;
import java.util.Map;

/** Renders NPC workers with the player-shaped model; the skin can be set per worker with skin(name). */
public class NpcRenderer extends HumanoidMobRenderer<NpcEntity, NpcRenderer.State, HumanoidModel<NpcRenderer.State>> {
    private static final Identifier TEXTURE = Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png");

    public static class State extends HumanoidRenderState {
        public String skin = "";
    }

    /** Resolved skin textures by lower-case name; null value = lookup pending or failed. */
    private static final Map<String, Identifier> SKINS = new HashMap<>();

    public NpcRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new HumanoidModel<>(ctx.bakeLayer(ModelLayers.PLAYER)), 0.5f);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(NpcEntity npc, State state, float partial) {
        super.extractRenderState(npc, state, partial);
        state.skin = npc.getSkinName();
    }

    private static Identifier textureFor(String name) {
        if (name == null || name.isEmpty()) return TEXTURE;
        String key = name.toLowerCase(java.util.Locale.ROOT);
        if (!SKINS.containsKey(key)) {
            SKINS.put(key, null);
            try {
                Minecraft.getInstance().playerSkinRenderCache()
                        .lookup(ResolvableProfile.createUnresolved(name))
                        .thenAccept(opt -> opt.ifPresent(info ->
                                SKINS.put(key, info.playerSkin().body().texturePath())));
            } catch (Throwable t) {
                // leave default skin
            }
        }
        Identifier id = SKINS.get(key);
        return id != null ? id : TEXTURE;
    }

    @Override
    public void submit(State state, com.mojang.blaze3d.vertex.PoseStack pose,
                       net.minecraft.client.renderer.SubmitNodeCollector collector,
                       net.minecraft.client.renderer.state.level.CameraRenderState camera) {
        super.submit(state, pose, Silhouette.wrap(collector, this.model, textureFor(state.skin)), camera);
    }

    @Override
    public Identifier getTextureLocation(State state) {
        return textureFor(state.skin);
    }
}
