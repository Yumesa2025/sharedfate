package com.sharedfate.perk;

import com.google.gson.Gson;
import com.sharedfate.ops.OpsMode;
import com.sharedfate.sync.RunProgressManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 운영 회차의 개인 쿨타임과 정거장 복귀 예약. 서버 스레드에서만 다룬다. */
public final class OpsRejoin {
	private static final Gson JSON = new Gson();
	private static OpsRejoin cached;
	private final Path file;
	private final int run;
	private final State state;

	public record Home(UUID team, String dimension, double x, double y, double z,
			float yaw, float pitch, long due) {}

	private record Wait(int ticks, long ready) {
		Wait finish(long now) {
			return ready < 0 ? new Wait(ticks, now + ticks) : this;
		}
	}

	private static final class State {
		long savedAt;
		Map<UUID, Map<String, Wait>> waits = new HashMap<>();
		Map<UUID, Home> homes = new HashMap<>();
	}

	private OpsRejoin(Path file, int run, State state) {
		this.file = file;
		this.run = run;
		this.state = state;
	}

	public static @Nullable OpsRejoin current(MinecraftServer server) {
		if (!OpsMode.enabled) return null;
		int run = RunProgressManager.runNumber();
		if (cached == null || cached.run != run) {
			cached = load(server.getWorldPath(LevelResource.ROOT), run, server.overworld().getGameTime());
		}
		return cached;
	}

	static void reset() {
		cached = null;
	}

	static OpsRejoin load(Path world, int run, long now) {
		Path file = world.resolve("sharedfate-rejoin-" + run + ".json");
		try {
			State state = Files.exists(file) ? JSON.fromJson(Files.readString(file), State.class) : new State();
			OpsRejoin data = new OpsRejoin(file, run, state);
			// 월드 자동 저장보다 예약 파일이 최신이면 되감긴 만큼 기한도 당긴다.
			long rewind = Math.max(0, state.savedAt - now);
			boolean active = state.waits.values().stream().flatMap(m -> m.values().stream())
					.anyMatch(w -> w.ready < 0);
			if (rewind > 0 || active) {
				// 충돌 당시 진행 중이던 효과는 복구 순간에 한 번만 종료한다.
				state.waits.values().forEach(m -> m.replaceAll((key, w) -> w.ready < 0
						? w.finish(now) : new Wait(w.ticks, Math.max(0, w.ready - rewind))));
				state.homes.replaceAll((id, h) -> new Home(h.team, h.dimension, h.x, h.y, h.z,
						h.yaw, h.pitch, h.due - rewind));
				state.savedAt = now;
				data.save();
			}
			return data;
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private void save() {
		Path temp = file.resolveSibling(file.getFileName() + ".tmp");
		try {
			Files.writeString(temp, JSON.toJson(state));
			Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	void begin(UUID id, String key, int ticks) {
		state.waits.computeIfAbsent(id, ignored -> new HashMap<>()).put(key, new Wait(ticks, -1));
		save();
	}

	void finish(UUID id, String key, long now) {
		var waits = state.waits.get(id);
		if (waits == null || !waits.containsKey(key) || waits.get(key).ready >= 0) return;
		state.savedAt = now;
		waits.put(key, waits.get(key).finish(now));
		save();
	}

	int remaining(UUID id, String key, long now) {
		Wait wait = state.waits.getOrDefault(id, Map.of()).get(key);
		return wait == null ? 0 : Math.clamp(wait.ready - now, 0, wait.ticks);
	}

	static boolean restore(ServerPlayer player, Identifier group) {
		if (!OpsMode.enabled) return false;
		var server = player.level().getServer();
		int left = current(server).remaining(player.getUUID(), group.getPath(), server.overworld().getGameTime());
		if (left > 0) player.getCooldowns().addCooldown(group, left);
		return left > 0;
	}

	static void finish(MinecraftServer server, UUID id, Identifier group) {
		var data = current(server);
		if (data != null) data.finish(id, group.getPath(), server.overworld().getGameTime());
	}

	public void gather(List<UUID> participants, Map<UUID, Home> homes, long now) {
		state.savedAt = now;
		// 새 모임에 참여하지 못한 오프라인 팀원의 예약은 유지한다.
		participants.forEach(state.homes::remove);
		state.homes.putAll(homes);
		save();
	}

	public Map<UUID, Home> due(long now) {
		if (state.homes.isEmpty()) return Map.of();
		var result = new HashMap<>(state.homes);
		result.values().removeIf(home -> home.due > now);
		return result;
	}

	public void complete(UUID id) {
		if (state.homes.remove(id) != null) save();
	}

	public static void forget(UUID team) {
		if (OpsMode.enabled && cached != null && cached.state.homes.values().removeIf(h -> h.team.equals(team))) {
			cached.save();
		}
	}
}
