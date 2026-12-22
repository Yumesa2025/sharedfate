package com.sharedfate.sync;

import com.sharedfate.SharedFateMod;
import com.sharedfate.ops.OpsMode;
import com.sharedfate.ops.OpsServer;
import com.sharedfate.perk.OpsRejoin;
import com.sharedfate.perk.OpsRejoin.ReturnResult;
import com.sharedfate.perk.PerkChoiceSession;
import com.sharedfate.perk.effect.SwapExplosionEffect;
import com.sharedfate.team.ShareTeam;
import com.sharedfate.team.TeamManager;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.random.RandomGenerator;

/**
 * 골드 「정거장」의 실행부. 위치 교환 순간 전원이 무작위로 뽑힌 한 명(목적지)의 자리로
 * 모이고, 15초 뒤 목적지가 아니었던 사람들만 각자 원래 자리로 돌아간다.
 *
 * <h2>목적지</h2>
 * <p>매 교환마다 새로 무작위로 뽑는다({@link PositionSwapManager.Position#gather}). 목적지가
 * 된 사람은 애초에 안 움직이므로 복귀 대상도 아니다.
 *
 * <h2>운영 모드에서만 복귀할 자리를 검사한다</h2>
 * <p>일반 모드에서는 15초 사이에 원래 자리가 용암·몹·블록으로 막혔거나 폭발로 파여 있어도 그대로 보낸다.
 *
 * <h2>복귀에는 폭발이 붙지 않는다</h2>
 * <p>모이는 순간에는 {@code swap_explosion}이 각자의 옛 자리에서 한 번씩 터지지만(폭발
 * 교환과 같은 방식), 흩어지는 순간에는 안 터뜨린다. 전원이 같은 좌표(정거장)에서 동시에
 * 흩어지므로, 거기에도 터뜨리면 같은 자리에 폭발이 여러 발 겹쳐 터지고 한 번의 교환에
 * 폭발이 사실상 두 배가 된다.
 *
 * <h2>주기 타이머를 얼리지 않는다</h2>
 * <p>복귀를 기다리는 동안에도
 * {@code TeamState.advancePositionSwapTick}은 평소대로 흐른다. 그래서 복귀 대기 중에 다음
 * 교환 주기가 먼저 오면, {@link #beginGather}를 다시 부르는 것만으로 이전 복귀 예약이
 * 새 모임으로 덮여 사라진다({@link #PENDING}의 같은 키에 새로 넣으면 끝이다) — "복귀를
 * 생략하고 곧바로 새 모임을 시작한다"는 규칙이 별도 처리 없이 자연스럽게 성립한다.
 */
public final class RallyPointManager {
	/** 모인 뒤 복귀까지 기다리는 시간. 15초다. */
	static final int RETURN_DELAY_TICKS = 300;

	private static final Map<UUID, PendingReturn> PENDING = new ConcurrentHashMap<>();

	private RallyPointManager() {
	}

	/** 이 팀이 지금 복귀를 기다리는 중인가. 시험·진단용. */
	public static boolean hasPendingReturn(UUID teamId) {
		return PENDING.containsKey(teamId);
	}

	/** 서버가 멈출 때 대기 중이던 복귀를 모두 지운다. */
	public static void reset() {
		PENDING.clear();
	}

	/** 팀이 전멸·해체될 때 그 팀의 대기만 지운다. */
	public static void forget(UUID teamId) {
		PENDING.remove(teamId);
		OpsRejoin.forget(teamId);
	}

