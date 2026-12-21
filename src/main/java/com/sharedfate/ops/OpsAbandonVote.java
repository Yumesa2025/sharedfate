package com.sharedfate.ops;

import com.sharedfate.ops.OpsServer.AbandonAction;
import java.util.*;
import java.util.function.BiConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.*;

final class OpsAbandonVote {
	enum Change { IGNORED, PROMPTED, UPDATED, REJECTED, PASSED }
	private UUID proposer;
	private String proposerName;
	private Set<UUID> eligible = Set.of();
	private final Set<UUID> yes = new LinkedHashSet<>(), no = new LinkedHashSet<>();
	private final Map<UUID, Long> confirmations = new HashMap<>();
	private long deadline;
	private boolean reminded;

	static int needed(int n) { return n / 2 + 1; }
	private int needed() { return needed(eligible.size()); }
	UUID proposer() { return proposer; }
	boolean active() { return proposer != null; }

	private boolean canVote(UUID player) {
		return eligible.contains(player) && !yes.contains(player) && !no.contains(player);
	}

	private static Component button(String label, String action, String hint, ChatFormatting color) {
		return Component.literal(label).withStyle(style -> style.withColor(color)
				.withClickEvent(new ClickEvent.RunCommand("/shareteam abandon " + action))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(hint))));
	}

	private String tally() { return "찬성 " + yes.size() + "/" + needed(); }

	private Component notice(long now) {
		long seconds = (deadline - now + 999) / 1000;
		return Component.literal("[SharedFate] " + proposerName + "님이 도전 포기를 제안했습니다. "
				+ tally() + " · " + seconds + "초  ")
				.append(button("[포기]", "yes", "도전 포기에 찬성합니다.", ChatFormatting.RED))
				.append(" ").append(button("[반대]", "no", "도전 포기에 반대합니다.", ChatFormatting.GRAY))
				.append(" (/포기 · /포기 반대)");
	}

	private void announce(Component message, BiConsumer<UUID, Component> send) {
		for (UUID id : eligible) send.accept(id, message);
	}

	Change command(UUID player, String name, AbandonAction action, List<UUID> online, long now,
			BiConsumer<UUID, Component> send) {
		if (!online.contains(player)) return Change.IGNORED;
		if (active() && now >= deadline) reject(send);
		if (!active()) {
			if (action == AbandonAction.ASK && now >= confirmations.getOrDefault(player, Long.MIN_VALUE)) {
				confirmations.put(player, now + 30_000);
				send.accept(player, Component.literal("정말 도전을 포기하자고 제안할까요? ")
						.append(button("[제안하기]", "confirm", "도전 포기를 제안하고 찬성합니다.", ChatFormatting.RED))
						.append(" (30초 안에 /포기 를 한 번 더 쳐도 됩니다)"));
				return Change.PROMPTED;
			}
			if (action == AbandonAction.YES || action == AbandonAction.NO) {
				send.accept(player, Component.literal("진행 중인 포기 투표가 없습니다."));
				return Change.IGNORED;
			}
			confirmations.clear();
			proposer = player;
			proposerName = name;
			eligible = Set.copyOf(online);
			deadline = now + 30_000;
			reminded = false;
			yes.add(player);
			announce(notice(now), send);
		} else {
			if (!canVote(player)) {
				send.accept(player, Component.literal(eligible.contains(player)
						? "이미 투표했습니다." : "제안 당시 접속한 참가자만 투표할 수 있습니다."));
				return Change.IGNORED;
			}
			boolean support = action != AbandonAction.NO;
			(support ? yes : no).add(player);
			announce(Component.literal("[SharedFate] " + name + "님 " + (support ? "찬성" : "반대")
					+ " · " + tally()), send);
		}
		if (yes.size() >= needed()) {
			announce(Component.literal("[SharedFate] 도전 포기가 가결되었습니다. 잠시 뒤 라이브로 돌아갑니다."), send);
			return Change.PASSED;
		}
		return eligible.size() - no.size() < needed() ? reject(send) : Change.UPDATED;
	}

	void rejoin(UUID player, long now, BiConsumer<UUID, Component> send) {
		if (eligible.contains(player) && now < deadline) send.accept(player, notice(now));
	}

	Change tick(long now, BiConsumer<UUID, Component> send) {
		if (!active()) return Change.IGNORED;
		if (now >= deadline) return reject(send);
		if (!reminded && deadline - now <= 10_000) {
			reminded = true;
			Component message = notice(now);
			for (UUID id : eligible) if (canVote(id)) send.accept(id, message);
		}
		return Change.IGNORED;
	}

	// 접속을 끊으면 기권으로 돌리되 제안 당시의 정족수는 유지한다.
	void leave(UUID player) {
		confirmations.remove(player);
		yes.remove(player);
		no.remove(player);
	}

	OpsRun.Abandon result() {
		return new OpsRun.Abandon("vote", proposer, List.copyOf(yes), List.copyOf(no), needed(), eligible.size());
	}

	private Change reject(BiConsumer<UUID, Component> send) {
		announce(Component.literal("[SharedFate] 도전 포기가 부결되었습니다(반대 또는 시간 초과)."), send);
		close();
		return Change.REJECTED;
	}

	void close() {
		confirmations.clear();
		proposer = null;
		eligible = Set.of();
		yes.clear();
		no.clear();
	}
}
