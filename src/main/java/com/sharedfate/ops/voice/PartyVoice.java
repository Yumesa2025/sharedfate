package com.sharedfate.ops.voice;

import com.google.gson.JsonParser;
import com.sharedfate.SharedFateMod;
import com.sharedfate.ops.OpsListener;
import com.sharedfate.ops.OpsMode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** 회차와 그룹의 수명은 서버 스레드에서만 관리한다. */
final class PartyVoice implements OpsListener {
	interface Groups {
		boolean create(String name, String password);
		void joinIfConnected(UUID member);
		void remove(Set<UUID> members);
	}

	private final Path config;
	private final Groups groups;
	private String runId;
	private Set<UUID> members = Set.of();

	PartyVoice(Path config, Groups groups) {
		this.config = config;
		this.groups = groups;
	}

	private boolean voiceGroups() {
		try (var reader = Files.newBufferedReader(config)) {
			var value = JsonParser.parseReader(reader).getAsJsonObject().get("voiceGroups");
			return value == null || value.getAsBoolean();
		} catch (IOException | RuntimeException e) {
			SharedFateMod.LOGGER.warn("파티 음성 설정을 읽지 못해 음성 그룹을 끕니다.", e);
			return false;
		}
	}

	@Override
	public void onRunStarted(MinecraftServer server, String id, List<UUID> startedWith) {
		if (!OpsMode.enabled || runId != null || !voiceGroups()) return;

		String name = "파티 " + id.substring(0, Math.min(8, id.length()));
		if (!groups.create(name, UUID.randomUUID().toString())) return;
		runId = id;
		members = Set.copyOf(startedWith);
		members.forEach(groups::joinIfConnected);
	}

	@Override
	public void onPlayerRejoined(ServerPlayer player, String id) {
		if (id.equals(runId)) connected(player.getUUID());
	}

	void connected(UUID member) {
		if (OpsMode.enabled && members.contains(member)) groups.joinIfConnected(member);
	}

	@Override
	public void onRunEnded(MinecraftServer server, String id, String outcome) {
		if (!OpsMode.enabled || !id.equals(runId)) return;

		var previous = members;
		reset();
		groups.remove(previous);
	}

	void reset() {
		runId = null;
		members = Set.of();
	}
}
