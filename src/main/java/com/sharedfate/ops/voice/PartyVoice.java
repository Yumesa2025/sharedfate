package com.sharedfate.ops.voice;

import com.sharedfate.ops.OpsListener;
import com.sharedfate.ops.OpsMode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** 회차와 그룹의 수명은 서버 스레드에서만 관리한다. */
final class PartyVoice implements OpsListener {
	interface Groups {
		boolean create(String name, String password);
		void joinIfConnected(UUID member);
		void remove(Set<UUID> members);
	}

	private final BooleanSupplier voiceGroups;
	private final Groups groups;
	private String runId;
	private boolean created;
	private Set<UUID> members = Set.of();

	PartyVoice(BooleanSupplier voiceGroups, Groups groups) {
		this.voiceGroups = voiceGroups;
		this.groups = groups;
	}

	@Override
	public void onRunStarted(MinecraftServer server, String id, List<UUID> startedWith) {
		if (!OpsMode.enabled || runId != null || !voiceGroups.getAsBoolean()) return;

		runId = id;
		members = Set.copyOf(startedWith);
		apiReady();
	}

	void apiReady() {
		if (!OpsMode.enabled || runId == null || created) return;
		String name = "파티 " + runId.substring(0, Math.min(8, runId.length()));
		if (!groups.create(name, UUID.randomUUID().toString())) return;
		created = true;
		members.forEach(groups::joinIfConnected);
	}

	@Override
	public void onPlayerRejoined(ServerPlayer player, String id) {
		if (id.equals(runId)) connected(player.getUUID());
	}

	void connected(UUID member) {
		if (!OpsMode.enabled || !members.contains(member)) return;
		if (created) groups.joinIfConnected(member);
		else apiReady();
	}

	@Override
	public void onRunEnded(MinecraftServer server, String id, String outcome) {
		if (!OpsMode.enabled || !id.equals(runId)) return;

		var previous = members;
		boolean remove = created;
		reset();
		if (remove) groups.remove(previous);
	}

	void reset() {
		created = false;
		runId = null;
		members = Set.of();
	}
}
