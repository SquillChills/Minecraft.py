package dev.minecraftpy.net;

import dev.minecraftpy.MinecraftPyMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Server -> client update (NPC list, console lines, script contents), as a JSON string. */
public record S2CPayload(String json) implements CustomPacketPayload {
    public static final Type<S2CPayload> ID = new Type<>(Identifier.fromNamespaceAndPath(MinecraftPyMod.MODID, "s2c"));
    public static final StreamCodec<RegistryFriendlyByteBuf, S2CPayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, S2CPayload::json, S2CPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }
}
