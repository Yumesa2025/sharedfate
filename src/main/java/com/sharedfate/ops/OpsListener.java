package com.sharedfate.ops;

import java.util.List;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 운영 모드 회차 사건을 듣는 쪽(예: Simple Voice Chat 연동)이 구현한다.
 * 모든 메서드는 서버 스레드에서 불린다.
 */
public interface OpsListener {
	/** 시작 신호. startedWith = 실제로 시작한 인원. */
	default void onRunStarted(MinecraftServer server, String runId, List<UUID> startedWith) {
	}

	/** 진행 중인 회차의 started_with 인원이 다시 접속했을 때. */
	default void onPlayerRejoined(ServerPlayer player, String runId) {
	}

	/** 회차가 끝났을 때(결과 파일을 쓴 직후). outcome 은 wipe·clear·abandoned·cancelled. */
	default void onRunEnded(MinecraftServer server, String runId, String outcome) {
	}
}
