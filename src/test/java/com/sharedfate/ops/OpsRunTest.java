package com.sharedfate.ops;

import com.sharedfate.net.ClientModGate;
import com.google.gson.JsonObject;
import com.sharedfate.TestBootstrap;
import com.sharedfate.sync.DragonTrialManager;
import com.sharedfate.team.TeamManager;
import net.minecraft.world.entity.ai.attributes.*;
import org.junit.jupiter.api.*;
import com.sharedfate.sync.RunProgressState;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class OpsRunTest {
	private final List<OpsOptions> table = OpsOptions.table(OpsOptions.defaults(20));
	final UUID a = UUID.randomUUID(), b = UUID.randomUUID();
	final OpsRun run = new OpsRun(new OpsFiles.Assignment("abc", 0, List.of(a, b), OpsOptions.defaults(20)), 12, 0);

	@Test void 게임_오버_부제에_남은_초와_대풍마을을_표시한다() {
		assertEquals("7초 뒤 대풍마을로 돌아갑니다", OpsServer.countdownSubtitle(7));
	}

	@Test void 두_명_시작시_팀장에게만_주고_복원해도_다시_주지_않는다() {
		run.start(Map.of(a, "A", b, "B"), 1);
		var recipients = new ArrayList<UUID>();
		run.grantRallyShard(b, recipients::add);
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		restored.restoreOffline();
		restored.grantRallyShard(a, recipients::add);
		assertEquals(List.of(b), recipients);
	}

	@Test void 두_명_배정이어도_혼자_시작하면_주지_않는다() {
		run.start(Map.of(a, "A"), 1);
		run.grantRallyShard(a, id -> fail());
	}

	@Test void 전원_이탈시_복원_뒤에도_첫_접속자에게_한번만_준다() {
		run.start(Map.of(a, "A", b, "B"), 1);
		run.grantRallyShard(a, id -> false);
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		restored.restoreOffline();
		var recipients = new ArrayList<UUID>();
		restored.grantRallyShard(a, id -> id.equals(b) && recipients.add(id));
		restored.grantRallyShard(a, recipients::add);
		assertEquals(List.of(b), recipients);
	}

	@Test void 명단_밖_팀장_대신_시작_순서로_준다() {
		run.start(Map.of(a, "A", b, "B"), 1);
		var recipients = new ArrayList<UUID>();
		run.grantRallyShard(UUID.randomUUID(), recipients::add);
		assertEquals(List.of(a), recipients);
	}

	@Test void 이전_진행중_체크포인트는_추가_지급하지_않는다() {
		run.start(Map.of(a, "A", b, "B"), 1);
		var saved = OpsConfig.JSON.toJsonTree(run).getAsJsonObject();
		saved.remove("rallyShardPending");
		OpsConfig.JSON.fromJson(saved, OpsRun.class).grantRallyShard(a, id -> fail());
	}

	@Test void 이전_취소_체크포인트와_결과는_무도착으로_복원한다() {
		run.cancel("s", "v", 90000, "no_show");
		var saved = OpsConfig.JSON.toJsonTree(run).getAsJsonObject();
		var result = saved.getAsJsonObject("result");
		assertEquals("no_show", result.remove("cancel_reason").getAsString());
		var restored = OpsConfig.JSON.fromJson(saved, OpsRun.class);
		assertEquals(run.result, restored.result);
		assertEquals(restored.result, OpsConfig.JSON.fromJson(result, OpsRun.Result.class));
	}

	@Test void 철회_시각과_사유를_남긴다() {
		run.cancel("s", "v", 1234, "withdrawn");
		assertEquals("cancelled", run.result.outcome());
		assertFalse(run.result.counted());
		assertFalse(run.result.resetWorld());
		assertEquals(OpsRun.timestamp(1234), run.result.ended_at());
		assertEquals("withdrawn", OpsConfig.JSON.toJsonTree(run.result).getAsJsonObject().get("cancel_reason").getAsString());
	}

	@Test void 취소가_아니면_취소_사유는_null이다() {
		run.finish("s", "v", "reset", 1234, null, 0, 1L, List.of());
		assertTrue(OpsConfig.JSON.toJsonTree(run.result).getAsJsonObject().get("cancel_reason").isJsonNull());
	}

	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	@Test void 단조_시계로_네_타이머를_판정한다() {
		long[] time = {0};
		var timers = new OpsTimers(() -> time[0] * 1_000_000, new OpsConfig());
		time[0] = 89999;
		assertFalse(timers.cancel(0));
		time[0]++;
		assertTrue(timers.cancel(0));
		timers.arrive();
		assertFalse(timers.cancel(0));
		assertTrue(timers.start(2, 2));
		time[0] += 89999;
		assertFalse(timers.start(1, 2));
		time[0]++;
		assertTrue(timers.start(1, 2));
		timers.empty();
		time[0] += 299999;
		assertFalse(timers.abandoned());
		timers.arrive();
		time[0] += 300000;
		assertFalse(timers.abandoned());
		timers.empty();
		time[0] += 300000;
		assertTrue(timers.abandoned());
		timers.sent();
		assertTrue(timers.canStop(true));
		time[0] += 9999;
		assertFalse(timers.canStop(false));
		time[0]++;
		assertTrue(timers.canStop(false));
	}

	@Test void 유예_중_모두_나가면_유예만_마치고_복귀_대기는_생략한다() {
		long[] time = {0};
		var timers = new OpsTimers(() -> time[0], new OpsConfig());
		run.start(Map.of(a, "Steve"), 1000);
		run.finish("s", "v", "wipe", 3000, null, 0, null, List.of());
		assertFalse(timers.readyToFinish(run.result, false, false, n -> assertEquals(10, n), () -> fail()));
		time[0] = 9_999_999_999L;
		assertFalse(timers.readyToFinish(run.result, false, true, n -> assertEquals(1, n), () -> fail()));
		time[0]++;
		assertTrue(timers.readyToFinish(run.result, false, true, n -> fail(), () -> {}));
	}

	@Test void 상태별_화이트리스트() {
		for (boolean ready : List.of(true, false)) {
			var empty = OpsRun.status(null, false, "s", "v", 0, ready, table);
			assertEquals(table, empty.run_options());
			assertEquals(ready ? "idle" : "unavailable", empty.state());
			assertNull(empty.run_id());
			assertTrue(empty.members().isEmpty());
			assertTrue(empty.started_members().isEmpty());
			assertNull(empty.started_at());
			assertTrue(empty.allowed().isEmpty());
		}
		var waiting = OpsRun.status(run, false, "s", "v", 0, true, table);
		assertEquals(table, waiting.run_options());
		assertEquals("waiting", waiting.state());
		assertEquals(run.id(), waiting.run_id());
		assertEquals(List.of(a, b), waiting.members());
		assertEquals(waiting.members(), waiting.allowed());
		assertTrue(waiting.started_members().isEmpty());
		assertNull(waiting.started_at());
		run.start(Map.of(b, "Alex"), 1);
		for (boolean ending : List.of(false, true)) {
			var status = OpsRun.status(run, ending, "s", "v", 2, true, table);
			assertEquals(1, status.schema_version());
			assertEquals(8, status.run_options().size());
			assertEquals(ending ? "ending" : "running", status.state());
			assertEquals(run.id(), status.run_id());
			assertEquals(List.of(a, b), status.members());
			assertEquals(List.of(b), status.started_members());
			assertEquals(OpsRun.timestamp(1), status.started_at());
			assertEquals(ending ? List.of() : List.of(b), status.allowed());
		}
	}

	@Test void 취소_재시도도_종료_상태와_갱신_시각을_보낸다() {
		run.finish("s", "v", "cancelled", 90000, null, 0, null, List.of());
		for (long now : List.of(90000L, 120000L, 150000L)) {
			var status = OpsRun.status(run, true, "s", "v", now, true, table);
			assertEquals("ending", status.state());
			assertEquals(run.id(), status.run_id());
			assertEquals(List.of(a, b), status.members());
			assertTrue(status.started_members().isEmpty());
			assertNull(status.started_at());
			assertTrue(status.allowed().isEmpty());
			assertEquals(OpsRun.timestamp(now), status.updated_at());
		}
		assertEquals("idle", OpsRun.status(null, false, "s", "v", 150001, true, table).state());
	}

	@Test void 취소_결과는_명시적으로_빈값을_쓴다() {
		run.finish("s", "v", "cancelled", 90000, null, 0, null, List.of());
		JsonObject json = OpsConfig.JSON.toJsonTree(run.result).getAsJsonObject();
		assertEquals(27, json.size());
		assertTrue(json.get("abandon").isJsonNull());
		assertFalse(run.result.counted());
		for (String key : List.of("sharedfate_run_number", "started_at", "ended_by", "world_seed", "duration_ms"))
			assertTrue(json.get(key).isJsonNull());
		for (String key : List.of("started_with", "turned_away", "perks", "per_player", "dimensions_reached"))
			assertTrue(json.getAsJsonArray(key).isEmpty());
		assertEquals("1970-01-01T00:01:30.000Z", run.result.ended_at());
		assertFalse(run.result.dragon_killed() || run.result.dragon_trial_reached());
		assertEquals(0, run.result.team_level());
	}

	@Test void 삭제된_증강은_결과에_기존_식별자를_유지한다() {
		for (String id : List.of("sharedfate:fortress_finder", "sharedfate:village_finder", "sharedfate:ruin_appraiser")) {
			var perk = OpsServer.resultPerk(run, id);
			assertEquals(id, perk.id());
			assertEquals(id, perk.name_ko());
			assertNull(perk.tier());
		}
	}

	@Test void 드래곤_처치_결과에도_개인별_피해가_남는다() {
		run.start(Map.of(a, "Steve"), 1000);
		run.damage.put(a, 10.5);
		run.finish("s", "v", "clear", 3000, null, 7, -42L, List.of());
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		assertEquals(run.result, restored.result);
		assertTrue(restored.result.dragon_killed());
		assertEquals(10.5, restored.result.per_player().getFirst().damage_taken());
	}

	@Test void 판정_뒤_값이_고정되고_복구된다() {
		run.start(Map.of(a,"Steve"), 1000);
		run.damage.put(a, 10.5);
		run.sources.put(a, "minecraft:skeleton");
		run.turnedAway.add(b);
		run.trial = true;
		run.dimensions.add("minecraft:the_end");
		run.finish("s","v","wipe",3000,new OpsRun.End(a,run.sources.get(a)),
				7,-42L,List.of(new OpsRun.Perk("iron_skin","silver",a,null,null,null,"강철 피부")));
		run.left.put(a, 4000L);
		run.finish("s","v","clear",5000,null,0,null,List.of());
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		assertEquals(run.result, restored.result);
		assertEquals(2000, restored.result.duration_ms());
		assertEquals(a, restored.result.ended_by().uuid());
		assertEquals("minecraft:skeleton", restored.result.per_player().getFirst().last_damage_source());
		assertEquals(10.5, restored.result.per_player().getFirst().damage_taken());
		assertTrue(restored.result.per_player().getFirst().online_at_end());
		assertEquals(Set.of(b), restored.result.turned_away());
		assertEquals(a, restored.result.perks().getFirst().holder());
		assertEquals("minecraft:skeleton", restored.result.ended_by().cause());
	}

	@Test void 새_팀은_자동으로_시작하지_않고_이전_팀을_비운다() {
		var manager = new TeamManager();
		manager.replaceAssignment(List.of(a, b), run.assignment.options());
		assertFalse(manager.stateOf(a).runStarted);
		assertTrue(manager.stateOf(a).dragonTrialsEnabled);
		manager.stateOf(a).ownedPerks.add("old");
		manager.replaceAssignment(List.of(b), run.assignment.options());
		assertNull(manager.teamOf(a));
		assertTrue(manager.stateOf(b).ownedPerks.isEmpty());
		assertEquals(b, manager.teamOf(b).leader());
	}

	@Test void 복귀_메시지는_길이가_붙은_두_문자열이다() throws Exception {
		var bytes = new java.io.ByteArrayOutputStream();
		new ConnectPayload("live").writeTo(new java.io.DataOutputStream(bytes));
		assertArrayEquals(new byte[] {0, 7, 'C', 'o', 'n', 'n', 'e', 'c', 't', 0, 4, 'l', 'i', 'v', 'e'},
				bytes.toByteArray());
		assertEquals("bungeecord:main", ConnectPayload.TYPE.id().toString());
	}

	@Test void 결과별_전광판_집계와_번호_및_월드_초기화() {
		Map.of("wipe", true, "clear", true, "abandoned", false, "cancelled", false, "reset", false)
				.forEach((outcome, counted) -> {
					var attempt = new OpsRun(run.assignment, 12, 0);
					boolean started = !outcome.equals("cancelled");
					if (started) attempt.start(Map.of(a, "Steve"), 1000);
					attempt.finish("s", "v", outcome, 3000, null, 1, 42L, List.of());
					assertEquals(counted, attempt.result.counted(), outcome);
					var test = OpsConfig.JSON.toJsonTree(attempt.result).getAsJsonObject().get("test");
					assertTrue(test.getAsJsonPrimitive().isBoolean(), outcome);
					assertFalse(test.getAsBoolean(), outcome);
					assertEquals(started, attempt.result.resetWorld(), outcome);
					assertEquals(started ? 12 : null, attempt.result.sharedfate_run_number(), outcome);
				});
	}

	@Test void 포기는_마지막_이탈_시각으로_기록한다() {
		run.start(Map.of(a, "Steve", b, "Alex"), 1000);
		run.left.put(a, 2500L);
		run.left.put(b, 3000L);
		run.finish("s", "v", "abandoned", 3000, new OpsRun.End(b, null), 1, 42L, List.of());
		assertEquals(2000L, run.result.duration_ms());
		assertFalse(run.result.counted());
		assertNull(run.result.ended_by().cause());
		assertEquals(b, run.result.ended_by().uuid());
		assertFalse(run.result.per_player().getFirst().online_at_end());
		assertEquals("1970-01-01T00:00:02.500Z", run.result.per_player().getFirst().left_at());
	}

	@Test void 처치_시각은_연출_전에_고정한다() {
		run.start(Map.of(a, "Steve"), 1000);
		run.finish("s", "v", "clear", 2000, new OpsRun.End(a, null), 7, 42L, List.of());
		run.left.put(a, 12000L);
		assertFalse(run.result.test());
		assertTrue(run.result.counted());
		assertTrue(run.result.dragon_killed());
		assertNull(run.result.ended_by().cause());
		assertFalse(run.waitForCelebration(true, true));
		assertTrue(run.waitForCelebration(true, false));
		assertEquals(a, run.result.ended_by().uuid());
		assertEquals(1000L, run.result.duration_ms());
		assertTrue(run.result.per_player().getFirst().online_at_end());
	}

	@Test void 운영_드래곤만_바닐라_상한을_넘는다() {
		var attribute = new AttributeInstance(Attributes.MAX_HEALTH, ignored -> {});
		attribute.setBaseValue(200);
		attribute.addOrReplacePermanentModifier(new AttributeModifier(DragonTrialManager.HEALTH_MODIFIER_ID,
				8, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		boolean previous = OpsMode.enabled;
		try {
			OpsMode.enabled = false;
			assertEquals(1024, attribute.getValue());
			assertEquals(4, OpsServer.dragonPartySize(4));
			assertFalse(OpsServer.late(a));
			OpsMode.enabled = true;
			assertEquals(1800, attribute.getValue());
			ClientModGate.resetClient();
			ClientModGate.setClientThread(Thread.currentThread());
			try {
				assertEquals(1024, attribute.getValue());
			} finally {
				ClientModGate.setClientThread(null);
			}
		} finally {
			OpsMode.enabled = previous;
		}
	}

	@Test void 첫_도착자가_떠나면_마감에_취소한다() {
		long[] nanos = {0};
		var timers = new OpsTimers(() -> nanos[0], new OpsConfig());
		nanos[0] += 50_000_000_000L;
		timers.arrive();
		nanos[0] += 89_999_999_999L;
		assertFalse(timers.cancel(0));
		nanos[0]++;
		assertTrue(timers.cancel(0));
		assertFalse(timers.cancel(1));
	}

	@Test void 대기_복구와_취소는_번호를_쓰지_않는다(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
		var file = root.resolve("run.json");
		var state = RunProgressState.loadOrCreate(file, true);
		assertEquals(0, state.runNumber());
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		assertEquals(0, restored.assignedAt);
		restored.finish("s","v","cancelled",100000,null,0,null,List.of());
		assertNull(restored.result.sharedfate_run_number());
		assertFalse(restored.result.resetWorld());
		state = RunProgressState.loadOrCreate(file, true);
		state.advanceToNextRun();
		assertEquals(1, state.runNumber());
	}

	@Test void 운영자_초기화는_집계_없이_월드를_초기화한다() {
		run.start(Map.of(a,"Steve"), 1);
		run.finish("s","v","reset",123,null,1,42L,List.of());
		assertFalse(run.result.counted());
		assertTrue(run.result.resetWorld());
		assertNull(run.result.ended_by());
		assertEquals(OpsRun.timestamp(123), run.result.ended_at());
	}

	@Test void 충돌_뒤_포기는_저장된_접속과_이탈을_쓴다() {
		run.start(Map.of(a,"Steve",b,"Alex"), 10);
		run.seen(20);
		run.restoreOffline();
		assertNull(run.abandonedBy());
		run.left.clear();
		run.depart(a, 25);
		run.seen(30);
		var saved = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		saved.restoreOffline();
		assertEquals(30, saved.lastOnline);
		assertEquals(Map.of(a,25L,b,30L), saved.left);
		assertEquals(a, saved.abandonedBy().uuid());
	}

	@Test void 반복_오류는_최대_60초까지_늦춘다() {
		var retry = new OpsRetry();
		for (int seconds : new int[]{1,2,4,8,16,32,60,60}) {
			assertEquals(seconds == 1, retry.fail(100, new java.io.IOException("경로")));
			assertTrue(retry.blocked(100 + seconds * 1000 - 1));
			assertFalse(retry.blocked(100 + seconds * 1000));
		}
		assertTrue(retry.fail(500, new java.io.IOException("다른 오류")));
	}

	@Test void 접속_표본이_없는_이전_대기_파일도_시작된다() {
		var json = OpsConfig.JSON.toJsonTree(run).getAsJsonObject();
		json.remove("lastSeen");
		var saved = OpsConfig.JSON.fromJson(json, OpsRun.class);
		saved.start(Map.of(a, "Steve"), 123);
		assertEquals(123, saved.lastSeen.get(a));
	}

	@Test void 전투와_다시뽑기_기록을_복구하고_전멸_때_접속자만_사망한다() {
		run.combat(a, 50, true);
		run.start(Map.of(a, "A", b, "B"), 100);
		run.combat(a, 4.5, false);
		run.combat(a, 2, true);
		run.combat(UUID.randomUUID(), 5, true);
		run.rerollsUsed++;
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		restored.depart(b, 200);
		restored.finish("s", "v", "wipe", 300, new OpsRun.End(a, "fall"), 1, 0L, List.of());
		var players = restored.result.per_player();
		assertEquals(1, restored.result.rerolls_used());
		assertEquals(6.5, players.getFirst().damage_dealt());
		assertEquals(1, players.getFirst().mob_kills());
		assertTrue(players.getFirst().died());
		assertEquals(OpsRun.timestamp(300), players.getFirst().died_at());
		assertFalse(players.getLast().died());
		assertNull(players.getLast().died_at());
		assertEquals(0, players.getLast().damage_dealt());
	}

	@Test void 이전_체크포인트에서_복구해도_전멸한_두_사람을_기록한다() {
		run.start(Map.of(a, "A", b, "B"), 10);
		var json = OpsConfig.JSON.toJsonTree(run).getAsJsonObject();
		json.getAsJsonObject("assignment").remove("options");
		for (String key : List.of("choices", "dealt", "kills", "rerollsUsed")) json.remove(key);
		var saved = OpsConfig.JSON.fromJson(json, OpsRun.class);
		saved.upgrade(run.assignment);
		saved.combat(a, 2.5, true);
		saved.finish("s", "v", "wipe", 50, new OpsRun.End(b, "fall"), 1, 0L, List.of());
		assertEquals(2, saved.result.per_player().size());
		assertEquals(2.5, saved.result.per_player().getFirst().damage_dealt());
		for (var player : saved.result.per_player()) {
			assertTrue(player.died());
			assertEquals(saved.result.ended_at(), player.died_at());
		}
		assertEquals(8, saved.result.options().size());
		assertEquals(b, saved.result.ended_by().uuid());
	}
}
