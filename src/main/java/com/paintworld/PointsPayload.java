package com.paintworld;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** The player's point total, for the box on screen. */
public record PointsPayload(int points) implements CustomPacketPayload {
	public static final Type<PointsPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("paintworld", "points"));
	public static final StreamCodec<RegistryFriendlyByteBuf, PointsPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, PointsPayload::points,
			PointsPayload::new);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
