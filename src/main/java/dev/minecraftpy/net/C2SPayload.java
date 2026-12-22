package dev.minecraftpy.net;

import dev.minecraftpy.MinecraftPyMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Client -> server admin command, as a JSON string (kept under the 32k custom payload limit). */
public record C2SPayload(String json) implements CustomPacketPayload {
    public static final Type<C2SPayload> ID = new Type<>(Identifier.fromNamespaceAndPath(MinecraftPyMod.MODID, "c2s"));
    public static final StreamCodec<RegistryFriendlyByteBuf, C2SPayload> CODEC =
            StreamCodec.composite(ByteBufCodecs.STRING_UTF8, C2SPayload::json, C2SPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return ID;
    }
}
