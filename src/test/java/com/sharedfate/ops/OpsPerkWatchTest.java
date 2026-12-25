package com.sharedfate.ops;

import com.sharedfate.TestBootstrap;
import com.sharedfate.ops.OpsPerkWatch.Source;
import com.sharedfate.perk.PerkRegistry;
import com.sharedfate.team.TeamState;
import org.junit.jupiter.api.*;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static com.sharedfate.ops.OpsPerkWatch.*;
import static org.junit.jupiter.api.Assertions.*;

class OpsPerkWatchTest {
	private final UUID watcher = UUID.randomUUID(), assigned = UUID.randomUUID(), player = UUID.randomUUID();
	private final boolean enabled = OpsMode.enabled;
	private final Set<UUID> observers = OpsMode.observers, assignments = OpsMode.assigned;
	private static final String GOLD = "[골드] 하늘의 은총";
	private static final String SILVER = "[실버] 숨은 재능";

	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	@BeforeEach void setup() {
		OpsMode.enabled = true;
		OpsMode.observers = Set.of(watcher, assigned);
		OpsMode.assigned = Set.of(assigned);
	}

	@AfterEach void restore() {
		OpsMode.enabled = enabled;
		OpsMode.observers = observers;
		OpsMode.assigned = assignments;
	}

	@Test void 접속한_미배정_관전자에게만_알린다() {
		var online = List.of(player, watcher, assigned);
		assertEquals(List.of(watcher), recipients(online, Function.identity()));
		assertTrue(recipients(List.of(assigned, player), Function.identity()).isEmpty());
		OpsMode.enabled = false;
		assertTrue(recipients(online, Function.identity()).isEmpty());
	}

	@Test void 관전자만_명령을_쓸_수_있다() {
		assertTrue(mayWatch(watcher));
		assertFalse(mayWatch(assigned));
		assertFalse(mayWatch(player));
		assertFalse(mayWatch(null));
		OpsMode.enabled = false;
		assertFalse(mayWatch(watcher));
	}

	@Test void 직접_선택과_연쇄_지급은_한_줄로_알린다() {
		assertEquals("[관전] 바다님이 [실버] 숨은 재능 선택 (함께 받음: [골드] 하늘의 은총, [프리즘] 별)",
				notification(Source.DIRECT, "바다", SILVER, List.of(GOLD, "[프리즘] 별")));
	}

	@Test void 투표와_룰렛을_구분한다() {
		assertEquals("[관전] 팀 투표로 " + GOLD + " 선택", notification(Source.VOTE, null, GOLD, List.of()));
		assertEquals("[관전] 팀 투표 동점으로 룰렛을 돌려 " + GOLD + " 선택",
				notification(Source.ROULETTE, null, GOLD, List.of()));
	}

	@Test void 시간_초과는_무작위로_표시한다() {
		assertEquals("[관전] 시간 초과로 " + GOLD + " 무작위 선택",
				notification(Source.TIMEOUT, "바다", GOLD, List.of()));
	}

	private OpsRun run() {
		return new OpsRun(new OpsFiles.Assignment("test", 0, List.of(player), OpsOptions.defaults(20)), 1, 0);
	}

	@Test void 얻은_차례대로_등급과_선택자와_레벨을_보인다() {
		var state = TeamState.fresh(20);
		var run = run();
		String first = "sharedfate:hidden_talent", bonus = "sharedfate:blessing_of_heaven";
		state.ownedPerks.addAll(List.of(first, bonus, "sharedfate:light_step"));
		state.perkOwners.put(bonus, assigned);
		run.choice(state, first, player, 5, 100, null);
		run.recordSources(first, Source.DIRECT, List.of(first, bonus), null);
		run.recordSources("sharedfate:light_step", Source.VOTE, List.of("sharedfate:light_step"), null);
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		PerkRegistry.loadBundled();
		try {
			assertEquals(List.of("[관전] 이번 판 증강 3개", "1. " + SILVER + " — 바다님 (5레벨)",
					"2. " + GOLD + " — 함께 받음", "3. [실버] 가벼운 발걸음 — 팀 투표"),
					lines(state, restored, id -> "바다", OpsPerkWatch::label));
		} finally {
			PerkRegistry.clear();
		}
	}

	@Test void 예전_기록은_주인을_찾고_모르는_이름은_비운다() {
		var state = TeamState.fresh(20);
		state.ownedPerks.addAll(List.of("a", "b"));
		state.perkOwners.put("a", player);
		state.perkOwners.put("b", assigned);
		assertEquals(List.of("[관전] 이번 판 증강 2개", "1. a — 바다님", "2. b — 알 수 없음"),
				lines(state, run(), id -> player.equals(id) ? "바다" : null, Function.identity()));
	}

	@Test void 진행_중인_판이나_증강이_없으면_한_줄만_보인다() {
		assertEquals(List.of("[관전] 아직 뽑은 증강이 없습니다."), OpsServer.watchedPerks());
		assertEquals(List.of(EMPTY), lines(TeamState.fresh(20), run(), id -> null, Function.identity()));
	}
}
