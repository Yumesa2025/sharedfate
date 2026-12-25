package com.sharedfate.ops;

import com.google.gson.JsonObject;
import com.sharedfate.team.TeamState;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import java.util.function.Predicate;

final class OpsRun {
	private static final DateTimeFormatter UTC = new DateTimeFormatterBuilder().appendInstant(3).toFormatter();
	static String timestamp(long millis) {
		return UTC.format(Instant.ofEpochMilli(millis));
	}

	record End(UUID uuid, String cause) {}
	record Choice(UUID chooser, String at, int level) {}
	record Perk(String id, String tier, UUID holder, UUID chosen_by, String chosen_at, Integer chosen_level,
			String name_ko) {}
	record Player(UUID uuid, String name, double damage_taken, String last_damage_source,
			boolean online_at_end, String left_at, boolean died, String died_at, double damage_dealt, int mob_kills) {}
	record Abandon(String reason, UUID proposed_by, List<UUID> yes, List<UUID> no, Integer needed, Integer eligible) {}
	record Result(int schema_version, String run_id, String instance, String sharedfate_version,
			Integer sharedfate_run_number, String outcome, boolean counted, boolean test, List<UUID> assigned,
			List<UUID> started_with, Set<UUID> turned_away, String assigned_at, String started_at,
			String ended_at, Long duration_ms, End ended_by, boolean dragon_killed,
			boolean dragon_trial_reached, Set<String> dimensions_reached, int team_level,
			Long world_seed, List<Perk> perks, List<Player> per_player, JsonObject options, int rerolls_used, Abandon abandon,
			String cancel_reason) {
		Result {
			// 예전 체크포인트와 이미 공개한 결과에 같은 기본값을 적용한다.
			if ("cancelled".equals(outcome) && cancel_reason == null) cancel_reason = "no_show";
			// 이전 체크포인트의 포기는 전원 오프라인뿐이다.
			if ("abandoned".equals(outcome) && abandon == null)
				abandon = new Abandon("offline", null, List.of(), List.of(), null, null);
		}
		boolean returnPlayers() { return abandon == null || "vote".equals(abandon.reason()); }
		boolean returnPlayers(boolean observerPresent) {
			return returnPlayers() || (resetWorld() && observerPresent);
		}
		boolean grace() {
			return "wipe".equals(outcome) || "clear".equals(outcome)
					|| "abandoned".equals(outcome) && returnPlayers();
		}
		boolean resetWorld() { return !"cancelled".equals(outcome); }
	}
	record Status(int schema_version, String instance, String state, String run_id,
			List<UUID> members, List<UUID> started_members, String started_at,
			String sharedfate_version, String updated_at, List<OpsOptions> run_options) {
		List<UUID> allowed() {
			return switch (state) {
				case "waiting" -> members;
				case "running" -> started_members;
				default -> List.of();
			};
		}
	}

	OpsFiles.Assignment assignment;
	final int number;
	// 이전 체크포인트에는 운영 전용 번호가 없다.
	int resultNumber;
	final long assignedAt;
	Long lastOnline;
	Map<UUID, Long> lastSeen;
	Long startedAt;
	// 이전 체크포인트에서 이미 시작한 회차는 추가 지급하지 않는다.
	boolean rallyShardPending;
	List<UUID> started = List.of();
	Set<UUID> turnedAway = new LinkedHashSet<>();
	Set<String> dimensions = new LinkedHashSet<>();
	Map<UUID, String> names = new LinkedHashMap<>();
	Map<UUID, Long> left = new HashMap<>();
	Map<UUID, Double> damage = new HashMap<>();
	Map<UUID, String> sources = new HashMap<>();
	Map<String, UUID> holders = new HashMap<>();
	Map<String, Choice> choices = new HashMap<>();
	// 선택자가 없는 투표와 연쇄 지급도 구분한다. 결과 파일에는 내보내지 않는다.
	Map<String, OpsPerkWatch.Source> perkSources = new HashMap<>();
	Map<UUID, Double> dealt = new HashMap<>();
	Map<UUID, Integer> kills = new HashMap<>();
	int rerollsUsed;
	UUID lastHit, lastLeft;
	boolean trial;
	Result result;

	OpsRun(OpsFiles.Assignment assignment, int number, long now) {
		this.assignment = assignment;
		this.number = number;
		assignedAt = now;
	}

	String id() { return assignment.id(); }

	// 서버 기본 체력이 바뀌어도 접수 때 확정한 설정을 유지한다.
	boolean matches(OpsFiles.Assignment claimed) {
		return id().equals(claimed.id()) && assignment.created() == claimed.created()
				&& assignment.members().equals(claimed.members());
	}

	void upgrade(OpsFiles.Assignment claimed) {
		if (assignment.options() == null) assignment = claimed;
		if (perkSources == null) perkSources = new HashMap<>();
		if (choices == null) choices = new HashMap<>();
		if (dealt == null) dealt = new HashMap<>();
		if (kills == null) kills = new HashMap<>();
	}

	void combat(UUID player, double amount, boolean killed) {
		if (startedAt == null || result != null || !started.contains(player)) return;
		if (Double.isFinite(amount) && amount > 0) dealt.merge(player, amount, Double::sum);
		if (killed) kills.merge(player, 1, Integer::sum);
	}

