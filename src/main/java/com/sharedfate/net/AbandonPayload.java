package com.sharedfate.net;

import com.sharedfate.SharedFateMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// 운영 회차의 팀 화면에 도전 포기 단추를 표시할지 알린다.
public record AbandonPayload(boolean participant) implements CustomPacketPayload {
	public static final Type<AbandonPayload> TYPE = new Type<>(SharedFateMod.id("abandon"));
	public static final StreamCodec<RegistryFriendlyByteBuf, AbandonPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.BOOL, AbandonPayload::participant, AbandonPayload::new);

	@Override public Type<AbandonPayload> type() { return TYPE; }
}
