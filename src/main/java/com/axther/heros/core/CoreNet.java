package com.axther.heros.core;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Packet delivery and attachment sync that tolerate vanilla clients and mock players. */
public final class CoreNet {
    private CoreNet() {}

    /** Sends only when the player's client negotiated this payload's channel. */
    public static void send(ServerPlayer player, CustomPacketPayload payload) {
        if (player.connection != null && player.connection.hasChannel(payload.type())) {
            PacketDistributor.sendToPlayer(player, payload);
        }
    }

    /** Runs {@code action} for every connected player within {@code radius} of {@code center}. */
    public static void forPlayersNear(ServerLevel level, Vec3 center, double radius, Consumer<ServerPlayer> action) {
        double radiusSqr = radius * radius;
        for (ServerPlayer player : level.players()) {
            if (player.connection != null && player.position().distanceToSqr(center) <= radiusSqr) action.accept(player);
        }
    }

    /** Pushes an attachment to clients; NeoForge itself skips clients without the sync channel. */
    public static <T> void sync(ServerPlayer player, Supplier<AttachmentType<T>> type) {
        if (player.connection != null) player.syncData(type.get());
    }
}