	void choice(TeamState state, String id, UUID chooser, int level, long now, String rerollId) {
		// 환골탈태 직후 같은 ID가 다시 뽑혀도 새 증강이다. 연쇄 지급으로 받은 환골탈태에는 선택자가 없다.
		if (rerollId != null) {
			choices.clear();
			if (!rerollId.equals(id)) return;
		}
		choices.keySet().retainAll(state.ownedPerks);
		if (chooser != null) choices.put(id, new Choice(chooser, timestamp(now), level));
		else choices.remove(id);
	}

	void recordSources(String id, OpsPerkWatch.Source source, List<String> gained, String rerollId) {
		if (rerollId != null) perkSources.clear();
		for (String added : gained) perkSources.put(added, added.equals(id) ? source : OpsPerkWatch.Source.EXTRA);
	}

	void start(Map<UUID, String> online, long now) {
		started = assignment.members().stream().filter(online::containsKey).toList();
		if (started.isEmpty()) throw new IllegalStateException("시작 인원 없음");
		startedAt = now;
		rallyShardPending = started.size() >= 2;
		lastSeen = new HashMap<>();
		seen(now);
		for (UUID id : started) names.put(id, online.get(id));
	}

	void grantRallyShard(UUID leader, Predicate<UUID> giveIfOnline) {
		if (!rallyShardPending || result != null) return;
		if (leader != null && started.contains(leader) && giveIfOnline.test(leader)) {
			rallyShardPending = false;
			return;
		}
		for (UUID id : started) {
			if (!id.equals(leader) && giveIfOnline.test(id)) {
				rallyShardPending = false;
				return;
			}
		}
	}

	static Status status(OpsRun run, boolean ending, String instance, String version, long now, boolean available,
			List<OpsOptions> options) {
		if (!available || run == null)
			return new Status(1, instance, available ? "idle" : "unavailable", null,
					List.of(), List.of(), null, version, timestamp(now), options);
		String phase = ending ? "ending" : run.startedAt == null ? "waiting" : "running";
		return new Status(1, instance, phase, run.id(), run.assignment.members(), run.started,
				run.startedAt == null ? null : timestamp(run.startedAt), version, timestamp(now), options);
	}

	void finish(String instance, String version, String outcome, long end, End by,
			int level, Long seed, List<Perk> perks) {
		finish(instance, version, outcome, end, by, level, seed, perks, false);
	}

	void finish(String instance, String version, String outcome, long end, End by,
			int level, Long seed, List<Perk> perks, boolean test) {
		finish(instance, version, outcome, end, by, level, seed, perks, test, null);
	}

	void finish(String instance, String version, String outcome, long end, End by,
			int level, Long seed, List<Perk> perks, boolean test, Abandon abandon) {
		finish(instance, version, outcome, end, by, level, seed, perks, test, abandon, null);
	}

	void cancel(String instance, String version, long end, String reason) {
		finish(instance, version, "cancelled", end, null, 0, null, List.of(), false, null, reason);
	}

	private void finish(String instance, String version, String outcome, long end, End by,
			int level, Long seed, List<Perk> perks, boolean test, Abandon abandon, String cancelReason) {
		if (result != null) return;
		boolean testClear = test && "clear".equals(outcome);
		// 첫 사망 판정 직후 같은 틱에 접속 중인 나머지 팀원도 함께 사망한다.
		List<Player> players = started.stream().map(id -> {
			boolean died = "wipe".equals(outcome) && !left.containsKey(id);
			return new Player(id, names.get(id),
					damage.getOrDefault(id, 0.0), sources.get(id), !left.containsKey(id),
					left.containsKey(id) ? timestamp(left.get(id)) : null, died, died ? timestamp(end) : null,
					dealt.getOrDefault(id, 0.0), kills.getOrDefault(id, 0));
		}).toList();
		result = new Result(1, id(), instance, version, startedAt == null ? null : (resultNumber == 0 ? number : resultNumber), outcome,
				!testClear && ("wipe".equals(outcome) || "clear".equals(outcome)), testClear,
				assignment.members(), started, Set.copyOf(turnedAway), timestamp(assignedAt),
				startedAt == null ? null : timestamp(startedAt), timestamp(end),
				startedAt == null ? null : end - startedAt, by, outcome.equals("clear"),
				trial, new LinkedHashSet<>(dimensions), level, seed, perks, players,
				OpsOptions.values(assignment.options()), rerollsUsed, abandon, cancelReason);
	}

	void seen(long now) {
		for (UUID id : started) if (!left.containsKey(id)) {
			lastSeen.put(id, now);
			lastOnline = now;
		}
	}

	void depart(UUID id, long now) {
		seen(now);
		left.put(id, now);
		lastLeft = id;
	}

	void restoreOffline() {
		// 이전 형식의 저장 파일에는 접속 표본이 없다.
		if (lastSeen == null) lastSeen = new HashMap<>();
		if (lastOnline == null) lastOnline = left.values().stream().max(Long::compare).orElse(startedAt);
		for (UUID id : started) left.putIfAbsent(id, lastSeen.getOrDefault(id, lastOnline));
	}

	End abandonedBy() { return lastLeft == null ? null : new End(lastLeft, null); }

	boolean waitForCelebration(boolean playing, boolean empty) {
		return playing && !empty && "clear".equals(result.outcome());
	}
}
