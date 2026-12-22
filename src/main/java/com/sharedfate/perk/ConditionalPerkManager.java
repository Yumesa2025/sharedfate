package com.sharedfate.perk;

import com.sharedfate.ops.OpsMode;
import com.sharedfate.SharedFateMod;
import com.sharedfate.perk.effect.ConditionalEffect;
import com.sharedfate.perk.effect.SneakSpeedEffect;
import com.sharedfate.perk.effect.ToolMismatchSlowEffect;
import com.sharedfate.team.TeamLookup;
import com.sharedfate.team.TeamState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * 조건부 증강({@code conditional})의 주기 평가부.
 *
 * <p>다른 효과들은 {@link PerkEffect#apply} 로 한 번 붙이면 끝이지만, 조건부 효과는 허기나
 * 체력처럼 수시로 변하는 값을 본다. 그래서 누군가 주기적으로 "지금도 그 조건이 맞는지"를
 * 물어봐야 한다. 그 역할만 하는 곳이다.
 *
 * <p>공유 체력·허기를 집계한 뒤 매 틱 한 번 판정한다. 판정이 바뀌어야 수정자를 바꾼다.
 *
 * <h2>피해 배율 조회 대상</h2>
 * <p>{@link PerkEffect#damageDealtMultiplier} 에는 플레이어 인자가 없어서, 조건부 효과 혼자서는
 * 누구를 기준으로 판정할지 알 수 없다. 배율을 모으는 자리가 조회를 시작하면서
 * {@link #beginMultiplierLookup} 으로 대상 플레이어를 적어 두고, 조건부 효과가
 * {@link #multiplierContext} 로 그것을 읽는다. 서버 스레드에서만 오가고 조회할 때마다
 * 덮어쓰므로 남아 있는 값이 문제를 일으키지 않는다.
 *
 * <p>이 장치는 조건부 효과 전용이 아니다. 배율 조회에 플레이어 인자가 없다는 문제는 모든
 * 래퍼 효과가 똑같이 겪으므로, {@code holder}
 * ({@link com.sharedfate.perk.effect.HolderEffect}) 도 "지금 배율을 묻는 사람이 보유자인가"를
 * 여기서 알아낸다.
 */
public final class ConditionalPerkManager {
	/** 지금 피해 배율을 모으고 있는 대상. 없으면 null. */
	private static volatile @Nullable UUID multiplierContext;

	/** 같은 경고로 로그를 채우지 않기 위한 표시. */
	private static volatile boolean warned;

	private ConditionalPerkManager() {
	}

	// ------------------------------------------------------------------ 주기 평가

	/** 접속 중인 플레이어들의 조건을 다시 본다. 바뀐 사람에게만 효과를 갈아 끼운다. */
	public static void tick(@Nullable MinecraftServer server) {
		if (server == null) {
			return;
		}
		for (ServerPlayer player : List.copyOf(OpsMode.participants(server.getPlayerList().getPlayers()))) {
			refreshPlayer(player);
		}
	}

	/**
	 * 한 플레이어가 가진 조건부 효과를 모두 다시 본다.
	 *
	 * <p>팀이 없거나 증강이 꺼져 있거나 보유 증강이 없으면 아무 일도 하지 않는다.
	 * 증강 풀이 비어 있는 서버에서는 이 메서드가 곧바로 되돌아간다.
	 */
	public static void refreshPlayer(@Nullable ServerPlayer player) {
		if (player == null) {
			return;
		}
		TeamState state = TeamLookup.stateOf(player.getUUID());
		if (state == null || !state.perksEnabled || state.ownedPerks.isEmpty()) {
			return;
		}
		// 대가로 표시된 효과는 세트 「방어 3단계」를 켠 팀에서 다시 보지 않는다. 이 줄이 없으면
		// PerkManager.refreshPlayer 가 걷어낸 것을 여기가 다음 틱에 도로 붙인다 — 조건부는
		// 자기 하위 효과를 스스로 붙였다 떼기 때문이다.
		PerkDrawbacks.Waiver waiver = PerkDrawbacks.waiverFor(state);
		for (String perkId : state.ownedPerks) {
			Perk perk = PerkRegistry.byId(perkId).orElse(null);
			if (perk == null) {
				continue;
			}
			for (PerkEffect effect : perk.effects()) {
				try {
					if (waiver.waives(perk, effect)) {
						if (effect instanceof SneakSpeedEffect sneakSpeed) sneakSpeed.remove(player);
						continue;
					}
					if (effect instanceof SneakSpeedEffect sneakSpeed) {
						sneakSpeed.refresh(player);
					} else if (effect instanceof ConditionalEffect conditional) {
						Boolean before = conditional.appliedCondition(player.getUUID());
						if (conditional.refresh(player) && PerkProcFeedback.announcesConditional(
								conditional, before, conditional.appliedCondition(player.getUUID()))) {
							// 조건이 막 맞은 순간 한 번만 알린다(「포식자」·「무결점」·「아가미」 등).
							PerkProcFeedback.fire(player, perk.id());
						}
					} else if (effect instanceof ToolMismatchSlowEffect toolMismatch) {
						toolMismatch.refresh(player);
					}
				} catch (RuntimeException error) {
					warnOnce(perk.id(), error);
				}
			}
		}
	}

	// ------------------------------------------------------------------ 피해 배율 문맥

	/** 이제부터 이 플레이어를 기준으로 배율을 모은다고 알린다. */
	public static void beginMultiplierLookup(@Nullable ServerPlayer player) {
		multiplierContext = player == null ? null : player.getUUID();
	}

	/** 지금 배율 조회의 대상. 알 수 없으면 null. */
	public static @Nullable UUID multiplierContext() {
		return multiplierContext;
	}

	/**
	 * 테스트가 살아 있는 플레이어 없이 배율 문맥을 세울 때 쓴다.
	 *
	 * <p>{@link #beginMultiplierLookup} 은 {@code ServerPlayer} 를 받는데, 시험에서는 그것을
	 * 만들 수 없다. 실제 경로는 그대로 두고 UUID 만 직접 넣을 길을 열어 둔다.
	 */
	static void beginMultiplierLookupForTesting(@Nullable UUID playerId) {
		multiplierContext = playerId;
	}

	// ------------------------------------------------------------------ 정리

	/** 서버가 멈출 때 주기 상태와 효과마다 기억해 둔 판정을 비운다. */
	public static void reset() {
		multiplierContext = null;
		warned = false;
		// 한 번만 남기기로 한 경고도 함께 되돌린다. 그러지 않으면 첫 회차에 한 번 실패한 뒤로
		// 다음 회차에서 같은 문제가 나도 로그가 조용하다.
		ConditionalEffect.forgetAllWarnings();
		for (Perk perk : PerkRegistry.all()) {
			for (PerkEffect effect : perk.effects()) {
				if (effect instanceof ConditionalEffect conditional) {
					conditional.forgetAll();
				} else if (effect instanceof ToolMismatchSlowEffect toolMismatch) {
					toolMismatch.forgetAll();
				} else if (effect instanceof SneakSpeedEffect sneakSpeed) {
					sneakSpeed.forgetAll();
				}
			}
		}
	}

	private static void warnOnce(String perkId, RuntimeException error) {
		if (warned) {
			return;
		}
		warned = true;
		SharedFateMod.LOGGER.warn("조건부 증강 '{}' 을(를) 다시 보다가 실패했습니다.", perkId, error);
	}
}
