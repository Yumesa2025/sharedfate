package com.sharedfate.ops;

import com.mojang.brigadier.CommandDispatcher;
import com.sharedfate.SharedFateMod;
import com.sharedfate.TestBootstrap;
import com.sharedfate.command.ShareTeamCommand;
import com.sharedfate.config.SharedFateConfig;
import com.sharedfate.sync.RunProgressManager;
import com.sharedfate.sync.VictoryTeamResolver;
import com.sharedfate.team.TeamManager;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class OpsTestCommandTest {
	private final UUID player = UUID.randomUUID();
	private final UUID absent = UUID.randomUUID();
	private final OpsRun run = new OpsRun(new OpsFiles.Assignment("test", 0, List.of(player, absent), OpsOptions.defaults(20)), 1, 0);

	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	@Test void 두_설정을_모두_켜야_가지가_생긴다(@TempDir Path root) throws IOException {
		var previous = SharedFateMod.config;
		boolean enabled = OpsMode.enabled;
		var config = OpsConfig.load(root);
		try {
			SharedFateMod.config = new SharedFateConfig();
			for (boolean ops : List.of(false, true)) for (boolean test : List.of(false, true)) {
				config.enabled = ops;
				config.testCommands = test;
				Files.writeString(root.resolve("config/sharedfate-ops.json"), OpsConfig.JSON.toJson(config));
				OpsMode.enabled = OpsConfig.load(root).enabled;
				var dispatcher = new CommandDispatcher<CommandSourceStack>();
				ShareTeamCommand.register(dispatcher, SharedFateMod.config);
				for (String name : List.of("leave", "disband")) {
					var command = dispatcher.getRoot().getChild("shareteam").getChild(name);
					// 명령 출처의 권한을 보지 않으므로 OP도 같은 결과다.
					if (ops) assertNull(command);
					else assertNotNull(command.getCommand());
				}
				assertEquals(ops, dispatcher.getRoot().getChild("포기") != null);
				var abandon = dispatcher.getRoot().getChild("shareteam").getChild("abandon");
				if (ops) {
					assertNotNull(abandon.getCommand());
					for (String action : List.of("confirm", "yes", "no"))
						assertNotNull(abandon.getChild(action).getCommand());
				} else assertNull(abandon);
				var node = dispatcher.getRoot().getChild("shareteam").getChild("opstest");
				if (ops && test) {
					assertNotNull(node.getChild("clear").getCommand());
					assertNotNull(node.getChild("clear").getChild("player").getCommand());
				} else assertNull(node);
			}
		} finally {
			SharedFateMod.config = previous;
			OpsMode.enabled = enabled;
			Files.writeString(root.resolve("config/sharedfate-ops.json"), "{}");
			OpsConfig.load(root);
		}
	}

	@Test void 진행_전과_종료_뒤에는_거절한다() {
		assertTrue(OpsServer.testClearError(null, false, null).contains("running"));
		assertTrue(OpsServer.testClearError(run, false, null).contains("running"));
		run.start(Map.of(player, "A"), 1);
		run.finish("s", "v", "wipe", 2, null, 0, 1L, List.of());
		assertTrue(OpsServer.testClearError(run, false, null).contains("running"));
	}

	@Test void 배정됐어도_시작하지_않은_사람은_거절한다() {
		run.start(Map.of(player, "A"), 1);
		assertTrue(OpsServer.testClearError(run, false, absent).contains("시작 명단"));
	}

	@Test void 이미_승리했으면_거절한다() {
		run.start(Map.of(player, "A"), 1);
		assertTrue(OpsServer.testClearError(run, true, player).contains("이미"));
	}

	@Test void 시험_승리는_처치자를_기록하고_집계하지_않는다() {
		run.start(Map.of(player, "A"), 1);
		assertNull(OpsServer.testClearError(run, false, player));
		var resolved = OpsServer.resolveTestClear(new TeamManager(), player);
		run.finish("s", "v", "clear", 2, new OpsRun.End(resolved.killer(), null), 0, 1L, List.of(), true);
		assertEquals("clear", run.result.outcome());
		assertTrue(run.result.test());
		assertFalse(run.result.counted());
		assertTrue(run.result.dragon_killed());
		assertTrue(run.waitForCelebration(true, false));
		assertTrue(run.result.resetWorld());
		assertEquals(new OpsRun.End(player, null), run.result.ended_by());
	}

	@Test void 결과_발행_전_재시작해도_시험_승리는_집계하지_않는다(@TempDir Path root) throws IOException {
		run.start(Map.of(player, "A"), 1);
		run.finish("s", "v", "clear", 2, new OpsRun.End(null, null), 0, 1L, List.of(), true);
		Path checkpoint = root.resolve("sharedfate-ops-state.json");
		OpsFiles.write(checkpoint, run, false);
		var restored = OpsConfig.JSON.fromJson(Files.readString(checkpoint), OpsRun.class);
		assertEquals(run.result, restored.result);
		Path result = root.resolve(restored.id() + ".json");
		OpsFiles.write(result, restored.result, true);
		var json = com.google.gson.JsonParser.parseString(Files.readString(result)).getAsJsonObject();
		assertTrue(json.get("test").getAsBoolean());
		assertFalse(json.get("counted").getAsBoolean());
		assertEquals("clear", json.get("outcome").getAsString());
		assertTrue(json.get("dragon_killed").getAsBoolean());
	}

	@Test void 처치자를_생략하면_시작한_한_팀만_고른다() {
		var manager = new TeamManager();
		var team = manager.createTeam("대풍", player, 20);
		manager.stateByTeamId(team.teamId()).runStarted = true;
		var resolved = OpsServer.resolveTestClear(manager, null);
		assertSame(team, resolved.team());
		assertNull(resolved.killer());
		assertEquals(VictoryTeamResolver.Outcome.SOLE_STARTED_TEAM, resolved.outcome());
	}

	@Test void 승리_판정이_실패하면_경고_로그_전에_돌아간다() throws IOException {
		try (var input = OpsServer.class.getResourceAsStream("OpsServer.class")) {
			var code = ClassFile.of().parse(input.readAllBytes()).methods().stream()
					.filter(m -> m.methodName().equalsString("testClear"))
					.findFirst().orElseThrow().code().orElseThrow();
			boolean applied = false;
			boolean failureReturn = false;
			for (var element : code) {
				if (element instanceof InvokeInstruction call) {
					if (call.name().equalsString("applyVictory")) applied = true;
					if (call.name().equalsString("warn")) {
						assertTrue(failureReturn);
						return;
					}
				}
				if (applied && element instanceof Instruction ins && ins.opcode() == Opcode.ARETURN) {
					failureReturn = true;
				}
			}
			fail("승리 시험 명령의 경고 로그가 없습니다.");
		}
	}

	@Test void 실제_처치와_시험이_같은_승리_처리를_호출한다() throws IOException {
		assertTrue(calls(RunProgressManager.class, "onDeath", "applyVictory"));
		assertTrue(calls(OpsServer.class, "testClear", "applyVictory"));
		assertTrue(calls(RunProgressManager.class, "applyVictory", "clear"));
		assertTrue(calls(RunProgressManager.class, "applyVictory", "declareVictory"));
	}

	private static boolean calls(Class<?> owner, String method, String name) throws IOException {
		try (var input = owner.getResourceAsStream(owner.getSimpleName() + ".class")) {
			return ClassFile.of().parse(input.readAllBytes()).methods().stream()
					.filter(m -> m.methodName().equalsString(method))
					.flatMap(m -> m.code().orElseThrow().elementStream())
					.anyMatch(e -> e instanceof InvokeInstruction call && call.name().equalsString(name));
		}
	}
}
