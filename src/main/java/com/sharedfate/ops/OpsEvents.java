package com.sharedfate.ops;

import com.sharedfate.SharedFateMod;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** 운영 모드 회차 사건을 등록된 듣는 쪽에 알린다. 듣는 쪽의 예외는 로그만 남기고 삼킨다. */
public final class OpsEvents {
	private static final List<OpsListener> LISTENERS = new CopyOnWriteArrayList<>();

	private OpsEvents() {
	}

	public static void register(OpsListener listener) {
		LISTENERS.add(listener);
	}

	public static void fireRunStarted(MinecraftServer server, String runId, List<UUID> startedWith) {
		each(l -> l.onRunStarted(server, runId, List.copyOf(startedWith)));
	}

	public static void firePlayerRejoined(ServerPlayer player, String runId) {
		each(l -> l.onPlayerRejoined(player, runId));
	}

	public static void fireRunEnded(MinecraftServer server, String runId, String outcome) {
		each(l -> l.onRunEnded(server, runId, outcome));
	}

	private static void each(Consumer<OpsListener> call) {
		for (OpsListener listener : LISTENERS) {
			try {
				call.accept(listener);
			} catch (RuntimeException e) {
				SharedFateMod.LOGGER.error("운영 모드 사건 처리 중 오류: {}", listener, e);
			}
		}
	}
}
