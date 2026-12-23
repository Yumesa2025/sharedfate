package com.sharedfate.ops;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSource;
import net.minecraft.server.level.ServerPlayer;

/**
 * 운영(대풍) 모드의 전역 상태.
 * ops 설정(config/sharedfate-ops.json)을 읽는 쪽이 서버 시작 때 채우고, 다른 모듈은 읽기만 한다.
 * 약속서: docs/대풍-연동-약속서.md
 */
public final class OpsMode {
	/** 운영 모드가 켜져 있는지. 꺼져 있으면 SharedFate 는 예전과 똑같이 동작해야 한다. */
	public static volatile boolean enabled = false;
	/** 클라이언트 판 문자열을 서버와 정확히 비교해 거절할지. */
	public static volatile boolean requireExactVersion = false;

	static volatile Set<UUID> observers = Set.of();

	static volatile Set<UUID> assigned = Set.of();

	public static boolean shouldHideAdminBroadcast(CommandSource recipient, CommandSource source, CommandSource server) {
		return enabled && recipient != source && recipient != server;
	}

	public static boolean isObserver(UUID id) {
		return enabled && id != null && observers.contains(id) && !assigned.contains(id);
	}

	// 관전으로 검사를 생략한 계정은 새 배정으로 바꾸기 전에 골라낸다.
	static List<UUID> updateAssignment(Set<UUID> next) {
		var reconnect = next.stream().filter(OpsMode::isObserver).toList();
		assigned = next;
		return reconnect;
	}

	public static List<ServerPlayer> participants(List<ServerPlayer> players) {
		if (!enabled || observers.isEmpty()) return players;
		return players.stream().filter(player -> !isObserver(player.getUUID())).toList();
	}

	private OpsMode() {
	}
}