	/**
	 * 전원을 무작위 한 명의 자리로 모으고, 이동한 사람들의 15초 뒤 복귀를 예약한다.
	 *
	 * <p>옮기다 한 명이라도 실패하면 {@code TeamGathering.gatherTeam}과 같은 정책으로 이미
	 * 옮긴 사람을 되돌리고 아무 예약도 남기지 않는다.
	 *
	 * @param players 모일 사람들. {@code PositionSwapManager} 가 이미 골드 「열외」
	 *                ({@code swap_exempt})를 빼고 넘긴다. 그래서 목적지로 뽑히는 사람도 열외가
	 *                아니다 — 열외는 제자리에 남고, 나머지가 그 사람 없이 모인다
	 */
	public static void beginGather(ShareTeam team, List<ServerPlayer> players,
			RandomGenerator random, List<SwapExplosionEffect> explosions) {
		if (players.size() < 2) {
			return;
		}
		if (OpsMode.enabled) {
			// 재접속한 틱에 다음 집합이 겹쳐도 밀린 복귀를 덮어쓰지 않는다.
			var server = players.getFirst().level().getServer();
			var due = OpsRejoin.current(server).due(server.overworld().getGameTime());
			players = players.stream().filter(player -> !due.containsKey(player.getUUID())).toList();
			if (players.size() < 2) return;
		}
		// 엔드 전투 중에는 기준점을 엔드 안으로 돌린다. 까닭은 TeamGathering.gatherTeam 과 같다.
		int anchor = EndFightTeleportLock.preferEndAnchor(players, random.nextInt(players.size()));
		List<PositionSwapManager.Position> origins =
				players.stream().map(PositionSwapManager.Position::capture).toList();
		PositionSwapManager.Position destination = origins.get(anchor);

		for (int index = 0; index < players.size(); index++) {
			if (index == anchor || destination.gather(players.get(index))) {
				continue;
			}
			PositionSwapManager.rollback(players, origins, index);
			Component failure = Component.literal("정거장으로 모으지 못해 원래 위치로 되돌렸습니다.");
			players.forEach(player -> player.sendSystemMessage(failure));
			SharedFateMod.LOGGER.warn("정거장 집합 중 {} 이동이 실패했습니다.",
					players.get(index).getPlainTextName());
			return;
		}

		List<UUID> moverIds = new ArrayList<>();
		List<PositionSwapManager.Position> moverOrigins = new ArrayList<>();
		for (int index = 0; index < players.size(); index++) {
			if (index == anchor) {
				continue;
			}
			moverIds.add(players.get(index).getUUID());
			moverOrigins.add(origins.get(index));
		}
		Set<UUID> immune = PositionSwapManager.rallyImmunity(players.get(anchor).getUUID(), moverIds);
		for (var origin : moverOrigins) {
			for (SwapExplosionEffect explosion : explosions) {
				PositionSwapManager.scheduleSwapExplosion(origin, immune, explosion);
			}
		}

		announce(players, players.get(anchor).getPlainTextName());
		if (OpsMode.enabled) {
			var server = destination.level().getServer();
			long now = server.overworld().getGameTime();
			Map<UUID, OpsRejoin.Home> homes = new HashMap<>();
			for (int i = 0; i < moverIds.size(); i++) {
				var pos = moverOrigins.get(i);
				homes.put(moverIds.get(i), new OpsRejoin.Home(team.teamId(),
						pos.level().dimension().identifier().toString(), pos.x(), pos.y(), pos.z(),
						pos.yaw(), pos.pitch(), now + RETURN_DELAY_TICKS));
			}
			OpsRejoin.current(server).gather(players.stream().map(ServerPlayer::getUUID).toList(), homes, now);
			return;
		}
		// 같은 팀 키에 새로 넣으면 이전에 대기 중이던 복귀는 조용히 사라진다.
		PENDING.put(team.teamId(), new PendingReturn(moverIds, moverOrigins, RETURN_DELAY_TICKS));
	}

	/** 대기 중인 복귀들을 한 틱씩 줄이고, 다 된 것은 돌려보낸다. */
	public static void tick(MinecraftServer server) {
		if (server != null && OpsMode.enabled) {
			var data = OpsRejoin.current(server);
			if (!PerkChoiceSession.isActive() && !WorldResetCoordinator.countingDown() && !OpsServer.decided()) {
				returnDue(server, data);
			}
			return;
		}
		// 게임 오버 카운트다운 5초 동안은 복귀시키지 않는다. 「정거장」의 복귀 지점은 검사를
		// 거치지 않으므로, 종료 직전에 옮기면 막힌 자리에 박힌 채 저장될 수 있다.
		if (server == null || PENDING.isEmpty() || PerkChoiceSession.isActive()
				|| WorldResetCoordinator.countingDown()) {
			return;
		}
		for (UUID teamId : List.copyOf(PENDING.keySet())) {
			PendingReturn pending = PENDING.get(teamId);
			if (pending == null) {
				continue;
			}
			if (pending.ticksLeft > 0) {
				pending.ticksLeft--;
				continue;
			}
			returnHome(server, pending);
			PENDING.remove(teamId);
		}
	}

	/**
	 * 원래 자리로 그대로 돌려보낸다. <b>안전성 검사는 하지 않는다.</b> 15초 사이에 그 자리가
	 * 용암·구덩이·블록으로 막혔어도 검사 없이 보낸다.
	 *
	 * <p>딱 하나 보는 것이 엔드 전투다. 여기가 들고 있는 좌표는 <b>15초 전</b>의 것이라,
	 * 그사이에 팀이 엔드로 소환됐으면 이 복귀가 전원을 엔드 밖 옛 자리로 도로 끌어낸다.
	 * 그 사람은 제자리(엔드)에 남기고 「돌아왔습니다」도 보내지 않는다.
	 */
	private static void returnHome(MinecraftServer server, PendingReturn pending) {
		for (int i = 0; i < pending.moverIds.size(); i++) {
			ServerPlayer mover = server.getPlayerList().getPlayer(pending.moverIds.get(i));
			if (mover == null || mover.isRemoved() || mover.isDeadOrDying()) {
				continue;
			}
			if (!moveHome(mover, pending.moverOrigins.get(i))) {
				SharedFateMod.LOGGER.warn("정거장 복귀 중 {} 이동이 실패했습니다.", mover.getPlainTextName());
			}
		}
	}

