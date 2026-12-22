package dev.minecraftpy.client;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.minecraftpy.MinecraftPyMod;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "See-through" silhouettes for NPCs in the isometric view. A dark copy of the NPC model is drawn BEFORE the real model with the
 * depth test inverted (only terrain is in the depth buffer then): it passes only where terrain is in front of the model, so the worker stays visible
 * behind hills and walls without being drawn twice where it is already visible.
 */
public final class Silhouette {
    /** ARGB tint multiplied with the skin: a solid black, opaque silhouette. */
    public static final int TINT = 0xFF000000;
    private static final int FULL_BRIGHT = 0xF000F0;

    private static RenderPipeline pipeline;
    private static RenderPipeline realPipeline;
    private static final Map<Identifier, RenderType> REAL_TYPES = new ConcurrentHashMap<>();
    private static boolean failed;
    private static final Map<Identifier, RenderType> TYPES = new ConcurrentHashMap<>();

    private Silhouette() {}

    /** Pipeline = vanilla translucent entity pipeline, but passing only where the normal test would fail. */
    private static RenderPipeline pipeline() {
        if (pipeline != null) return pipeline;
        RenderPipeline base = RenderPipelines.entity(
                new RenderPipelines.EntityParameters(EntityRenderPipelineVariant.CUTOUT_CULL, null));
        DepthStencilState d = base.getDepthStencilState();
        CompareOp inv = switch (d.depthTest()) {
            case LESS_THAN -> CompareOp.GREATER_THAN_OR_EQUAL;
            case LESS_THAN_OR_EQUAL -> CompareOp.GREATER_THAN;
            case GREATER_THAN -> CompareOp.LESS_THAN_OR_EQUAL;
            case GREATER_THAN_OR_EQUAL -> CompareOp.LESS_THAN;
            default -> CompareOp.GREATER_THAN;
        };
        MinecraftPyMod.LOG.info("Silhouette: base depth test {} -> {}", d.depthTest(), inv);
        var colors = base.getColorTargetStates();
        var formats = base.getVertexFormatBindings();
        RenderPipeline.Snippet snip = new RenderPipeline.Snippet(
                base.getShaders(),
                Optional.of(base.getShaderDefines()),
                Optional.of(base.getBindGroupLayouts()),
                colors.toArray(new ColorTargetState[0]),
                colors.size(),
                Optional.of(new DepthStencilState(inv, false)),
                Optional.of(base.getPolygonMode()),
                Optional.of(true),
                formats.toArray(new VertexFormat[0]),
                Optional.of(base.getPrimitiveTopology()),
                base.pushConstantSize());
        return pipeline = RenderPipeline.builder(snip)
                .withLocation(Identifier.fromNamespaceAndPath("minecraft_py", "pipeline/silhouette"))
                .build();
    }

    private static RenderType typeFor(Identifier texture) {
        return TYPES.computeIfAbsent(texture, t -> {
            try {
                RenderSetup setup = RenderSetup.nonOitBuilder(pipeline()).withTexture("Sampler0", t)
                        .useLightmap().useOverlay().createRenderSetup();
                Method create = RenderType.class.getDeclaredMethod("create", String.class, RenderSetup.class);
                create.setAccessible(true);
                return (RenderType) create.invoke(null, "minecraft_py_silhouette", setup);
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /** The NPC's normal model type, owned by us and placed in a later render phase than the silhouette. */
    private static RenderType realTypeFor(Identifier texture) {
        return REAL_TYPES.computeIfAbsent(texture, t -> {
            try {
                if (realPipeline == null) {
                    // A blending pipeline sends the model to the later "translucent models" phase, so it is always drawn after the
                    // silhouette (solid phase) no matter how the solid batches are ordered. The skin is opaque, so it looks identical.
                    realPipeline = RenderPipelines.entity(new RenderPipelines.EntityParameters(EntityRenderPipelineVariant.TRANSLUCENT_CULL, null));
                }
                RenderSetup setup = RenderSetup.nonOitBuilder(realPipeline).withTexture("Sampler0", t)
                        .useLightmap().useOverlay().createRenderSetup();
                Method create = RenderType.class.getDeclaredMethod("create", String.class, RenderSetup.class);
                create.setAccessible(true);
                return (RenderType) create.invoke(null, "minecraft_py_npc", setup);
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        });
    }

    /**
     * Wraps a collector so that every submission of {@code body} is followed by a silhouette copy using {@code texture}.
     * Everything else is forwarded untouched.
     */
    public static SubmitNodeCollector wrap(SubmitNodeCollector inner, Model<?> body, Identifier texture) {
        if (failed || !AdminState.active) return inner;
        try {
            RenderType ghost = typeFor(texture);
            RenderType real = realTypeFor(texture);
            return (SubmitNodeCollector) Proxy.newProxyInstance(Silhouette.class.getClassLoader(),
                    new Class<?>[]{SubmitNodeCollector.class}, (proxy, m, args) -> {
                        if (m.getName().equals("submitModel") && args != null && args.length == 9 && args[0] == body) {
                            Object[] a = args.clone();
                            a[3] = ghost;
                            a[4] = FULL_BRIGHT;
                            a[5] = net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY;
                            a[6] = TINT;
                            a[8] = 0; // no outline
                            invoke(inner, m, a, proxy);
                            Object[] r = args.clone();
                            r[3] = real;
                            return invoke(inner, m, r, proxy);
                        }
                        return invoke(inner, m, args, proxy);
                    });
        } catch (Throwable t) {
            failed = true;
            MinecraftPyMod.LOG.warn("Silhouette disabled: {}", t.toString());
            return inner;
        }
    }

    private static Object invoke(Object inner, Method m, Object[] args, Object proxy) throws Throwable {
        if (m.isDefault()) return java.lang.reflect.InvocationHandler.invokeDefault(proxy, m, args); // route back through the proxy
        try {
            Object r = m.invoke(inner, args);
            return r == inner ? proxy : r;
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
