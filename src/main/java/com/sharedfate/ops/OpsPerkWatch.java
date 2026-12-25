package com.sharedfate.ops;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.sharedfate.perk.Perk;
import com.sharedfate.perk.PerkRegistry;
import com.sharedfate.team.TeamState;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/** 모드 없는 관전 계정도 읽을 수 있도록 일반 채팅만 보낸다. */
public final class OpsPerkWatch {
	public enum Source { DIRECT, VOTE, ROULETTE, TIMEOUT, EXTRA }
	static final String EMPTY = "[관전] 아직 뽑은 증강이 없습니다.";

	private OpsPerkWatch() {}

	static boolean mayWatch(UUID id) {
		return OpsMode.isObserver(id);
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		Predicate<CommandSourceStack> allowed = PermissionPredicates.custom(
				context -> mayWatch(context.uuid()), false);
		Command<CommandSourceStack> show = context -> {
			var player = context.getSource().getPlayerOrException();
			if (!mayWatch(player.getUUID())) return 0;
			for (String line : OpsServer.watchedPerks()) player.sendSystemMessage(Component.literal(line));
			return 1;
		};
		dispatcher.register(Commands.literal("관전증강").requires(allowed).executes(show));
		dispatcher.register(Commands.literal("sfwatch").requires(allowed).executes(show)
				.then(Commands.literal("perks").executes(show)));
	}

	static String name(MinecraftServer server, UUID id) {
		var player = server.getPlayerList().getPlayer(id);
		return player != null ? OpsNameTags.plain(player)
				: server.services().nameToIdCache().get(id).map(NameAndId::name).orElse(null);
	}

	private static String label(Perk perk) {
		return "[" + perk.rarity().displayName() + "] " + perk.name();
	}

	static String label(String id) {
		return PerkRegistry.byId(id).map(OpsPerkWatch::label).orElse(id);
	}

	static <T> List<T> recipients(List<T> online, Function<T, UUID> uuid) {
		return online.stream().filter(player -> OpsMode.isObserver(uuid.apply(player))).toList();
	}

	public static void announce(MinecraftServer server, Perk perk, UUID chooser, Source source, List<String> gained) {
		if (!OpsMode.enabled || OpsMode.observers.isEmpty()) return;
		var observers = recipients(server.getPlayerList().getPlayers(), player -> player.getUUID());
		if (observers.isEmpty()) return;
		var extras = gained.stream().filter(id -> !id.equals(perk.id())).map(OpsPerkWatch::label).toList();
		String who = source == Source.DIRECT && chooser != null ? name(server, chooser) : null;
		var message = Component.literal(notification(source, who, label(perk), extras));
		for (var observer : observers) observer.sendSystemMessage(message);
	}

	static String notification(Source source, String who, String perk, List<String> extras) {
		String action = switch (source) {
			case DIRECT -> (who == null ? "알 수 없음" : who + "님이") + " " + perk + " 선택";
			case VOTE -> "팀 투표로 " + perk + " 선택";
			case ROULETTE -> "팀 투표 동점으로 룰렛을 돌려 " + perk + " 선택";
			case TIMEOUT -> "시간 초과로 " + perk + " 무작위 선택";
			case EXTRA -> throw new IllegalArgumentException("함께 받은 증강은 따로 알리지 않습니다.");
		};
		return "[관전] " + action + (extras.isEmpty() ? "" : " (함께 받음: " + String.join(", ", extras) + ")");
	}

	static List<String> lines(TeamState state, OpsRun run, Function<UUID, String> names,
			Function<String, String> labels) {
		if (state.ownedPerks.isEmpty()) return List.of(EMPTY);
		List<String> lines = new ArrayList<>();
		lines.add("[관전] 이번 판 증강 " + state.ownedPerks.size() + "개");
		for (String id : state.ownedPerks) {
			var choice = run.choices.get(id);
			UUID owner = choice != null && choice.chooser() != null ? choice.chooser() : state.perkOwners.get(id);
			// 보유자가 나중에 배정되어도 투표나 함께 받은 증강의 선택자로 표시하지 않는다.
			String detail = switch (run.perkSources.getOrDefault(id, Source.DIRECT)) {
				case VOTE -> "팀 투표";
				case ROULETTE -> "팀 투표 룰렛";
				case EXTRA -> "함께 받음";
				case TIMEOUT -> "시간 초과" + (owner == null ? "" : " · " + playerName(names.apply(owner)));
				case DIRECT -> owner == null ? "알 수 없음" : playerName(names.apply(owner));
			};
			if (choice != null) detail += " (" + choice.level() + "레벨)";
			lines.add(lines.size() + ". " + labels.apply(id) + " — " + detail);
		}
		return lines;
	}

	private static String playerName(String name) {
		return name == null ? "알 수 없음" : name + "님";
	}
}
