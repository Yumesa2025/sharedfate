package com.sharedfate.ops;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;

final class OpsRun {
	private static final DateTimeFormatter UTC = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();
	static String timestamp(long millis) {
		return UTC.format(Instant.ofEpochMilli(millis));
	}

	record End(UUID uuid, String cause) {}
	record Perk(String id, String tier, UUID holder) {}
	record Player(UUID uuid, String name, double damage_taken, String last_damage_source,
			boolean online_at_end, String left_at) {}
	record Result(int schema_version, String run_id, String instance, String sharedfate_version,
			int sharedfate_run_number, String outcome, boolean counted, List<UUID> assigned,
			List<UUID> started_with, Set<UUID> turned_away, String assigned_at, String started_at,
			String ended_at, Long duration_ms, End ended_by, boolean dragon_killed,
			boolean dragon_trial_reached, Set<String> dimensions_reached, int team_level,
			Long world_seed, List<Perk> perks, List<Player> per_player) {}
	record Status(int schema_version, String instance, String state, String run_id,
			List<UUID> members, String sharedfate_version, String updated_at) {}

	final OpsFiles.Assignment assignment;
	final int number;
	long assignedAt;
	Long startedAt;
	List<UUID> started = List.of();
	Set<UUID> turnedAway = new LinkedHashSet<>();
	Set<String> dimensions = new LinkedHashSet<>();
	Map<UUID, String> names = new LinkedHashMap<>();
	Map<UUID, Long> left = new HashMap<>();
	Map<UUID, Double> damage = new HashMap<>();
	Map<UUID, String> sources = new HashMap<>();
	Map<String, UUID> holders = new HashMap<>();
	UUID lastHit, lastLeft;
	boolean trial;
	Result result;

	OpsRun(OpsFiles.Assignment assignment, int number, long now) {
		this.assignment = assignment;
		this.number = number;
		assignedAt = now;
	}

	String id() { return assignment.id(); }

	void start(Map<UUID, String> online, long now) {
		started = assignment.members().stream().filter(online::containsKey).toList();
		if (started.isEmpty()) throw new IllegalStateException("시작 인원 없음");
		startedAt = now;
		for (UUID id : started) names.put(id, online.get(id));
	}

	static Status status(OpsRun run, boolean ending, String instance, String version, long now) {
		String phase = ending ? "ending" : run == null ? "idle" : run.startedAt == null ? "waiting" : "running";
		List<UUID> allowed = switch (phase) {
			case "waiting" -> run.assignment.members();
			case "running" -> run.started;
			default -> List.of();
		};
		return new Status(1, instance, phase, run == null ? null : run.id(), allowed, version, timestamp(now));
	}

	void finish(String instance, String version, String outcome, long end, End by,
			int level, Long seed, List<Perk> perks) {
		if (result != null) return;
		List<Player> players = started.stream().map(id -> new Player(id, names.get(id),
				damage.getOrDefault(id, 0.0), sources.get(id), !left.containsKey(id),
				left.containsKey(id) ? timestamp(left.get(id)) : null)).toList();
		result = new Result(1, id(), instance, version, number, outcome, startedAt != null,
				assignment.members(), started, Set.copyOf(turnedAway), timestamp(assignedAt),
				startedAt == null ? null : timestamp(startedAt), timestamp(end),
				startedAt == null ? null : end - startedAt, by, outcome.equals("clear"),
				trial, new LinkedHashSet<>(dimensions), level, seed, perks, players);
	}
}
