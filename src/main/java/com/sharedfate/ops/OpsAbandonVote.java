package com.sharedfate.ops;

import java.util.*;

final class OpsAbandonVote {
	enum Change { IGNORED, UPDATED, REJECTED, PASSED }
	private int id;
	private UUID proposer;
	private Set<UUID> eligible = Set.of();
	private final Set<UUID> yes = new LinkedHashSet<>(), no = new LinkedHashSet<>();
	private long deadline;

	static int needed(int n) { return n / 2 + 1; }
	int needed() { return needed(eligible.size()); }
	int id() { return id; }
	UUID proposer() { return proposer; }
	int count() { return yes.size(); }
	boolean active() { return proposer != null; }
	int remaining(long now) { return active() ? (int) Math.max(0, deadline - now) : 0; }

	boolean canVote(UUID player) {
		return eligible.contains(player) && !yes.contains(player) && !no.contains(player);
	}

	Change propose(UUID player, List<UUID> online, long now) {
		if (active() || !online.contains(player)) return Change.IGNORED;
		id++;
		proposer = player;
		eligible = Set.copyOf(online);
		deadline = now + 30_000;
		return cast(player, id, true, now);
	}

	Change cast(UUID player, int ballot, boolean support, long now) {
		if (!active() || ballot != id || !canVote(player)) return Change.IGNORED;
		if (now >= deadline) return reject();
		(support ? yes : no).add(player);
		if (yes.size() >= needed()) return Change.PASSED;
		return eligible.size() - no.size() < needed() ? reject() : Change.UPDATED;
	}

	Change expire(long now) {
		return active() && now >= deadline ? reject() : Change.IGNORED;
	}

	// 접속을 끊으면 기권으로 돌리되 제안 당시의 정족수는 유지한다.
	void leave(UUID player) {
		yes.remove(player);
		no.remove(player);
	}

	OpsRun.Abandon result() {
		return new OpsRun.Abandon("vote", proposer, List.copyOf(yes), List.copyOf(no), needed(), eligible.size());
	}

	private Change reject() {
		close();
		return Change.REJECTED;
	}

	void close() {
		proposer = null;
		eligible = Set.of();
		yes.clear();
		no.clear();
	}
}
