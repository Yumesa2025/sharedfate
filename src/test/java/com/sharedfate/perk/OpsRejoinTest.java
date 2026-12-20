package com.sharedfate.perk;

import com.sharedfate.ops.OpsMode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OpsRejoinTest {
	@TempDir Path world;
	private final UUID player = UUID.randomUUID();
	private final UUID team = UUID.randomUUID();
	private final boolean previous = OpsMode.enabled;

	@Test void 읽기_복구_시_완료를_반영하고_기한과_예약을_병합한다() throws Exception {
		var old = OpsRejoin.load(world, 1, 0);
		var other = UUID.randomUUID();
		var keep = UUID.randomUUID();
		var home = new OpsRejoin.Home(team, "minecraft:overworld", 1, 2, 3, 0, 0, 300);
		old.gather(List.of(), Map.of(player, home, other, home, keep, home), 0);
		old.begin(player, "a", 500);
		old.finish(player, "a", 10);
		Path file = world.resolve("sharedfate-rejoin-1.json");
		Path backup = Files.move(file, world.resolve("backup"));
		Files.createDirectory(file);
		var memory = OpsRejoin.load(world, 1, 20);
		memory.begin(player, "a", 50);
		memory.finish(player, "a", 30);
		var newer = new OpsRejoin.Home(team, "minecraft:overworld", 9, 8, 7, 0, 0, 340);
		memory.gather(List.of(player, other), Map.of(player, newer, other, newer), 40);
		memory.complete(other);
		Files.delete(file);
		Files.move(backup, file);
		memory.gather(List.of(), Map.of(), 60);
		var restored = OpsRejoin.load(world, 1, 70);
		assertEquals(Map.of(player, newer, keep, home), restored.due(400));
		assertEquals(440, restored.remaining(player, "a", 70));
	}

	@Test void 끝내_못_읽으면_마지막_저장보다_오래된_예약만_버린다() throws Exception {
		var old = OpsRejoin.load(world, 1, 0);
		old.begin(player, "a", 500);
		old.finish(player, "a", 10);
		var home = new OpsRejoin.Home(team, "minecraft:overworld", 1, 2, 3, 0, 0, 300);
		var other = UUID.randomUUID();
		var boundary = new OpsRejoin.Home(team, "minecraft:overworld", 4, 5, 6, 0, 0, 320);
		old.gather(List.of(), Map.of(player, home, other, boundary), 10);
		Path file = world.resolve("sharedfate-rejoin-1.json");
		Path backup = Files.move(file, world.resolve("backup"));
		Files.createDirectory(file);
		OpsRejoin.load(world, 1, 310).gather(List.of(), Map.of(), 320);
		Files.delete(file);
		Files.move(backup, file);
		var restored = OpsRejoin.load(world, 1, 330);
		assertEquals(Map.of(other, boundary), restored.due(330));
		assertEquals(Map.of(other, boundary), OpsRejoin.load(world, 1, 340).due(340));
		assertEquals(180, restored.remaining(player, "a", 330));
	}

	@BeforeEach
	void enable() {
		OpsMode.enabled = true;
	}

	@AfterEach
	void reset() {
		OpsMode.enabled = previous;
	}

	@Test
	void 비행과_탐광_이탈부터_개인별_쿨타임을_복원한다() {
		var data = OpsRejoin.load(world, 4, 100);
		data.begin(player, "flight_charm", 1200);
		data.begin(player, "diamond_sundial", 1800);
		data.finish(player, "flight_charm", 150);
		data.finish(player, "diamond_sundial", 150);
		var restored = OpsRejoin.load(world, 4, 250);
		assertEquals(1100, restored.remaining(player, "flight_charm", 250));
		assertEquals(1700, restored.remaining(player, "diamond_sundial", 250));
		assertEquals(0, restored.remaining(player, "flight_charm", 1350));
		assertEquals(0, restored.remaining(UUID.randomUUID(), "diamond_sundial", 250));
		assertEquals(0, OpsRejoin.load(world, 5, 250).remaining(player, "flight_charm", 250));
	}

	@Test
	void 효과_중_충돌해도_복구_시점에_한번만_대기를_시작한다() {
		var data = OpsRejoin.load(world, 1, 0);
		data.begin(player, "flight_charm", 400);
		data.begin(player, "diamond_sundial", 500);
		var recovered = OpsRejoin.load(world, 1, 80);
		assertEquals(400, recovered.remaining(player, "flight_charm", 80));
		assertEquals(450, OpsRejoin.load(world, 1, 130).remaining(player, "diamond_sundial", 130));
	}

	@Test
	void 정거장_오프라인_예약은_다음_집합과_재시작에도_남고_복귀하면_지운다() {
		var data = OpsRejoin.load(world, 2, 0);
		var home = new OpsRejoin.Home(team, "minecraft:the_nether", 1.5, 64, -3, 90, 30, 300);
		data.gather(List.of(player), java.util.Map.of(player, home), 0);
		assertTrue(data.due(299).isEmpty());
		data.gather(List.of(UUID.randomUUID()), java.util.Map.of(), 320);
		assertTrue(OpsRejoin.load(world, 3, 350).due(350).isEmpty());
		var restored = OpsRejoin.load(world, 2, 350);
		assertEquals(home, restored.due(350).get(player));
		restored.complete(player);
		assertTrue(OpsRejoin.load(world, 2, 351).due(351).isEmpty());
	}

	@Test
	void 운영_모드를_끄면_저장소를_열지_않는다() {
		OpsMode.enabled = false;
		assertNull(OpsRejoin.current(null));
		assertFalse(OpsRejoin.restore(null, null));
		assertDoesNotThrow(() -> OpsRejoin.finish(null, player, null));
		assertDoesNotThrow(() -> OpsRejoin.forget(team));
	}

	@Test
	void 월드_시각이_되감겨도_한_주기보다_오래_기다리지_않는다() {
		var data = OpsRejoin.load(world, 1, 5000);
		data.begin(player, "flight_charm", 1200);
		data.finish(player, "flight_charm", 5000);
		var home = new OpsRejoin.Home(team, "minecraft:overworld", 1, 2, 3, 0, 0, 5300);
		data.gather(List.of(player), java.util.Map.of(player, home), 5000);
		var recovered = OpsRejoin.load(world, 1, 100);
		assertEquals(0, recovered.remaining(player, "flight_charm", 1300));
		assertTrue(recovered.due(400).containsKey(player));
	}

	@Test
	void 손상된_파일은_옆에_보존하고_빈_상태로_다시_시작한다() throws Exception {
		int run = 0;
		for (String raw : List.of("", "null", "{", "{\"homes\":null}", "{\"waits\":null}")) {
			Path file = world.resolve("sharedfate-rejoin-" + ++run + ".json");
			Files.writeString(file, raw);
			var data = OpsRejoin.load(world, run, 0);
			assertTrue(data.due(0).isEmpty());
			assertFalse(Files.exists(file));
			try (var backups = Files.newDirectoryStream(world, file.getFileName() + ".corrupt-*")) {
				assertEquals(raw, Files.readString(backups.iterator().next()));
			}
			data.begin(player, "flight_charm", 40);
			assertEquals(40, OpsRejoin.load(world, run, 10).remaining(player, "flight_charm", 10));
		}
	}

	@Test
	void 저장_실패에도_메모리에서_계속하고_다음_저장에_복구한다() throws Exception {
		Path missing = world.resolve("missing");
		var data = OpsRejoin.load(missing, 1, 0);
		data.begin(player, "flight_charm", 40);
		data.finish(player, "flight_charm", 10);
		assertEquals(30, data.remaining(player, "flight_charm", 20));
		Files.createDirectory(missing);
		data.gather(List.of(), java.util.Map.of(), 20);
		assertEquals(30, OpsRejoin.load(missing, 1, 20).remaining(player, "flight_charm", 20));
	}

	@Test
	void 오프라인만_기다리고_실패한_복귀는_다시_시도하지_않는다() {
		var data = OpsRejoin.load(world, 2, 0);
		var home = new OpsRejoin.Home(team, "minecraft:overworld", 1, 64, 2, 0, 0, 300);
		data.gather(List.of(player), java.util.Map.of(player, home), 0);
		data.processDue(300, (id, pos) -> OpsRejoin.ReturnResult.WAIT);
		assertTrue(data.due(301).containsKey(player));
		for (var result : OpsRejoin.ReturnResult.values()) {
			if (result == OpsRejoin.ReturnResult.WAIT) continue;
			data.gather(List.of(player), java.util.Map.of(player, home), 300);
			data.processDue(301, (id, pos) -> result);
			assertFalse(data.due(302).containsKey(player), result.name());
		}
		data.processDue(302, (id, pos) -> fail("복귀 재시도"));
		assertTrue(OpsRejoin.load(world, 2, 303).due(303).isEmpty());
	}
}
