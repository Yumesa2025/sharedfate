package com.sharedfate.net;

import com.sharedfate.SharedFateMod;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** 설정 단계에서 서버가 자기 판을 보내면 클라이언트도 자기 판으로 답한다. */
public record ClientVersionPayload(String version) implements CustomPacketPayload {
	/** 로그 한 줄에 들어갈 만한 길이로 자른다. 밖에서 온 문자열을 그대로 믿지 않는다. */
	public static final int MAX_LENGTH = 64;

	public static final Type<ClientVersionPayload> TYPE =
			new Type<>(SharedFateMod.id("client_version"));
	public static final StreamCodec<FriendlyByteBuf, ClientVersionPayload> CODEC =
			ByteBufCodecs.stringUtf8(MAX_LENGTH)
					.map(ClientVersionPayload::new, ClientVersionPayload::version)
					.cast();

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
