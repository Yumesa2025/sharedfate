package com.sharedfate.net;

import com.sharedfate.SharedFateMod;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// 운영 서버에서만 보낸다. 투표 번호 0은 진행 중인 투표가 없다는 뜻이다.
public record AbandonPayload(boolean participant, int id, String proposer, int remaining,
		int yes, int needed, boolean canVote) implements CustomPacketPayload {
	public static final Type<AbandonPayload> TYPE = new Type<>(SharedFateMod.id("abandon"));
	public static final StreamCodec<RegistryFriendlyByteBuf, AbandonPayload> CODEC = StreamCodec.composite(
			ByteBufCodecs.BOOL, AbandonPayload::participant,
			ByteBufCodecs.VAR_INT, AbandonPayload::id,
			ByteBufCodecs.stringUtf8(64), AbandonPayload::proposer,
			ByteBufCodecs.VAR_INT, AbandonPayload::remaining,
			ByteBufCodecs.VAR_INT, AbandonPayload::yes,
			ByteBufCodecs.VAR_INT, AbandonPayload::needed,
			ByteBufCodecs.BOOL, AbandonPayload::canVote, AbandonPayload::new);

	@Override public Type<AbandonPayload> type() { return TYPE; }

	// 번호 0은 새 제안, 그 외에는 해당 투표에 대한 응답이다.
	public record Request(int id, boolean support) implements CustomPacketPayload {
		public static final Type<Request> TYPE = new Type<>(SharedFateMod.id("abandon_request"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Request::id, ByteBufCodecs.BOOL, Request::support, Request::new);

		@Override public Type<Request> type() { return TYPE; }
	}
}
