package com.sharedfate.net;

import com.sharedfate.SharedFateMod;
import com.sharedfate.ops.OpsMode;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** 구판도 악수에서 규약 번호를 읽을 수 있도록 팀 잠금은 따로 보낸다. */
public record TeamLockPayload(boolean teamLocked) implements CustomPacketPayload {
	public static final Type<TeamLockPayload> TYPE = new Type<>(SharedFateMod.id("team_lock"));
	public static final StreamCodec<FriendlyByteBuf, TeamLockPayload> CODEC =
			ByteBufCodecs.BOOL.map(TeamLockPayload::new, TeamLockPayload::teamLocked).cast();

	public static TeamLockPayload current() {
		return new TeamLockPayload(OpsMode.enabled);
	}

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
