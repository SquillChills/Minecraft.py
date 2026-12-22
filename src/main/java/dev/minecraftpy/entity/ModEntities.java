package dev.minecraftpy.entity;

import dev.minecraftpy.MinecraftPyMod;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

public final class ModEntities {
    public static final Identifier ID = Identifier.fromNamespaceAndPath(MinecraftPyMod.MODID, "npc");
    private static final ResourceKey<EntityType<?>> KEY = ResourceKey.create(Registries.ENTITY_TYPE, ID);

    public static final EntityType<NpcEntity> NPC = Registry.register(
            BuiltInRegistries.ENTITY_TYPE,
            KEY,
            EntityType.Builder.of(NpcEntity::new, MobCategory.MISC)
                    .sized(0.6f, 1.8f)
                    .clientTrackingRange(10)
                    .build(KEY));

    private ModEntities() {}

    public static void init() {
        FabricDefaultAttributeRegistry.register(NPC, NpcEntity.createNpcAttributes());
    }
}
