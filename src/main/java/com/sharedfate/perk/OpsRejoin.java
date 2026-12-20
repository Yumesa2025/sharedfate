package com.sharedfate.perk;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import com.sharedfate.SharedFateMod;
import com.sharedfate.ops.OpsMode;
import com.sharedfate.sync.RunProgressManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardOpenOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

/** 운영 회차의 개인 쿨타임과 정거장 복귀 예약. 서버 스레드에서만 다룬다. */
public final class OpsRejoin {
	private static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT).create();
	private static OpsRejoin cached;
	private final Path file;
	private final int run;
	private final State state;
	private String lastSaveError;
	private boolean preserveOriginal;
	private long loadedAt;
	private final Set<UUID> replacedHomes = new HashSet<>();
	private final Set<UUID> forgottenTeams = new HashSet<>();

	public record Home(UUID team, String dimension, double x, double y, double z,
			float yaw, float pitch, long due) {}

	private record Wait(int ticks, long ready, long minimum) {
		Wait(int ticks, long ready) {
			this(ticks, ready, 0);
		}

		Wait merge(Wait old) {
			if (ready >= 0) return ready >= old.ready ? this : old;
			// 효과가 아직 진행 중이면 종료 시점에도 원본의 더 늦은 기한을 보장한다.
			return new Wait(ticks, ready, old.ready);
		}

		Wait finish(long now) {
			if (ready >= 0) return this;
			long end = Math.max(minimum, now + ticks);
			return new Wait(Math.clamp(end - now, ticks, Integer.MAX_VALUE), end);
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
		if (cached.preserveOriginal) cached.state.savedAt = server.overworld().getGameTime();
		return cached;
	}

	static void reset() {
		cached = null;
	}

	private static State read(Path file) throws IOException {
		State state = JSON.fromJson(Files.readString(file), State.class);
		if (state == null || state.waits == null || state.homes == null
				|| state.waits.values().stream().anyMatch(waits -> waits == null
					|| waits.values().stream().anyMatch(w -> w == null || w.ticks < 0))
				|| state.homes.values().stream().anyMatch(h -> h == null || h.team == null
					|| h.dimension == null || !Double.isFinite(h.x) || !Double.isFinite(h.y)
					|| !Double.isFinite(h.z) || !Float.isFinite(h.yaw) || !Float.isFinite(h.pitch))) {
			throw new IllegalArgumentException("재접속 상태 값이 잘못되었습니다.");
		}
		return state;
	}

	static OpsRejoin load(Path world, int run, long now) {
		Path file = world.resolve("sharedfate-rejoin-" + run + ".json");
		if (Files.notExists(file)) return new OpsRejoin(file, run, new State());
		State state;
		try {
			state = read(file);
		} catch (IOException | RuntimeException e) {
			var empty = new OpsRejoin(file, run, new State());
			empty.loadedAt = empty.state.savedAt = now;
			Path backup = file.resolveSibling(file.getFileName() + ".corrupt-" + System.currentTimeMillis());
			try {
				if (e instanceof IOException && !(e instanceof java.nio.charset.CharacterCodingException)) {
					// 일시적인 읽기 오류면 원본을 옮기거나 덮어쓰지 않는다.
					empty.preserveOriginal = true;
				} else {
					Files.move(file, backup);
				}
			} catch (IOException moveError) {
				empty.preserveOriginal = true;
				e.addSuppressed(moveError);
			}
			SharedFateMod.LOGGER.warn("재접속 정보를 읽지 못해 빈 상태로 시작합니다. 원본 보존 위치 {}",
					empty.preserveOriginal ? file : backup, e);
			return empty;
		}
		OpsRejoin data = new OpsRejoin(file, run, state);
		boolean changed = normalize(state, now);
		if (Files.exists(data.failureTick())) {
			try {
				long cutoff = Long.parseLong(Files.readString(data.failureTick()));
				state.homes.values().removeIf(home -> home.due < cutoff);
				changed = true;
			} catch (IOException | NumberFormatException e) {
				SharedFateMod.LOGGER.warn("재접속 저장 실패 시각을 읽지 못했습니다. {}", file, e);
			}
		}
		if (changed) data.save();
		return data;
	}

	private static boolean normalize(State state, long now) {
		// 월드 자동 저장보다 예약 파일이 최신이면 되감긴 만큼 기한도 당긴다.
		long rewind = Math.max(0, state.savedAt - now);
		boolean active = state.waits.values().stream().flatMap(m -> m.values().stream())
				.anyMatch(w -> w.ready < 0);
		if (rewind > 0 || active) {
			// 충돌 당시 진행 중이던 효과는 복구 순간에 한 번만 종료한다.
			state.waits.values().forEach(m -> m.replaceAll((key, w) -> w.ready < 0
					? new Wait(w.ticks, -1, w.minimum - rewind).finish(now)
					: new Wait(w.ticks, Math.max(0, w.ready - rewind))));
			state.homes.replaceAll((id, h) -> new Home(h.team, h.dimension, h.x, h.y, h.z,
					h.yaw, h.pitch, h.due - rewind));
			state.savedAt = now;
			return true;
		}
		return false;
	}

	private Path failureTick() {
		return file.resolveSibling(file.getFileName() + ".unreadable");
	}

	private void recover() throws IOException {
		State old;
		try {
			old = read(file);
		} catch (IOException | RuntimeException e) {
			// 정상 저장 때는 기한이 지난 오프라인 예약도 유지한다. 읽기 장애가 이어질 때만 별도로 기록한다.
			Files.writeString(failureTick(), Long.toString(state.savedAt));
			throw e;
		}
		normalize(old, loadedAt);
		old.waits.forEach((id, waits) -> {
			var current = state.waits.computeIfAbsent(id, ignored -> new HashMap<>());
			waits.forEach((key, wait) -> current.merge(key, wait, Wait::merge));
		});
		old.homes.forEach((id, home) -> {
			if (!replacedHomes.contains(id) && !forgottenTeams.contains(home.team)) {
				state.homes.putIfAbsent(id, home);
			}
		});
		replacedHomes.clear();
		forgottenTeams.clear();
		preserveOriginal = false;
	}

	private void save() {
		Path temp = file.resolveSibling(file.getFileName() + ".tmp");
		try {
			if (preserveOriginal) recover();
			var bytes = StandardCharsets.UTF_8.encode(JSON.toJson(state));
			try (var channel = FileChannel.open(temp, StandardOpenOption.CREATE,
					StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
				while (bytes.hasRemaining()) channel.write(bytes);
				channel.force(true);
			}
			Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			Files.deleteIfExists(failureTick());
			lastSaveError = null;
		} catch (IOException | RuntimeException e) {
			if (!e.toString().equals(lastSaveError)) {
				lastSaveError = e.toString();
				SharedFateMod.LOGGER.warn("재접속 정보 저장 실패. 메모리에서 계속합니다. {}", file, e);
			}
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
		if (preserveOriginal) replacedHomes.addAll(participants);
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

	public enum ReturnResult { WAIT, DONE, FAILED, SPECTATOR, WRONG_TEAM, MISSING_LEVEL, UNSAFE }

	public void processDue(long now, BiFunction<UUID, Home, ReturnResult> attempt) {
		if (preserveOriginal) state.savedAt = now;
		due(now).forEach((id, home) -> {
			ReturnResult result = attempt.apply(id, home);
			if (result == ReturnResult.WAIT) return;
			complete(id);
			if (result != ReturnResult.DONE) {
				SharedFateMod.LOGGER.warn("정거장 복귀 예약을 취소했습니다. 대상 {} 사유 {}", id, result);
			}
		});
	}

	public void complete(UUID id) {
		if (preserveOriginal) replacedHomes.add(id);
		if (state.homes.remove(id) != null || preserveOriginal) save();
	}

	public static void forget(UUID team) {
		if (!OpsMode.enabled || cached == null) return;
		if (cached.preserveOriginal) cached.forgottenTeams.add(team);
		if (cached.state.homes.values().removeIf(h -> h.team.equals(team)) || cached.preserveOriginal) cached.save();
	}
}