	/** 복귀 시각이 지난 사람은 다시 접속해 이동할 수 있는 첫 틱에 처리한다. */
	private static void returnDue(MinecraftServer server, OpsRejoin data) {
		data.processDue(server.overworld().getGameTime(), (id, home) -> {
			ServerPlayer mover = server.getPlayerList().getPlayer(id);
			if (mover == null || mover.isRemoved()) return ReturnResult.WAIT;
			if (mover.isSpectator()) return cancelReturn(mover, ReturnResult.SPECTATOR);
			ShareTeam team = TeamManager.get(server).teamOf(id);
			if (team == null || !team.teamId().equals(home.team())) return cancelReturn(mover, ReturnResult.WRONG_TEAM);
			if (mover.isDeadOrDying()) return ReturnResult.WAIT;
			var dimension = Identifier.tryParse(home.dimension());
			if (dimension == null) return cancelReturn(mover, ReturnResult.MISSING_LEVEL);
			var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
			if (level == null) return cancelReturn(mover, ReturnResult.MISSING_LEVEL);
			if (EndFightTeleportLock.blocks(mover, level)) {
				EndFightTeleportLock.refuse(mover);
				return ReturnResult.DONE;
			}
			var spot = RallyLanding.find(level, new Vec3(home.x(), home.y(), home.z()),
					mover.getDimensions(mover.getPose()), level.getWorldBorder()::isWithinBounds);
			if (spot == null) return cancelReturn(mover, ReturnResult.UNSAFE);
			var origin = new PositionSwapManager.Position(level, spot.x, spot.y, spot.z, home.yaw(), home.pitch());
			return moveHome(mover, origin) ? ReturnResult.DONE : cancelReturn(mover, ReturnResult.FAILED);
		});
	}

	private static ReturnResult cancelReturn(ServerPlayer mover, ReturnResult reason) {
		mover.sendSystemMessage(Component.translatableWithFallback("sharedfate.rally.return_cancelled",
				"원래 자리로 돌아갈 수 없어 정거장에 그대로 남았습니다."));
		return reason;
	}

	private static boolean moveHome(ServerPlayer mover, PositionSwapManager.Position origin) {
		if (EndFightTeleportLock.blocks(mover, origin.level())) {
			EndFightTeleportLock.refuse(mover);
			// 기존 규칙대로 엔드에 남긴다. 잠금이 풀린 뒤 옛 자리로 끌어내지 않는다.
			return true;
		}
		if (origin.teleport(mover)) {
			mover.sendSystemMessage(Component.literal("정거장에서 원래 자리로 돌아왔습니다."));
			return true;
		}
		return false;
	}

	private static void announce(List<ServerPlayer> players, String anchorName) {
		Component message = Component.literal("정거장으로 모였습니다. (" + anchorName + "님 위치, 15초 뒤 복귀)");
		for (ServerPlayer player : players) {
			player.sendSystemMessage(message);
		}
		TitleMessenger.showTitle(players,
				Component.literal("정거장!").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD),
				Component.literal(anchorName + "님의 위치").withStyle(ChatFormatting.WHITE),
				0, 30, 10);
	}

	/** {@code LivingEntityEvents.AFTER_DEATH} 에 붙는 지점. 팀이 전멸하면 대기 중이던 복귀를 지운다. */
	public static void onDeath(LivingEntity entity, DamageSource source) {
		if (!(entity instanceof ServerPlayer player)) {
			return;
		}
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		ShareTeam team = TeamManager.get(server).teamOf(player.getUUID());
		if (team != null) {
			forget(team.teamId());
		}
	}

	/** 복귀를 기다리는 팀 하나. 저장하지 않는다 — 서버가 다시 뜨면 처음부터 다시 시작해도 된다. */
	private static final class PendingReturn {
		final List<UUID> moverIds;
		final List<PositionSwapManager.Position> moverOrigins;
		int ticksLeft;

		PendingReturn(List<UUID> moverIds, List<PositionSwapManager.Position> moverOrigins, int ticksLeft) {
			this.moverIds = moverIds;
			this.moverOrigins = moverOrigins;
			this.ticksLeft = ticksLeft;
		}
	}
}
