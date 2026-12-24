package dev.minecraftpy.script;

import dev.minecraftpy.Progress;
import dev.minecraftpy.entity.NpcEntity;
import dev.minecraftpy.net.AdminHandler;
import net.minecraft.advancements.triggers.CriteriaTriggers;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Lets workers earn advancements for the player. Vanilla advancements are tied to a ServerPlayer, so whenever a worker does
 * something an advancement listens for (gets an item, kills a mob, plants a seed, eats) the same vanilla trigger is fired
 * for the admin player(s): the normal toast appears and {@link Progress} turns the advancement into credits.
 */
public final class Triggers {
    private static final Map<Integer, Set<String>> SEEN = new HashMap<>();

    private Triggers() {}

    private static java.util.List<ServerPlayer> owners(MinecraftServer s) {
        java.util.List<ServerPlayer> out = new java.util.ArrayList<>();
        for (ServerPlayer p : s.getPlayerList().getPlayers()) if (AdminHandler.canAdmin(s, p)) out.add(p);
        return out;
    }

    /** Fires "inventory changed" for each item a worker carries that it has not shown the advancement system before. */
    public static void sweep(MinecraftServer s) {
        if (!Progress.restricted() || s.getTickCount() % 10 != 0) return;
        java.util.List<ServerPlayer> owners = null;
        for (NpcEntity n : NpcEntity.REGISTRY) {
            Set<String> seen = SEEN.computeIfAbsent(n.getId(), k -> new HashSet<>());
            for (int i = 0; i < n.inventory.getContainerSize(); i++) {
                ItemStack st = n.inventory.getItem(i);
                if (st.isEmpty() || !seen.add(st.getItem() + "|" + Math.min(st.getCount(), 64))) continue;
                if (owners == null) owners = owners(s);
                for (ServerPlayer p : owners) {
                    Inventory fake = new Inventory(p, new EntityEquipment());
                    for (int j = 0; j < n.inventory.getContainerSize() && j < 36; j++) fake.setItem(j, n.inventory.getItem(j).copy());
                    CriteriaTriggers.INVENTORY_CHANGED.trigger(p, fake, st.copy());
                }
            }
        }
    }

    public static void killed(NpcEntity n, LivingEntity target) {
        if (!Progress.restricted() || n.level().getServer() == null) return;
        for (ServerPlayer p : owners(n.level().getServer())) CriteriaTriggers.PLAYER_KILLED_ENTITY.trigger(p, target, n.damageSources().mobAttack(n));
    }

    public static void placed(NpcEntity n, BlockPos pos, ItemStack stack) {
        if (!Progress.restricted() || n.level().getServer() == null) return;
        for (ServerPlayer p : owners(n.level().getServer())) CriteriaTriggers.PLACED_BLOCK.trigger(p, pos, stack);
    }

    public static void ate(NpcEntity n, ItemStack stack) {
        if (!Progress.restricted() || n.level().getServer() == null) return;
        for (ServerPlayer p : owners(n.level().getServer())) CriteriaTriggers.CONSUME_ITEM.trigger(p, stack);
    }
}
